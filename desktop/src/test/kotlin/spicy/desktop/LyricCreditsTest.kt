package spicy.desktop

import com.tx24.spicyplayer.lyrics.LyricsState
import com.tx24.spicyplayer.network.data.LyricsContributor
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.SwingUtilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricCreditsTest {
    @Test fun communityCreditsKeepBothProfileLinks() {
        val uploader = LyricsContributor("Uploader", "https://spicylyrics.org/uid/1")
        val maker = LyricsContributor("Maker", "https://spicylyrics.org/uid/2")
        val lyrics = lyrics("Spicy Lyrics").copy(uploader = uploader, maker = maker)

        assertEquals(listOf(
            LyricCredit("Spicy Lyrics"),
            LyricCredit("Uploaded by Uploader", uploader.profileUrl),
            LyricCredit("Made by Maker", maker.profileUrl),
        ), lyricCredits(lyrics))
        assertEquals(2, lyricCredits(lyrics.copy(maker = null)).size)
    }

    @Test fun catalogueAndUnknownResponsesHaveOnlyASourceCredit() {
        assertEquals(listOf(LyricCredit("Apple Music")), lyricCredits(lyrics("Apple Music")))
        assertEquals(listOf(LyricCredit("Unknown source")), lyricCredits(lyrics("Unknown source")))
    }

    @Test fun cachedLrcRedLyricsAndBlendsKeepTheServiceLink() {
        assertEquals(
            listOf(LyricCredit("lrc.red", "https://lrc.red/"), LyricCredit("Apple Music")),
            lyricCredits(lyrics("Apple Music").copy(provider = "lrc.red")),
        )
        assertEquals(
            LyricCredit("lrc.red", "https://lrc.red/"),
            lyricCredits(lyrics("Apple Music + QQ Music").copy(
                provider = "Blend: QQ Music timing", providerUrl = "https://lrc.red/",
            )).first(),
        )
    }

    @Test fun contributorLinksFitA300PixelPlayer() {
        SwingUtilities.invokeAndWait {
            val credits = LyricCredits { error("Unexpected navigation") }
            val player = JPanel(BorderLayout()).apply {
                add(credits, BorderLayout.SOUTH)
                setSize(300, 220)
            }
            credits.showCreditsFor(lyrics("Spicy Lyrics").copy(
                uploader = LyricsContributor("a-community-uploader", "https://spicylyrics.org/uid/1"),
                maker = LyricsContributor("a-community-sync-maker", "https://spicylyrics.org/uid/2"),
            ))
            player.doLayout()
            credits.doLayout()
            assertEquals(2, credits.components.filterIsInstance<JButton>().size)
            assertTrue(credits.components.all { it.y + it.height <= credits.height })
            assertTrue(credits.components.all { it.x >= 0 && it.x + it.width <= credits.width })
            credits.showCreditsFor(null)
            assertTrue(!credits.isVisible)
        }
    }

    private fun lyrics(source: String) = LyricsState.Ready(
        lines = emptyList(), source = source, provider = "Spicy Lyrics",
        maker = null, uploader = null, songwriters = emptyList(),
    )
}
