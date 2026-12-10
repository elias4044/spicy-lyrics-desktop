package spicy.desktop

import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.tx24.spicyplayer.lyrics.LocalLyricsStore
import com.tx24.spicyplayer.lyrics.LrcConverter
import com.tx24.spicyplayer.lyrics.LyricsFolderIndex
import com.tx24.spicyplayer.lyrics.LyricsState
import com.tx24.spicyplayer.lyrics.RemoteLyricsAdapter
import com.tx24.spicyplayer.network.data.*
import com.tx24.spicyplayer.network.data.providers.*
import com.tx24.spicyplayer.network.data.spotify.*
import com.tx24.spicyplayer.network.service.HttpLyricsService
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal const val DESKTOP_USER_AGENT = "SpicyLyricsDesktop/0.1 (+https://github.com/elias4044/spicy-lyrics-desktop)"
internal const val LRC_RED_USER_AGENT = "SpicyLyricsDesktop/0.1 (+https://github.com/elias4044/spicy-lyrics-desktop; hello@elias4044.com)"

class LyricsEngine(private val data: File, private val settings: SettingsStore) {
    val client = okhttp3.OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .cache(okhttp3.Cache(File(data, "http-cache"), 64L * 1024 * 1024))
        .readTimeout(12, TimeUnit.SECONDS).callTimeout(17, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val host = request.url.host
            val agent = request.header("User-Agent")
            val useDesktopAgent = host == "spicylyrics.org" || host.endsWith(".spicylyrics.org") ||
                host == "spicetify.app" || host.endsWith(".spicetify.app") ||
                agent.isNullOrBlank() || agent.startsWith("okhttp/")
            val identity = when {
                host == "lrc.red" || host.endsWith(".lrc.red") -> LRC_RED_USER_AGENT
                useDesktopAgent -> DESKTOP_USER_AGENT
                else -> null
            }
            chain.proceed(identity?.let { request.newBuilder().header("User-Agent", it).build() } ?: request)
        }.build()
    val gson = GsonBuilder().registerTypeAdapter(Instant::class.java, object : TypeAdapter<Instant>() {
        override fun write(out: JsonWriter, value: Instant) { out.value(value.toString()) }
        override fun read(input: JsonReader): Instant = Instant.parse(input.nextString())
    }.nullSafe()).create()
    internal val spotifyArtwork = SpotifyArtwork(client, gson)
    internal val coverArtArchive = CoverArtArchive(client, gson)
    val local = LocalLyricsStore(File(data, "local-lyrics"))
    private val cache = File(data, "lyrics-cache")
    private val cacheLock = Any()
    private var cacheGeneration = 0L
    private val cooldown = ProviderCooldownTracker()
    private val nativeNames = NativeNames(client, gson)
    private val genius = GeniusSongPages(client, gson)
    private val synced = ConcurrentHashMap<String, Long>().apply { putAll(settings.value.modelSyncs) }
    private val lrcRed = LrcRedLyricsProvider(client, gson, synced)
    private data class Catalog(val key: String, val custom: List<CustomLyricsSource>,
                               val providers: Set<RemoteLyricsProvider>, val spotify: SpotifyTrackResolver)
    @Volatile private var catalog: Catalog? = null

    @Synchronized
    private fun catalog(config: Settings): Catalog {
        catalog?.takeIf { it.key == config.clientKey && it.custom == config.custom }?.let { return it }
        val key = SpicyLyricsKey.resolve(config.clientKey, System.getenv("SPICY_LYRICS_CLIENT_KEY").orEmpty())
        val spotify = SpotifyTrackResolver(AnonymousSpotifyCatalogSearch(client, gson),
            SpicyTrackSearch(client, gson, key), BiniLinkIds(client, gson))
        val builtIn = setOf(
            SpicyLyricsProvider(client, gson, spotify, key),
            AmllLyricsProvider(client, gson),
            UnisonLyricsProvider(client, gson),
            SpicyUnisonLyricsProvider(client, gson, spotify),
            RmmRevivalLyricsProvider(client, gson),
            lrcRed,
            KugouLyricsProvider(client, gson),
            QqMusicLyricsProvider(client, gson),
            KuwoLyricsProvider(client),
            NetEaseLyricsProvider(client, gson),
            LyricsSource(HttpLyricsService(client, gson)),
            LrcMuxLyricsProvider(client, gson),
            GeniusLyricsProvider(genius),
            YouTubeTranscriptLyricsProvider(client, gson),
        )
        return Catalog(config.clientKey, config.custom, builtIn + config.custom.mapIndexed { index, custom ->
            CustomLyricsProvider(custom, client, spotify, 1_000 + index, DESKTOP_USER_AGENT)
        }, spotify)
            .also { catalog = it }
    }

