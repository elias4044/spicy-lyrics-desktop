package spicy.desktop

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.Base64
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArtworkCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `failed artwork receives exactly three retries five seconds apart`() {
        val retry = ArtworkRetry()
        assertTrue(retry.due("song", 0))
        for (attempt in 0..3) {
            val now = attempt * 5_000L
            assertTrue(retry.due("song", now))
            retry.completed(false, now)
            assertFalse(retry.due("song", now + 4_999))
        }
        assertFalse(retry.due("song", 1_000_000))
        assertTrue(retry.due("other", 1_000_000))
        retry.completed(true, 1_000_000)
        assertFalse(retry.due("other", 2_000_000))
        retry.reset()
        assertTrue(retry.due("other", 2_000_000))
    }

    @Test fun `artwork survives a restart and corrupt entries are recoverable`() {
        val folder = temporary.newFolder()
        val cache = ArtworkCache(folder)
        val image = BufferedImage(900, 900, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().useGraphics { it.color = Color.RED; it.fillRect(0, 0, 900, 900) }
        val saved = cache.put("song", image)
        assertEquals(900, saved.width)
        assertSame(saved, cache.get("song"))
        val restarted = ArtworkCache(folder)
        assertEquals(Color.RED.rgb, restarted.get("song")!!.getRGB(10, 10))
        folder.listFiles()!!.single().writeText("not an image")
        assertNull(ArtworkCache(folder).get("song"))
        assertTrue(folder.listFiles()!!.isEmpty())
        cache.put("song", image)
        cache.clear()
        assertNull(cache.get("song"))
        assertNull(ArtworkCache(folder).get("song"))
    }

    @Test fun `disk cache stays bounded and local file changes invalidate artwork`() {
        val folder = temporary.newFolder()
        val cache = ArtworkCache(folder, maxEntries = 2)
        val image = BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB)
        repeat(4) { cache.put("song-$it", image) }
        assertEquals(2, folder.listFiles()!!.size)
        val local = temporary.newFile("song.mp3")
        val track = Track("song", "artist", file = local.absolutePath)
        val before = artworkKey(track)
        local.writeText("replacement audio")
        assertNotEquals(before, artworkKey(track))
    }

    @Test fun `browser reconnect restores cached artwork without downloading it again`() {
        val data = temporary.newFolder()
        val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().useGraphics { it.color = Color.BLUE; it.fillRect(0, 0, 8, 8) }
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(image, "jpeg", it) }.toByteArray()
        val client = HttpClient.newHttpClient()
        fun report(link: BrowserLink, tab: String, art: String?): String {
            val body = com.google.gson.Gson().toJson(mapOf("tab" to tab, "title" to "song", "artist" to "artist",
                "album" to "album", "duration" to 10_000, "position" to 1_000, "playing" to true, "artwork" to art))
            return client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:${BrowserLink.PORT}/browser"))
                .header("Authorization", "Bearer ${link.token}").POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString()).also { assertEquals(200, it.statusCode()) }.body()
        }
        var state: MediaState? = null
        BrowserLink(data, { state = it }).use { link ->
            link.start()
            assertTrue(report(link, "first", Base64.getEncoder().encodeToString(jpeg)).contains("\"artworkCached\":true"))
        }
        SwingUtilities.invokeAndWait {}
        assertNotNull(state?.art)
        state = null
        BrowserLink(data, { state = it }).use { link ->
            link.start()
            assertTrue(report(link, "new-tab", null).contains("\"artworkCached\":true"))
        }
        SwingUtilities.invokeAndWait {}
        assertNotNull(state?.art)
        assertNull(decodeArtwork("invalid".toByteArray()))
    }
}
