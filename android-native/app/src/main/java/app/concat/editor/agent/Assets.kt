// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * JamboCut's free asset libraries: Openverse (no key; audio and images
 * under CC0 / CC BY only - never NC, ND or SA, so everything shown may
 * be used commercially, with the credit kept when the licence asks)
 * and Pixabay (the user's own free key, BYOK like the AI providers;
 * images and videos under the Pixabay Content License). Pixabay has
 * no audio API, so sound comes from Openverse alone. Searches are
 * blocking: call off the main thread. The Pixabay key is never logged
 * and never written to disk here; it arrives decrypted from
 * [ProviderStore] and only travels in the request URL Pixabay asks
 * for. Pixabay searches are cached on disk for 24 hours, as its API
 * terms require, and results always name Pixabay as their source.
 */
enum class AssetKind { Audio, Image, Video }

/** One find: where it came from, its licence and the file to fetch. */
data class AssetItem(
    val kind: AssetKind,
    /** "Openverse" or "Pixabay", shown on every result. */
    val source: String,
    val id: String,
    val title: String,
    val author: String,
    val license: String,
    val pageUrl: String,
    val downloadUrl: String,
    val thumbnailUrl: String?,
    val durationSeconds: Double?,
    /** The credit line to publish, ready to paste. */
    val attribution: String,
)

/** A library failure in words the panel can show. */
class AssetException(message: String) : Exception(message)

object AssetsClient {
    private const val PAGE_SIZE = 24
    private const val CACHE_MS = 24L * 60 * 60 * 1000