    fun descriptors(config: Settings = settings.value) = catalog(config).providers.map { it.descriptor }

    internal suspend fun matchSpotify(track: Track, config: Settings): SpotifyTrackCandidate? {
        val request = track.lookup()
        if (request.artist.isBlank()) return null
        val metadata = LocalTrackMetadata(request.title, request.artist, request.album, request.durationSeconds * 1_000L)
        val match = catalog(config).spotify.resolve(metadata) as? SpotifyTrackResolution.Matched
        return match?.track?.candidate
    }

    internal fun enabledProviders(config: Settings): List<LyricsSourceDescriptor> {
        val descriptors = descriptors(config)
        val ranking = SourceRanking(descriptors, config.policy)
        return descriptors.filter { ranking.asked(it.id) }.sortedBy { ranking.bestPlace(it.id) }
    }

    suspend fun resolve(track: Track, config: Settings, override: String?, only: String? = null,
                        refresh: Boolean = false,
                        update: suspend (RemoteLyricsResolution) -> Unit): RemoteLyricsResolution {
        val request = track.lookup(config.spotifyIds[track.key])
        if (refresh) client.cache?.evictAll()
        val providers = catalog(config).providers
        val ranking = SourceRanking(providers.map { it.descriptor }, config.policy)
        if (only == null || only == "local") {
            val text = override ?: local.get(request.title, request.artist) ?: linkedLyrics(track, config)
            if (text != null) asSelection(text, if (override == null) "Local lyrics" else "Imported lyrics")?.let {
                return RemoteLyricsResolution.Found(it, emptyList())
            }
            if (only == "local") return RemoteLyricsResolution.NotFound(emptyList())
        }
        val policy = if (only == null) config.policy else {
            if (!ranking.asked(only)) return RemoteLyricsResolution.NotFound(emptyList())
            config.policy.copy(pairs = ranking.origins.flatMap { origin ->
                origin.providerIds.map { SourcePair(origin.id, it).key to (it == only && ranking.live(origin, it)) }
            }.toMap())
        }
        fun cacheFile(length: Int): File {
            val inputs = listOf("attribution-v2", request.copy(durationSeconds = length),
                policy, config.custom.map { it.revision }, config.clientKey)
            val key = gson.toJson(if (only == null) inputs else inputs + only)
            return File(cache, LocalLyricsStore.keyOf(track.key, key) + ".json")
        }
        val cacheEpoch = synchronized(cacheLock) { cacheGeneration }
        val file = cacheFile(request.durationSeconds)
        if (!refresh) {
            readCached(file)?.let { return it }
            // Some players round the same duration differently between plays.
            if (request.durationSeconds > 1) {
                readCached(cacheFile(request.durationSeconds - 1))?.let { return it }
                readCached(cacheFile(request.durationSeconds + 1))?.let { return it }
            }
        }
        val source = RemoteLyricsSource(providers, cooldown, nativeNames = nativeNames::of)
        val result = source.resolveLyrics(request, policy, onUpdate = update)
        currentCoroutineContext().ensureActive()
        if (result is RemoteLyricsResolution.Found) synchronized(cacheLock) {
            if (cacheEpoch == cacheGeneration) runCatching { atomicText(file, gson.toJson(result)) }
        }
        return result
    }

