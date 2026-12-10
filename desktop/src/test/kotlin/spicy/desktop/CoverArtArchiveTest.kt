package spicy.desktop

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import spicy.desktop.CoverArtArchive.Credit
import spicy.desktop.CoverArtArchive.Recording
import spicy.desktop.CoverArtArchive.Release
import spicy.desktop.CoverArtArchive.ReleaseGroup
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class CoverArtArchiveTest {
    private val album = "f1b6eead-1ce6-4c96-ae02-e38bcf1d0001"
    private val collection = "f1b6eead-1ce6-4c96-ae02-e38bcf1d0002"
    private val song = Recording("recording", "Song", 183_000, listOf(Credit("Artist", null)), listOf(
        Release(collection, "Greatest Hits", "Official", "2005", ReleaseGroup(listOf("Compilation"))),
        Release(album, "Studio Album", "Official", "2007", ReleaseGroup(emptyList())),
    ))

    @Test fun `requires the reported album and rejects a different version or artist`() {
        val track = Track("Song", "Artist", "Studio Album")
        val candidates = listOf(song.copy(title = "Song (Live)"), song.copy(credits = listOf(Credit("Other", null))))
        assertEquals(emptyList<String>(), CoverArtArchive.releaseIds(track, candidates))
        assertEquals(listOf(album), CoverArtArchive.releaseIds(track, candidates + song))
        assertEquals(emptyList<String>(), CoverArtArchive.releaseIds(track.copy(album = "Other Album"), listOf(song)))
    }

    @Test fun `without an album requires a unique recording of the right length`() {
        val track = Track("Song", "Artist", duration = 183_000)
        assertEquals(listOf(album), CoverArtArchive.releaseIds(track, listOf(song)))
        assertEquals(emptyList<String>(), CoverArtArchive.releaseIds(track.copy(duration = 200_000), listOf(song)))
        assertEquals(emptyList<String>(), CoverArtArchive.releaseIds(track, listOf(song, song.copy(id = "different"))))
    }

    @Test fun `fetches the matched front cover through the archive redirect`() = runBlocking {
        val requests = mutableListOf<String>()
        val image = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.host
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            when (request.url.host) {
                "musicbrainz.org" -> response.body("""
                    {"recordings":[{"id":"recording","title":"Song","length":183000,
                      "artist-credit":[{"name":"Artist","joinphrase":""}],
                      "releases":[{"id":"$album","title":"Studio Album","status":"Official"}]}]}
                """.trimIndent().toResponseBody())
                "coverartarchive.org" -> {
                    assertEquals("/release/$album/front-500", request.url.encodedPath)
                    response.code(307).header("Location", "http://archive.org/download/cover.png").body("".toResponseBody())
                }
                "archive.org" -> {
                    assertEquals("https", request.url.scheme)
                    response.body(image.toResponseBody())
                }
                else -> error("Unexpected host")
            }.build()
        }.build()
        assertNotNull(CoverArtArchive(client, Gson()).find(Track("Song", "Artist", "Studio Album", 183_000)))
        assertEquals(listOf("musicbrainz.org", "coverartarchive.org", "archive.org"), requests)
    }
}
