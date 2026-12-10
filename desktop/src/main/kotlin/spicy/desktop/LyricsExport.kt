package spicy.desktop

import com.tx24.spicyplayer.lyrics.LrcConverter
import com.tx24.spicyplayer.network.data.LyricsBlends
import com.tx24.spicyplayer.network.data.RemoteLyricsPayload
import com.tx24.spicyplayer.network.data.RemoteLyricsQuality
import com.tx24.spicyplayer.network.data.RemoteLyricsSelection
import com.tx24.spicyplayer.network.data.RemoteLyricsSource
import com.tx24.spicyplayer.network.data.measuredQuality
import com.tx24.spicyplayer.network.data.providers.SpicyUnisonLyricsProvider

internal data class LyricsExport(val text: String, val extension: String)

private val spicyProviders = setOf(RemoteLyricsSource.SPICY_ID, RemoteLyricsSource.RMM_ID, SpicyUnisonLyricsProvider.ID)
private const val SPICY_TTML_NAMESPACE = "https://spicylyrics.org/ns/ttml"

internal fun RemoteLyricsSelection.exportableLyrics(): LyricsExport? {
    val attribution = payload.attribution
    if (source.id in spicyProviders || payload.sourceId in spicyProviders ||
        RemoteLyricsSource.SPICY_OWN_ORIGINS.any {
            it.equals(attribution?.providerName, ignoreCase = true) || it.equals(attribution?.originName, ignoreCase = true)
        } ||
        payload.ttmlLyrics?.contains(SPICY_TTML_NAMESPACE) == true) return null

    if (LyricsBlends.byId(source.id) != null && payload.sourceId == null) return null
    if (source.id == "local") {
        payload.syncedLyrics?.takeIf(String::isNotBlank)?.let { return LyricsExport(it, "lrc") }
    }
    val ttml = payload.ttmlLyrics?.takeIf {
        RemoteLyricsPayload(ttmlLyrics = it).measuredQuality() != RemoteLyricsQuality.NONE
    }
    return ttml?.let { LyricsExport(it, "ttml") }
        ?: payload.syncedLyrics?.takeIf(String::isNotBlank)?.let { LyricsExport(it, "lrc") }
        ?: payload.plainLyrics?.takeIf(String::isNotBlank)?.let { LyricsExport(it, "txt") }
}

internal fun savedLyricsExport(text: String): LyricsExport? {
    val body = text.trimStart().removePrefix("\uFEFF").trimStart()
    if (body.isEmpty() || body.startsWith("<") && body.contains(SPICY_TTML_NAMESPACE)) return null
    val extension = when {
        body.startsWith("<") -> "ttml"
        LrcConverter.toTtml(body) != null -> "lrc"
        else -> "txt"
    }
    return LyricsExport(text, extension)
}
