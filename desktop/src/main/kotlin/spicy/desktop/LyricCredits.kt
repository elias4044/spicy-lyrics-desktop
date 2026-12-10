package spicy.desktop

import com.tx24.spicyplayer.lyrics.LyricsState
import java.awt.Color
import java.awt.Cursor
import java.awt.Desktop
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.font.TextAttribute
import java.net.URI
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.border.EmptyBorder

internal data class LyricCredit(val name: String, val url: String? = null)

internal fun lyricCredits(lyrics: LyricsState.Ready): List<LyricCredit> = buildList {
    val source = lyrics.source ?: lyrics.provider
    val providerUrl = lyrics.providerUrl
    val lrcRed = providerUrl?.let { httpsUri(it)?.host == "lrc.red" } == true ||
        lyrics.provider == "lrc.red" || source.contains("lrc.red", ignoreCase = true)
    if (lrcRed) {
        add(LyricCredit("lrc.red", providerUrl?.takeIf { httpsUri(it)?.host == "lrc.red" } ?: "https://lrc.red/"))
    }
    val community = lyrics.maker != null || lyrics.uploader != null
    if (lyrics.provider == "Spicy Lyrics" || lrcRed || community || providerUrl != null) {
        if (source != "lrc.red") add(LyricCredit(source, providerUrl.takeUnless { lrcRed }))
    }
    lyrics.uploader?.let { add(LyricCredit("Uploaded by ${it.username}", it.profileUrl)) }
    lyrics.maker?.let { add(LyricCredit("Made by ${it.username}", it.profileUrl)) }
}

private fun httpsUri(url: String): URI? = runCatching { URI(url) }.getOrNull()
    ?.takeIf { it.scheme.equals("https", ignoreCase = true) && it.host != null }

internal class LyricCredits(private val onOpenFailed: () -> Unit) : JPanel(FlowLayout(FlowLayout.CENTER, 10, 3)) {
    private var displayed = emptyList<LyricCredit>()

    init {
        isOpaque = false
        isVisible = false
        border = EmptyBorder(0, 10, 0, 10)
    }

    fun showCreditsFor(lyrics: LyricsState.Ready?) {
        val credits = lyrics?.let(::lyricCredits).orEmpty()
        if (credits == displayed) return
        displayed = credits
        removeAll()
        for (credit in credits) {
            val uri = credit.url?.let(::httpsUri)
            add(if (uri == null) JLabel().apply {
                putClientProperty("html.disable", true)
                text = credit.name
                font = font(12)
                foreground = MUTED
            } else JButton().apply {
                putClientProperty("html.disable", true)
                text = credit.name
                font = font(12).deriveFont(mapOf(TextAttribute.UNDERLINE to TextAttribute.UNDERLINE_ON))
                foreground = Color.WHITE
                isContentAreaFilled = false
                border = EmptyBorder(0, 2, 0, 2)
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                addActionListener {
                    if (runCatching { Desktop.getDesktop().browse(uri) }.isFailure) onOpenFailed()
                }
            })
        }
        isVisible = credits.isNotEmpty()
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val preferred = super.getPreferredSize()
        val available = (parent?.width ?: 0) - insets.left - insets.right - 20
        if (available <= 0) return preferred
        var rowWidth = 0
        var rowHeight = 0
        var height = 6
        for (component in components) {
            val size = component.preferredSize
            if (rowWidth > 0 && rowWidth + 10 + size.width > available) {
                height += rowHeight + 3
                rowWidth = 0
                rowHeight = 0
            }
            rowWidth += size.width + if (rowWidth == 0) 0 else 10
            rowHeight = maxOf(rowHeight, size.height)
        }
        return Dimension(preferred.width, height + rowHeight)
    }
}