    /** Openverse audio or images, CC0 and CC BY only. No key needed. */
    fun searchOpenverse(kind: AssetKind, query: String): List<AssetItem> {
        val shelf = if (kind == AssetKind.Audio) "audio" else "images"
        val url = "https://api.openverse.org/v1/$shelf/" +
            "?q=${encode(query)}&license=cc0,by&page_size=$PAGE_SIZE"
        val json = getJson(url, "Openverse")
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val item = results.optJSONObject(i) ?: return@mapNotNull null
            // Rechecked here, not just in the query: a filter change
            // upstream must never let NC/ND/SA work into the editor.
            val license = item.optString("license").lowercase()
            if (license != "cc0" && license != "by") return@mapNotNull null
            val file = item.optString("url")
            if (!file.startsWith("http")) return@mapNotNull null
            val title = item.optString("title").ifBlank { query }
            val author = item.optString("creator")
            val version = item.optString("license_version")
            val label = if (license == "cc0") {
                "CC0"
            } else {
                "CC BY" + if (version.isNotBlank()) " $version" else ""
            }
            val page = item.optString("foreign_landing_url")
            AssetItem(
                kind = kind,
                source = "Openverse",
                id = item.optString("id"),
                title = title,
                author = author,
                license = label,
                pageUrl = page,
                downloadUrl = file,
                thumbnailUrl = item.optString("thumbnail").ifBlank { null },
                durationSeconds = if (kind == AssetKind.Audio) {
                    item.optLong("duration").takeIf { it > 0 }?.div(1000.0)
                } else {
                    null
                },
                attribution = item.optString("attribution").ifBlank {
                    credit(title, author, label, page)
                },
            )
        }
    }

    /**
     * Pixabay images or videos with the user's key. [cacheDir] holds
     * the 24-hour search cache its API terms require; the key itself
     * is in neither the cache file name nor its contents.
     */
    fun searchPixabay(
        kind: AssetKind,
        query: String,
        apiKey: String,
        cacheDir: File,
    ): List<AssetItem> {
        val shelf = if (kind == AssetKind.Video) "videos/" else ""
        val url = "https://pixabay.com/api/$shelf" +
            "?key=${encode(apiKey)}&q=${encode(query)}" +
            "&per_page=$PAGE_SIZE&safesearch=true"
        val json = cachedJson(url, cacheDir, "pixabay-${kind.name}-${query.lowercase()}")
        val hits = json.optJSONArray("hits") ?: return emptyList()
        return (0 until hits.length()).mapNotNull { i ->
            val hit = hits.optJSONObject(i) ?: return@mapNotNull null
            val page = hit.optString("pageURL")
            val author = hit.optString("user")
            val title = hit.optString("tags").split(",").firstOrNull()?.trim()
                ?.ifBlank { query } ?: query
            if (kind == AssetKind.Video) {
                val sizes = hit.optJSONObject("videos") ?: return@mapNotNull null
                val file = listOf("medium", "small", "large", "tiny")
                    .firstNotNullOfOrNull { name ->
                        sizes.optJSONObject(name)?.optString("url")?.ifBlank { null }
                    } ?: return@mapNotNull null
                val picture = hit.optString("picture_id")
                AssetItem(
                    kind = kind,
                    source = "Pixabay",
                    id = hit.optLong("id").toString(),
                    title = title,
                    author = author,
                    license = "Pixabay Content License",
                    pageUrl = page,
                    downloadUrl = file,
                    thumbnailUrl = if (picture.isNotBlank()) {
                        "https://i.vimeocdn.com/video/${picture}_295x166.jpg"
                    } else {
                        null
                    },
                    durationSeconds = hit.optInt("duration").takeIf { it > 0 }?.toDouble(),
                    attribution = credit(title, author, "Pixabay Content License", page),
                )
            } else {
                val file = hit.optString("largeImageURL")
                    .ifBlank { hit.optString("webformatURL") }
                if (!file.startsWith("http")) return@mapNotNull null
                AssetItem(
                    kind = kind,
                    source = "Pixabay",
                    id = hit.optLong("id").toString(),
                    title = title,
                    author = author,
                    license = "Pixabay Content License",
                    pageUrl = page,
                    downloadUrl = file,
                    thumbnailUrl = hit.optString("previewURL").ifBlank { null },
                    durationSeconds = null,
                    attribution = credit(title, author, "Pixabay Content License", page),
                )
            }
        }
    }

    /** The smallest real Pixabay call: proves the key answers. */
    fun testPixabay(apiKey: String, cacheDir: File) {
        searchPixabay(AssetKind.Image, "jambo", apiKey, cacheDir)
    }

    /**
     * The asset's file, downloaded into [dir] (the app's media folder,
     * where picked files land too). Each download its own file.
     */
    fun download(item: AssetItem, dir: File): File {
        dir.mkdirs()
        val name = item.title.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48)
            .ifBlank { "asset" }
        val target = File(dir, "${System.currentTimeMillis()}-$name.${extension(item)}")
        val conn = open(item.downloadUrl)
        try {
            if (conn.responseCode !in 200..299) {
                throw AssetException("${item.source} ${conn.responseCode}")
            }
            conn.inputStream.use { input ->
                target.outputStream().use { input.copyTo(it, 1 shl 20) }
            }
        } catch (error: AssetException) {
            target.delete()
            throw error
        } catch (error: Exception) {
            target.delete()
            throw AssetException(error.message ?: "network")
        } finally {
            conn.disconnect()
        }
        if (target.length() == 0L) {
            target.delete()
            throw AssetException("${item.source}: empty file")
        }
        return target
    }

    /** A thumbnail's bytes, or null: a missing picture is not an error. */
    fun thumbnail(url: String): ByteArray? = runCatching {
        val conn = open(url)
        try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun extension(item: AssetItem): String {
        val path = runCatching { URL(item.downloadUrl).path }.getOrDefault("")
        val ext = path.substringAfterLast('.', "").lowercase()
        if (ext.length in 2..4 && ext.all { it.isLetterOrDigit() }) return ext
        return when (item.kind) {
            AssetKind.Audio -> "mp3"
            AssetKind.Image -> "jpg"
            AssetKind.Video -> "mp4"
        }
    }

    private fun credit(title: String, author: String, license: String, page: String): String {
        val by = if (author.isNotBlank()) " by $author" else ""
        val where = if (page.isNotBlank()) " ($page)" else ""
        return "\"$title\"$by, $license$where"
    }

    private fun cachedJson(url: String, cacheDir: File, cacheKey: String): JSONObject {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(cacheKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val file = File(File(cacheDir, "assets-cache").apply { mkdirs() }, "$digest.json")
        if (file.isFile() && System.currentTimeMillis() - file.lastModified() < CACHE_MS) {
            runCatching { return JSONObject(file.readText()) }
        }
        val json = getJson(url, "Pixabay")
        runCatching { file.writeText(json.toString()) }
        return json
    }

    private fun getJson(url: String, source: String): JSONObject {
        val conn = open(url)
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                // The provider's own words when it sent any (Openverse
                // explains its throttling in `detail`), else the code.
                val detail = runCatching {
                    val json = JSONObject(text)
                    json.optString("detail").ifEmpty { json.optString("error") }
                }.getOrDefault("")
                throw AssetException("$source $code" + if (detail.isNotBlank()) ": $detail" else "")
            }
            return JSONObject(text)
        } catch (error: AssetException) {
            throw error
        } catch (error: Exception) {
            throw AssetException("$source: ${error.message ?: "network"}")
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 20_000
        conn.readTimeout = 120_000
        conn.setRequestProperty("User-Agent", "JamboCut (Android)")
        return conn
    }

    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")
}

/**
 * The credits of every asset a project took in, kept as `credits.json`
 * in the project folder: source, author, licence, page and the credit
 * line, so publishing never has to guess. One entry per asset, however
 * many times it is added.
 */
object AssetCredits {
    private fun file(projectPath: String) = File(projectPath, "credits.json")

    fun record(projectPath: String, item: AssetItem, fileName: String) {
        val entries = read(projectPath)
        val key = "${item.source}:${item.id}"
        val kept = JSONArray()
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            if (entry.optString("key") != key) kept.put(entry)
        }
        kept.put(
            JSONObject()
                .put("key", key)
                .put("source", item.source)
                .put("id", item.id)
                .put("title", item.title)
                .put("author", item.author)
                .put("license", item.license)
                .put("pageUrl", item.pageUrl)
                .put("attribution", item.attribution)
                .put("file", fileName),
        )
        runCatching { file(projectPath).writeText(kept.toString(2)) }
    }

    /** Every credit line, one per line, ready to paste in a description. */
    fun text(projectPath: String): String {
        val entries = read(projectPath)
        return (0 until entries.length()).mapNotNull { i ->
            entries.optJSONObject(i)?.optString("attribution")?.ifBlank { null }
        }.joinToString("\n")
    }

    private fun read(projectPath: String): JSONArray = runCatching {
        val file = file(projectPath)
        if (file.isFile()) JSONArray(file.readText()) else JSONArray()
    }.getOrDefault(JSONArray())
}
