// SPDX-License-Identifier: AGPL-3.0-or-later

package app.concat.editor.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import app.concat.editor.BuildConfig
import app.concat.editor.R
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Over-the-air updates for the JamboCut fork, from the fork's own GitHub
 * releases only — never the upstream Concat releases, whose signature
 * differs. Nothing downloads or installs without the user tapping;
 * Android still shows its own install confirmation.
 *
 * Release contract (see docs/jambocut/OTA.md): tags look like
 * `v<upstream-version>-agent.<n>`, the APK asset is
 * `JamboCut-<tag>-android-arm64.apk`, and the APK's versionCode grows
 * with (upstream version, <n>) - see app/build.gradle.kts - so every
 * release installs over the last, agent numbers past 255 included.
 */
object Updater {
    private const val LATEST_RELEASE =
        "https://api.github.com/repos/orivaldogama/jambocut/releases/latest"
    private const val DOWNLOAD_PREFIX =
        "https://github.com/orivaldogama/jambocut/releases/download/"

    data class Release(
        val tag: String,
        val name: String,
        val notes: String,
        val apkUrl: String,
        val apkSize: Long,
    )

    sealed interface Check {
        data object UpToDate : Check
        data class Available(val release: Release) : Check

        /** [cause] is the failure's own words, shown beside the message. */
        data class Failed(@StringRes val messageRes: Int, val cause: String? = null) : Check
    }

    /** One download at a time, however many taps ask. */
    private val downloading = AtomicBoolean(false)

    /** The agent build number baked into this install (0 = plain build). */
    fun installedAgent(): Int = agentOf(BuildConfig.VERSION_NAME)

    /**
     * The agent number a version name carries (`0.2.15-agent.300` is
     * 300), read from the name itself: the versionCode scheme may
     * change, the name's meaning does not.
     */
    internal fun agentOf(versionName: String): Int =
        Regex("""-agent\.(\d+)$""").find(versionName)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** (upstream version, agent number) from a tag, or null if foreign. */
    private fun parseTag(tag: String): Pair<String, Int>? {
        val match = Regex("""^v(\d+\.\d+\.\d+)-agent\.(\d+)$""").matchEntire(tag) ?: return null
        return match.groupValues[1] to match.groupValues[2].toInt()
    }

    private fun isNewer(tag: String): Boolean {
        val (version, agent) = parseTag(tag) ?: return false
        val installedVersion = BuildConfig.VERSION_NAME.substringBefore('-')
        val cmp = compareVersions(version, installedVersion)
        return cmp > 0 || (cmp == 0 && agent > installedAgent())
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    suspend fun check(): Check = withContext(Dispatchers.IO) {
        try {
            val json = JSONObject(get(LATEST_RELEASE))
            val tag = json.optString("tag_name")
            if (!isNewer(tag)) return@withContext Check.UpToDate
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            var apkSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    if (name.endsWith("-android-arm64.apk") && url.startsWith(DOWNLOAD_PREFIX)) {
                        apkUrl = url
                        apkSize = asset.optLong("size")
                        break
                    }
                }
            }
            if (apkUrl.isEmpty()) {
                return@withContext Check.Failed(R.string.phoneUpdate_noApkYet)
            }
            Check.Available(
                Release(
                    tag = tag,
                    name = json.optString("name").ifBlank { tag },
                    notes = json.optString("body").trim(),
                    apkUrl = apkUrl,
                    apkSize = apkSize,
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Check.Failed(R.string.phoneUpdate_checkFailed, error.message)
        }
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "JamboCut/${BuildConfig.VERSION_NAME}")
        try {
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Downloads the release APK into the cache; returns the file.
     * One at a time; cancelling the coroutine drops the connection
     * and deletes the partial. The size is checked against the
     * release (and the server's length) before the file is offered
     * for install: a truncated APK is an error with its cause, not
     * an installer failure later.
     */
    suspend fun download(
        context: Context,
        release: Release,
        onProgress: (Float) -> Unit,
    ): File {
        check(downloading.compareAndSet(false, true)) { "download already running" }
        try {
            return withContext(Dispatchers.IO) { downloadLocked(context, release, onProgress) }
        } finally {
            downloading.set(false)
        }
    }

    private suspend fun downloadLocked(
        context: Context,
        release: Release,
        onProgress: (Float) -> Unit,
    ): File {
        require(release.apkUrl.startsWith(DOWNLOAD_PREFIX)) { "address outside the fork" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "JamboCut-${release.tag}-android-arm64.apk")
        val partial = File(dir, target.name + ".part")
        val connection = URL(release.apkUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "JamboCut/${BuildConfig.VERSION_NAME}")
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val dropOnCancel = job?.invokeOnCompletion { cause ->
            if (cause is CancellationException) connection.disconnect()
        }
        try {
            if (connection.responseCode !in 200..299) error("HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
            connection.contentLengthLong.takeIf { it > 0 }?.let { served ->
                downloadSizeError(release.apkSize, served)?.let { error(it) }
            }
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        if (total > 0 && done > total) {
                            error(downloadSizeError(total, done) ?: "download too large")
                        }
                        output.write(buffer, 0, read)
                        if (total > 0) onProgress((done.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
            downloadSizeError(total, partial.length())?.let { error(it) }
            downloadSizeError(release.apkSize, partial.length())?.let { error(it) }
        } catch (error: Exception) {
            partial.delete()
            throw error
        } finally {
            dropOnCancel?.dispose()
            connection.disconnect()
        }
        if (target.exists()) target.delete()
        check(partial.renameTo(target)) { "could not save the download" }
        return target
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /** The system screen where the user allows this app to install APKs. */
    fun installPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )

    /** Opens Android's installer for a downloaded APK. */
    fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
