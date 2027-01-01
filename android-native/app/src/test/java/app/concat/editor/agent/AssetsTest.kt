// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Asset downloads and credits against fake connections and temp dirs. */
class AssetsTest {
    private class FakeConnection(
        private val payload: ByteArray,
        private val type: String,
    ) : HttpURLConnection(URL("http://assets.invalid/file")) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getContentType() = type
        override fun getContentLengthLong() = payload.size.toLong()
        override fun getInputStream(): InputStream = ByteArrayInputStream(payload)
    }

    @Volatile private var contentType = "image/jpeg"
    @Volatile private var payload = ByteArray(1024) { 7 }
    private val hits = AtomicInteger(0)
    private val opener: (String) -> HttpURLConnection = {
        hits.incrementAndGet()
        FakeConnection(payload, contentType)
    }

    private fun item(kind: AssetKind = AssetKind.Image) = AssetItem(
        kind = kind, source = "Openverse", id = "1", title = "jambo",
        author = "a", license = "CC0", pageUrl = "",
        downloadUrl = "http://assets.invalid/file.jpg",
        thumbnailUrl = null, durationSeconds = null, attribution = "credit",
    )

    private fun tempDir(): File = Files.createTempDirectory("assets-test").toFile()

    @Test
    fun `download writes the file`() {
        val dir = tempDir()
        val file = AssetsClient.download(item(), dir, opener = opener)
        assertEquals(1024L, file.length())
    }

    @Test
    fun `download refuses a wrong content type`() {
        contentType = "text/html"
        payload = "<html>not an image</html>".toByteArray()
        val dir = tempDir()
        try {
            AssetsClient.download(item(), dir, opener = opener)
            fail("expected AssetException")
        } catch (error: AssetException) {
            assertTrue(error.message!!.contains("text/html"))
        }
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun `download refuses past the size cap and leaves nothing`() {
        val dir = tempDir()
        try {
            AssetsClient.download(item(), dir, maxBytes = 512, opener = opener)
            fail("expected AssetException")
        } catch (error: AssetException) {
            assertTrue(error.message!!.contains("512"))
        }
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun `download is cancellable`() {
        val dir = tempDir()
        try {
            AssetsClient.download(item(), dir, isCancelled = { true }, opener = opener)
            fail("expected AssetException")
        } catch (error: AssetException) {
            assertEquals(AssetsClient.CANCELLED, error.message)
        }
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun `pixabay validation bypasses the search cache`() {
        contentType = "application/json"
        payload = """{"hits":[]}""".toByteArray()
        val cache = tempDir()
        // Prime the cache through the normal path, then prove the
        // no-cache path still asks the server (a wrong key must fail
        // even when a previous search is cached).
        AssetsClient.fetchPixabayJson("http://x/api", cache, "k", useCache = true, opener = opener)
        AssetsClient.fetchPixabayJson("http://x/api", cache, "k", useCache = true, opener = opener)
        assertEquals(1, hits.get())
        AssetsClient.fetchPixabayJson("http://x/api", cache, "k", useCache = false, opener = opener)
        assertEquals(2, hits.get())
    }

    @Test
    fun `credits record once atomically and survive a corrupt file`() {
        val dir = tempDir()
        assertTrue(AssetCredits.record(dir.path, item(), "a.jpg"))
        assertTrue(AssetCredits.record(dir.path, item(), "a.jpg"))
        assertEquals("credit", AssetCredits.text(dir.path))
        assertFalse(File(dir, "credits.json.tmp").exists())
        // A corrupt credits file is preserved, never silently wiped.
        File(dir, "credits.json").writeText("{broken")
        val other = item().copy(id = "2", attribution = "credit2")
        assertTrue(AssetCredits.record(dir.path, other, "b.jpg"))
        assertEquals("{broken", File(dir, "credits.json.bak").readText())
        assertEquals("credit2", AssetCredits.text(dir.path))
    }
}
