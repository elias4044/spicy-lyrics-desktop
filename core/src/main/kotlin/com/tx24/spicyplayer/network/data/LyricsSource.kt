package com.tx24.spicyplayer.network.data

import com.tx24.spicyplayer.platform.CoreLog
import com.tx24.spicyplayer.network.service.LyricsService
import com.tx24.spicyplayer.network.data.spotify.SpotifyTrackMatcher
import com.tx24.spicyplayer.network.model.LrclibSearchEntry
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import com.tx24.spicyplayer.network.service.LyricsServiceException
import javax.inject.Inject
import javax.inject.Singleton

private val STAMPS = Regex("""\[[^\]]*]""")
private val FEATURE = Regex("""\s*[\[(](?:feat(?:uring)?|ft)\.?\s+[^)\]]+[)\]]$""", RegexOption.IGNORE_CASE)
private val ARTIST_CREDIT = Regex("""\s+(?:feat(?:uring)?|ft)\.?\s+|[,;]""", RegexOption.IGNORE_CASE)

@Singleton
class LyricsSource @Inject constructor(
    private val lyricsService: LyricsService
) : RemoteLyricsProvider {

    override val descriptor = LyricsSourceDescriptor(
        id = "lrclib",
        displayName = "LRCLIB",
        defaultPriority = 100,
        capabilities = setOf(
            LyricsCapability.LINE_SYNC,
            LyricsCapability.PLAIN_TEXT,
        ),
        upstreamFamily = "lrclib",
        releaseChannel = SourceReleaseChannel.RECOMMENDED,
    )

    override suspend fun fetch(request: LyricsLookupRequest): ProviderResult {
        return try {
            if (request.durationSeconds <= 0) return searchFallback(request)
            val response = lyricsService.getSongLyrics(
                request.artist,
                request.title,
                request.album.takeIf { it.isNotBlank() },
                request.durationSeconds,
            )
            // An instrumental is a record with neither field filled in: no lyrics, not a broken answer.
            if (response.plainLyrics.isNullOrBlank() && response.syncedLyrics.isNullOrBlank()) {
                ProviderResult.Miss
            } else if (thin(response.plainLyrics, response.syncedLyrics, request.durationSeconds)) {
                // Records can be overwritten by anyone (Never Gonna Give You Up's reads "probe"):
                // a fuller copy of the same recording from the search beats a near-empty one.
                val fuller = runCatching { searchFallback(request) }.getOrNull() as? ProviderResult.Hit
                fuller ?: ProviderResult.Hit(RemoteLyricsPayload(plainLyrics = response.plainLyrics, syncedLyrics = response.syncedLyrics))
            } else ProviderResult.Hit(
                RemoteLyricsPayload(
                    plainLyrics = response.plainLyrics,
                    syncedLyrics = response.syncedLyrics,
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: LyricsServiceException) {
            when (e.status) {
                404 -> runCatching { searchFallback(request) }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    ProviderResult.Unavailable(ProviderFailureCategory.NETWORK, error.message, retryable = true)
                }
                429 -> ProviderResult.CoolingDown(
                    RetryAfterParser.deadline(e.retryAfter)
                )
                // The exact lookup is overloaded far more often than the search: ask that before queueing.
                503 -> runCatching { searchFallback(request) }.getOrNull()?.takeIf { it is ProviderResult.Hit }
                    ?: ProviderResult.Queued(
                        e.retryAfter?.let {
                            RetryAfterParser.deadline(it, Instant.now())
                        }
                    )
                401, 403 -> ProviderResult.Unavailable(
                    category = ProviderFailureCategory.AUTHENTICATION,
                    message = "LRCLIB rejected the request (HTTP ${e.status})",
                )
                in 400..499 -> ProviderResult.Unavailable(
                    category = ProviderFailureCategory.CLIENT_REQUEST,
                    message = "LRCLIB request was invalid (HTTP ${e.status})",
                )
                else -> {
                    CoreLog.w("LyricsSource") { "lrclib request failed with HTTP ${e.status}" }
                    val fallback = runCatching { searchFallback(request) }.getOrNull()
                    if (fallback is ProviderResult.Hit) fallback else ProviderResult.Unavailable(
                        category = ProviderFailureCategory.SERVER,
                        message = "LRCLIB server error (HTTP ${e.status})",
                        retryable = e.status >= 500,
                    )
                }
            }
        } catch (e: SocketTimeoutException) {
            ProviderResult.Unavailable(
                category = ProviderFailureCategory.TIMEOUT,
                message = e.message,
                retryable = true,
            )
        } catch (e: IOException) {
            ProviderResult.Unavailable(
                category = ProviderFailureCategory.NETWORK,
                message = e.message,
                retryable = true,
            )
        } catch (e: Exception) {
            ProviderResult.Unavailable(
                category = ProviderFailureCategory.UNKNOWN,
                message = e.message,
            )
        }
    }

    private suspend fun searchFallback(request: LyricsLookupRequest): ProviderResult {
        val candidates = lyricsService.searchSongLyrics(request.artist, request.title)
        val artist = primaryArtist(request.artist)
        val title = request.title.replace(FEATURE, "").trim()
        val match = chooseSearchResult(request, candidates) ?: if (artist != request.artist || title != request.title) {
            chooseSearchResult(request, lyricsService.searchSongLyrics(artist, title))
        } else null
        if (match == null) return ProviderResult.Miss
        return ProviderResult.Hit(RemoteLyricsPayload(match.plainLyrics, match.syncedLyrics))
    }

    private fun primaryArtist(artist: String) = artist.split(ARTIST_CREDIT, limit = 2).first().trim()

    /** Too little to be a song's lyrics: under three lines and eight words, for a song over a minute long. */
    fun thin(plain: String?, synced: String?, durationSeconds: Int): Boolean {
        if (durationSeconds in 1..60) return false
        val lines = (synced?.takeIf(String::isNotBlank) ?: plain.orEmpty()).lines()
            .map { it.replace(STAMPS, "").trim() }.filter(String::isNotEmpty)
        return lines.size < 3 && lines.sumOf { it.split(Regex("""\s+""")).size } < 8
    }

    fun chooseSearchResult(request: LyricsLookupRequest, candidates: List<LrclibSearchEntry>): LrclibSearchEntry? {
        fun normalizedTitle(title: String) = SpotifyTrackMatcher.normalize(title.replace(FEATURE, ""))
        fun albumMatches(entry: LrclibSearchEntry) = request.album.isNotBlank() &&
            SpotifyTrackMatcher.normalize(entry.albumName.orEmpty()) == SpotifyTrackMatcher.normalize(request.album)
        val exactArtist = SpotifyTrackMatcher.normalize(request.artist)
        val primary = SpotifyTrackMatcher.normalize(primaryArtist(request.artist))
        if (primary.isBlank()) return null
        val matching = candidates
            .filter { normalizedTitle(it.trackName.orEmpty()) == normalizedTitle(request.title) }
            .filter {
                val artist = it.artistName.orEmpty()
                SpotifyTrackMatcher.normalize(artist) == exactArtist ||
                    SpotifyTrackMatcher.normalize(primaryArtist(artist)) == primary &&
                    (request.durationSeconds > 0 || albumMatches(it))
            }
            .filter {
                val duration = it.duration ?: return@filter false
                request.durationSeconds <= 0 || kotlin.math.abs(duration - request.durationSeconds) <= 8
            }
        val releases = if (request.durationSeconds > 0) matching else matching.filter(::albumMatches).ifEmpty { matching }
        if (request.durationSeconds <= 0 && releases.isNotEmpty() &&
            releases.maxOf { requireNotNull(it.duration) } - releases.minOf { requireNotNull(it.duration) } > 3) return null
        return releases.asSequence()
            .filter { !it.syncedLyrics.isNullOrBlank() || !it.plainLyrics.isNullOrBlank() }
            .filterNot { thin(it.plainLyrics, it.syncedLyrics, requireNotNull(it.duration).toInt()) }
            .sortedWith(compareByDescending<LrclibSearchEntry>(::albumMatches).thenByDescending {
                SpotifyTrackMatcher.normalize(it.artistName.orEmpty()) == exactArtist
            }.thenBy { if (request.durationSeconds <= 0) 0.0 else kotlin.math.abs(requireNotNull(it.duration) - request.durationSeconds) })
            .firstOrNull()
    }
}
