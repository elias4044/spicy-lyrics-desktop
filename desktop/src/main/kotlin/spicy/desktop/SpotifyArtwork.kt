package spicy.desktop

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.tx24.spicyplayer.network.data.awaitResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.image.BufferedImage
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal class SpotifyArtwork(client: OkHttpClient, private val gson: Gson) {
    private val http = client.newBuilder().callTimeout(6, TimeUnit.SECONDS).followRedirects(false).build()

    suspend fun find(id: String, catalogCover: String?): BufferedImage? {
        if (spotifyTrackId(id) == null) return null
        attempt { load(catalogCover) }?.let { return it }
        attempt {
            val url = "https://open.spotify.com/oembed".toHttpUrl().newBuilder()
                .addQueryParameter("url", "https://open.spotify.com/track/$id").build()
            load(json(url.toString(), Embed::class.java)?.thumbnail_url)
        }?.let { return it }

        val url = "https://downloadcover.art/api/apee".toHttpUrl().newBuilder()
            .addQueryParameter("inputType", "tracks").addQueryParameter("id", id).build()
        val result = attempt { json(url.toString(), TrackResult::class.java) }?.takeIf { it.id == id } ?: return null
        val images = result.album?.images.orEmpty().filterNotNull()
            .sortedBy { abs((it.width ?: 0).toLong() - 640) }
        for (image in images.distinctBy { it.url }.take(3)) {
            attempt { load(image.url) }?.let { return it }
        }
        return null
    }

    private suspend fun <T> json(url: String, type: Class<T>): T? =
        http.newCall(Request.Builder().url(url).build()).awaitResponse().use { response ->
            if (!response.isSuccessful) return@use null
            val bytes = response.body?.byteStream()?.readNBytes(128 * 1024 + 1) ?: return@use null
            if (bytes.size > 128 * 1024) return@use null
            gson.fromJson(bytes.toString(Charsets.UTF_8), type)
        }

    private suspend fun load(value: String?): BufferedImage? {
        val url = value?.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.port == 443 && (it.host == "i.scdn.co" || it.host == "image-cdn-ak.spotifycdn.com")
        } ?: return null
        return http.newCall(Request.Builder().url(url).build()).awaitResponse().use(::readArtwork)
    }

    private suspend fun <T> attempt(fetch: suspend () -> T?): T? = try {
        fetch()
    } catch (_: IOException) {
        null
    } catch (_: JsonParseException) {
        null
    }

    private class Embed(val thumbnail_url: String?)
    private class TrackResult(val id: String?, val album: Album?)
    private class Album(val images: List<AlbumImage?>?)
    private class AlbumImage(val url: String?, val width: Int?)
}