    private fun readCached(file: File): RemoteLyricsResolution.Found? {
        val age = System.currentTimeMillis() - file.lastModified()
        if (age !in 0 until TimeUnit.DAYS.toMillis(7)) return null
        return runCatching {
            val saved = gson.fromJson(file.readText(), RemoteLyricsResolution.Found::class.java)
            // Rebuild older blends before offering export so the underlying provider is known.
            if (LyricsBlends.byId(saved.selection.source.id) != null && saved.selection.payload.sourceId == null) {
                return@runCatching null
            }
            val incomplete = saved.attempts.any {
                it.outcome in setOf(ProviderAttemptOutcome.UNAVAILABLE, ProviderAttemptOutcome.COOLING_DOWN,
                    ProviderAttemptOutcome.QUEUED, ProviderAttemptOutcome.PENDING)
            }
            saved.takeIf { it.selection.quality != RemoteLyricsQuality.NONE &&
                (!incomplete || age < TimeUnit.MINUTES.toMillis(20)) }
        }.getOrNull()
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cacheGeneration++
            cache.listFiles()?.filter { it.extension == "json" }?.forEach { it.delete() }
        }
        genius.clear()
        client.cache?.evictAll()
    }

    fun close() {
        client.cache?.close()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    fun asSelection(text: String, label: String): RemoteLyricsSelection? {
        val value = text.trim().removePrefix("\uFEFF")
        val ttml = value.takeIf { it.startsWith("<") } ?: LrcConverter.toTtml(value)
        val payload = if (ttml != null) {
            RemoteLyricsPayload(ttmlLyrics = ttml, syncedLyrics = value.takeUnless { it.startsWith("<") })
        } else RemoteLyricsPayload(plainLyrics = value)
        val quality = payload.measuredQuality()
        if (quality == RemoteLyricsQuality.NONE) return null
        return RemoteLyricsSelection(LyricsSourceDescriptor("local", label, 0, emptySet()), payload, quality)
    }

    private fun linkedLyrics(track: Track, config: Settings): String? {
        val adjacent = track.file?.let(::File)?.let { file ->
            listOf("ttml", "lrc", "txt").map { File(file.parentFile, file.nameWithoutExtension + "." + it) }.firstOrNull { it.isFile }
        }
        if (adjacent != null) return runCatching { readLyricFile(adjacent) }.getOrNull()
        if (config.lyricsFolder.isBlank()) return null
        return runCatching {
            val folder = File(config.lyricsFolder)
            val index = folder.walkTopDown().maxDepth(16).filter { it.isFile && it.extension.lowercase() in setOf("lrc", "ttml") }
                .take(10_000).mapNotNull { file ->
                    runCatching {
                        LyricsFolderIndex.File(file.absolutePath, file.name, file.lastModified(),
                            LyricsFolderIndex.songsOf(file.name, readLyricFile(file)))
                    }.getOrNull()
                }.toList()
            LyricsFolderIndex.find(index, track.title, track.artist)?.let { readLyricFile(File(it.id)) }
        }.getOrNull()
    }

    suspend fun modelSync(track: Track): ModelSyncResult {
        val config = settings.value
        val ranking = SourceRanking(descriptors(config), config.policy)
        val origin = ranking.origins.firstOrNull { it.id == LyricsOrigins.LRC_RED_AI }
        if (origin == null || !ranking.live(origin, lrcRed.descriptor.id)) return ModelSyncResult.Failed("Enable lrc.red AI syncs in Sources.")
        return lrcRed.requestSync(track.lookup(config.spotifyIds[track.key])).also {
            if (it is ModelSyncResult.Synced) {
                settings.update { value -> value.copy(modelSyncs = synced.toMap()) }
                clearCache()
            }
        }
    }

    suspend fun render(selection: RemoteLyricsSelection, track: Track, config: Settings): LyricsState.Ready {
        val ready = RemoteLyricsAdapter.render(selection, track.duration, config.backgroundVocals, config.romanization, config.writtenJapanese)
        if (!config.romanization || !config.humanRomanization || !RemoteLyricsAdapter.wantsHumanRomanization(ready)) return ready
        val request = track.lookup(config.spotifyIds[track.key])
        val lines = try {
            GeniusRomanizationSource(genius).find(request.title, request.artist, RemoteLyricsAdapter.romanizedTexts(ready))
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            null
        }
        return if (lines.isNullOrEmpty()) ready else RemoteLyricsAdapter.withHumanRomanization(ready, lines)
    }

    suspend fun humanTranslation(track: Track, target: String) =
        GeniusTranslationSource(genius).find(track.title, track.artist, target)
}

fun readLyricFile(file: File): String {
    require(file.length() in 1..8_000_000) { "Choose a lyric file smaller than 8 MB." }
    return file.readText()
}
