package spicy.desktop

import java.awt.Color
import java.awt.Rectangle
import java.awt.image.BufferedImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PerformanceTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `legacy settings and performance choices survive a restart`() {
        val file = temporary.newFile("settings.json")
        file.writeText("""{"textScale":110,"background":"Cover blur"}""")
        val store = SettingsStore(file)
        assertTrue(store.value.showCoverArt)
        assertEquals(60, store.value.frameRateLimit)
        store.update { PerformancePreset.LowPower.applyTo(it).copy(showCoverArt = false) }
        val restored = SettingsStore(file).value
        assertEquals(store.value, restored)
        assertEquals(110, restored.textScale)
        assertEquals(42, restored.frameInterval)
        assertFalse(restored.showCoverArt)
    }

    @Test fun `invalid frame rates stay bounded`() {
        assertEquals(67, Settings(frameRateLimit = 0).frameInterval)
        assertEquals(360, Settings(frameRateLimit = Int.MAX_VALUE).animationFps)
        assertEquals(3, Settings(frameRateLimit = Int.MAX_VALUE).frameInterval)
    }

    @Test fun `software backdrop scaling interpolates colors and keeps the edge pixels`() {
        val source = BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB)
        source.setRGB(0, 0, Color.RED.rgb)
        source.setRGB(1, 0, Color.GREEN.rgb)
        source.setRGB(0, 1, Color.BLUE.rgb)
        source.setRGB(1, 1, Color.WHITE.rgb)
        val scaler = BackdropScaler()
        val scaled = scaler.scale(source, 3, 3)
        assertEquals(Color.RED.rgb, scaled.getRGB(0, 0))
        assertEquals(Color.WHITE.rgb, scaled.getRGB(2, 2))
        assertEquals(Color(128, 128, 128).rgb, scaled.getRGB(1, 1))
        assertSame(scaled, scaler.scale(source, 3, 3))
    }

    @Test fun `resize reuses text and buffers then reflows at the final width`() {
        val surface = LyricSurface {}
        val settings = Settings(lyricGlow = false, distanceBlur = false)
        surface.update(demoLyrics(), settings)
        val image = BufferedImage(800, 500, BufferedImage.TYPE_INT_ARGB_PRE)
        image.createGraphics().useGraphics { graphics ->
            graphics.quality()
            surface.paint(graphics, Rectangle(0, 0, 600, 480), 20_250, 1000, false)
            val layout = field(surface, "layout") as LyricLayout
            val buffer = field(surface, "viewport")
            for (step in 1..20) {
                surface.paint(graphics, Rectangle(0, 0, 600 + step, 480), 20_250, 1000L + step * 10, false)
                assertSame(layout, field(surface, "layout"))
                assertSame(buffer, field(surface, "viewport"))
            }
            surface.paint(graphics, Rectangle(0, 0, 620, 480), 20_250, 1400, false)
            assertEquals(620, (field(surface, "layout") as LyricLayout).width)
            assertNotSame(layout, field(surface, "layout"))
            surface.update(demoLyrics(true), settings)
            surface.paint(graphics, Rectangle(0, 0, 621, 480), 20_250, 1410, false)
            assertEquals(621, (field(surface, "layout") as LyricLayout).width)
        }
    }

    @Test fun `resolution scales from the display pixel density`() {
        fun area(scale: Int): Int {
            val surface = LyricSurface {}
            surface.update(demoLyrics(), Settings(renderScale = scale, lyricGlow = false, distanceBlur = false))
            BufferedImage(1200, 800, BufferedImage.TYPE_INT_ARGB_PRE).createGraphics().useGraphics {
                it.scale(1.5, 1.5)
                surface.paint(it, Rectangle(0, 0, 1200, 800), 20_250, 1000, false)
            }
            val buffer = field(surface, "viewport") as BufferedImage
            assertTrue(buffer.width in (18 * scale)..(18 * scale + 63))
            assertTrue(buffer.height in (12 * scale)..(12 * scale + 63))
            return buffer.width * buffer.height
        }
        assertTrue(area(50) < area(100) / 3)
        assertTrue(area(150) > area(100) * 2)
    }
}

internal fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).apply {
    isAccessible = true
}.get(owner)
