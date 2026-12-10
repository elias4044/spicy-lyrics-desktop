package spicy.desktop

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.tx24.spicyplayer.network.data.awaitResponse
import com.tx24.spicyplayer.network.data.spotify.SpotifyTrackMatcher.normalize
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.image.BufferedImage
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal class CoverArtArchive(client: OkHttpClient, private val gson: Gson) {
    private val http = client.newBuilder().callTimeout(5, TimeUnit.SECONDS).followRedirects(false).build()
    private val searchLock = Mutex()
    private var lastSearch: Long? = null

    suspend fun find(track: Track): BufferedImage? {
        val metadata = track.lookup()
        if (metadata.artist.isBlank() || metadata.title.isBlank()) return null
        if (metadata.album.isBlank() && track.duration <= 0) return null
        val search = "https://musicbrainz.org/ws/2/recording".toHttpUrl().newBuilder()
            .addQueryParameter("query", "recording:${phrase(metadata.title)} AND artist:${phrase(metadata.artist)}")
            .addQueryParameter("fmt", "json").addQueryParameter("limit", "20").build()
        val response = searchLock.withLock {
            lastSearch?.let { delay((1_100L - (nowMs() - it)).coerceAtLeast(0)) }
            lastSearch = nowMs()
            http.newCall(Request.Builder().url(search).header("User-Agent", DESKTOP_USER_AGENT).build())
                .awaitResponse().use {
                    if (it.isSuccessful) gson.fromJson(it.body?.charStream(), SearchResult::class.java) else null
                }
        } ?: return null
        for (release in releaseIds(track, response.recordings.orEmpty())) {
            fetchCover(release)?.let { return it }
        }
        return null
    }

    private suspend fun fetchCover(release: String): BufferedImage? {
        var url = "https://coverartarchive.org/release/$release/front-500".toHttpUrl()
        repeat(4) {
            val redirect = http.newCall(Request.Builder().url(url).build()).awaitResponse().use { response ->
                if (response.isSuccessful) return readArtwork(response)
                response.header("Location")?.takeIf { response.isRedirect } ?: return null
            }
            val destination = url.resolve(redirect) ?: return null
            val host = destination.host
            val archiveHost = host == "archive.org" || host.endsWith(".archive.org")
            if (!archiveHost && host != "coverartarchive.org") return null
            if (destination.port != if (destination.isHttps) 443 else 80) return null
            url = destination.newBuilder().scheme("https").port(443).build()
        }
        return null
    }

    private class SearchResult(val recordings: List<Recording>?)
    internal data class Recording(val id: String?, val title: String?, val length: Long?,
                                  @SerializedName("artist-credit") val credits: List<Credit>?, val releases: List<Release>?)
    internal data class Credit(val name: String?, @SerializedName("joinphrase") val join: String?)
    internal data class Release(val id: String?, val title: String?, val status: String?, val date: String?,
                                @SerializedName("release-group") val group: ReleaseGroup?)
    internal data class ReleaseGroup(@SerializedName("secondary-types") val types: List<String>?)

    companion object {
        private val mbid = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

        private fun phrase(value: String) = "\"" + value.take(200).replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        internal fun releaseIds(track: Track, recordings: List<Recording>): List<String> {
            val metadata = track.lookup()
            val artist = normalize(metadata.artist)
            val album = normalize(metadata.album)
            val title = normalize(metadata.title)
            if (artist.isBlank() || title.isBlank()) return emptyList()
            val matches = recordings.filter { recording ->
                val credits = recording.credits.orEmpty()
                val byline = credits.joinToString("") { it.name.orEmpty() + it.join.orEmpty() }
                val artistMatches = normalize(byline) == artist ||
                    normalize(credits.joinToString(", ") { it.name.orEmpty() }) == artist
                normalize(recording.title.orEmpty()) == title && artistMatches &&
                    (track.duration <= 0 || recording.length?.let { abs(it - track.duration) <= 5_000 } == true)
            }
            if (album.isBlank() && (track.duration <= 0 || matches.map { it.id }.distinct().size != 1)) return emptyList()
            return matches.flatMap { it.releases.orEmpty() }
                .filter {
                    if (album.isNotBlank()) normalize(it.title.orEmpty()) == album
                    else it.status.equals("Official", ignoreCase = true) && "Compilation" !in it.group?.types.orEmpty()
                }
                .sortedBy { it.date?.takeIf(String::isNotBlank) ?: "9999" }
                .mapNotNull { it.id?.takeIf(mbid::matches) }.distinct().take(3)
        }
    }
}
