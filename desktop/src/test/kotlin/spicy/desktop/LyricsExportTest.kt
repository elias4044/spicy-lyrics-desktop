package spicy.desktop

import com.tx24.spicyplayer.lyrics.LrcConverter
import com.tx24.spicyplayer.network.data.LyricsAttribution
import com.tx24.spicyplayer.network.data.LyricsBlends
import com.tx24.spicyplayer.network.data.LyricsSourceDescriptor
import com.tx24.spicyplayer.network.data.RemoteLyricsPayload
import com.tx24.spicyplayer.network.data.RemoteLyricsSelection
import com.tx24.spicyplayer.network.data.RemoteLyricsSource
import com.tx24.spicyplayer.network.data.measuredQuality
import org.junit.Assert.*
import org.junit.Test

class LyricsExportTest {
    private val lrc = "[00:01.00]First line\n[00:03.00]Second line"
    private val ttml = requireNotNull(LrcConverter.toTtml(lrc))
    private fun selection(id: String, payload: RemoteLyricsPayload) =
        RemoteLyricsSelection(LyricsSourceDescriptor(id, id, 0, emptySet()), payload, payload.measuredQuality())

    @Test fun `exports native TTML LRC or plain text and preserves local LRC`() {
        assertEquals(LyricsExport(ttml, "ttml"), selection("amll_ttml_db", RemoteLyricsPayload(ttmlLyrics = ttml)).exportableLyrics())
        assertEquals(LyricsExport(lrc, "lrc"), selection("lrclib", RemoteLyricsPayload(syncedLyrics = lrc)).exportableLyrics())
        assertEquals(LyricsExport(lrc, "lrc"), selection("local", RemoteLyricsPayload(syncedLyrics = lrc, ttmlLyrics = ttml)).exportableLyrics())
        assertEquals(LyricsExport("First line", "txt"), selection("genius", RemoteLyricsPayload(plainLyrics = "First line")).exportableLyrics())
    }

    @Test fun `blocks Spicy providers credits and cached blends without provenance`() {
        val payload = RemoteLyricsPayload(ttmlLyrics = ttml)
        for (provider in listOf(RemoteLyricsSource.SPICY_ID, RemoteLyricsSource.RMM_ID, "spicy_unison")) {
            assertNull(selection(provider, payload).exportableLyrics())
        }
        val blend = LyricsBlends.ALL.first().id
        assertNull(selection(blend, payload).exportableLyrics())
        assertNull(selection(blend, payload.copy(sourceId = RemoteLyricsSource.SPICY_ID)).exportableLyrics())
        assertEquals(LyricsExport(ttml, "ttml"), selection(blend, payload.copy(sourceId = "lrclib")).exportableLyrics())
        assertNull(selection("custom", payload.copy(attribution = LyricsAttribution("Other", "Spicy Lyrics community"))).exportableLyrics())
    }

    @Test fun `exports saved lyrics in their original format except Spicy TTML`() {
        assertEquals(LyricsExport(lrc, "lrc"), savedLyricsExport(lrc))
        assertEquals(LyricsExport("[Chorus]\nFirst line", "txt"), savedLyricsExport("[Chorus]\nFirst line"))
        assertNull(savedLyricsExport("<tt xmlns:spicy=\"https://spicylyrics.org/ns/ttml\"/>"))
    }
}
