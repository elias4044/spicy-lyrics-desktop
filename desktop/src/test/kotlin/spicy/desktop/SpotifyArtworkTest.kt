package spicy.desktop

import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO

class SpotifyArtworkTest {
    private val id = "7AZyggRo3QctlHfOorHkzt"

    @Test fun `falls back to the best DownloadCover image when Spotify misses`() = runBlocking {
        val requests = mutableListOf<String>()
        val pixels = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(5, 5, BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            requests += url.host
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            when (url.host) {
                "open.spotify.com" -> throw IOException("unavailable")
                "downloadcover.art" -> {
                    assertEquals("/api/apee", url.encodedPath)
                    assertEquals("tracks", url.queryParameter("inputType"))
                    assertEquals(id, url.queryParameter("id"))
                    response.body("""
                        {"id":"$id","album":{"images":[
                          {"url":"https://i.scdn.co/image/small","width":64},
                          {"url":"https://i.scdn.co/image/large","width":640}
                        ]}}
                    """.trimIndent().toResponseBody())
                }
                "i.scdn.co" -> {
                    assertEquals("/image/large", url.encodedPath)
                    response.body(pixels.toResponseBody())
                }
                else -> error("Unexpected artwork host")
            }.build()
        }.build()
        assertEquals(5, SpotifyArtwork(client, Gson()).find(id, null)?.width)
        assertEquals(listOf("open.spotify.com", "downloadcover.art", "i.scdn.co"), requests)
    }

    @Test fun `ignores artwork for a mismatched track or an untrusted image host`() = runBlocking {
        for ((reportedId, artworkHost) in listOf("incorrect" to "i.scdn.co", id to "example.org")) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                when (request.url.host) {
                    "open.spotify.com" -> response.code(404).body("".toResponseBody())
                    "downloadcover.art" -> response.body(
                        """{"id":"$reportedId","album":{"images":[{"url":"https://$artworkHost/image/cover","width":640}]}}"""
                            .toResponseBody()
                    )
                    else -> error("Unexpected image download")
                }.build()
            }.build()
            assertNull(SpotifyArtwork(client, Gson()).find(id, null))
        }
    }
}
