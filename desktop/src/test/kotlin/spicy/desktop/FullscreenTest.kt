package spicy.desktop

import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JWindow
import javax.swing.SwingUtilities
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FullscreenTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var app: DesktopApp

    @Test fun `fullscreen repeatedly restores controls and supports hidden artwork`() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> failures += error }
        try {
            SwingUtilities.invokeAndWait {
                val data = temporary.newFolder()
                app = DesktopApp(data, File(data, "no-bridge.exe"), emptyList())
                app.settings.update { it.copy(welcomeSeen = true, reduceMotion = true) }
                app.show()
                val nativeTitleBar = field(app, "nativeTitleBar") as? NativeTitleBar
                assertEquals(nativeTitleBar == null, app.frame.isUndecorated)
                call(app, "startManual", arrayOf(Track::class.java, Boolean::class.javaPrimitiveType!!), demoTrack, true)
                val chrome = field(app, "chrome") as WindowChrome
                assertEquals(3, chrome.buttons.componentCount)
                assertEquals(nativeTitleBar == null, chrome.buttons.isVisible)
                capture(app.frame.contentPane as JComponent, "restored-topbar")
            }
            repeat(6) { iteration ->
                SwingUtilities.invokeAndWait {
                    call(app, "fullscreen")
                    val window = field(app, "fullscreenWindow") as JWindow
                    assertTrue(window.isShowing)
                    assertEquals(window.graphicsConfiguration.bounds, window.bounds)
                    assertNotSame(window, window.graphicsConfiguration.device.fullScreenWindow)
                    val stage = field(app, "stage") as Stage
                    assertTrue(stage.presentation)
                    val root = field(app, "root") as JComponent
                    assertSame(root, window.contentPane)
                    assertEquals("leave-fullscreen", root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                        .get(javax.swing.KeyStroke.getKeyStroke("ESCAPE")))
                    if (iteration == 0) capture(root, "fullscreen")
                    app.change { it.copy(showCoverArt = false) }
                    assertFalse(stage.presentation)
                    assertFalse((field(app, "focusPanel") as JComponent).isVisible)
                    if (iteration == 0) capture(root, "hidden-cover")
                    app.change { it.copy(showCoverArt = true) }
                    assertTrue(stage.presentation)
                }
                SwingUtilities.invokeAndWait {}
                SwingUtilities.invokeAndWait {
                    call(app, "fullscreen")
                    val stage = field(app, "stage") as Stage
                    assertFalse(stage.presentation)
                    assertSame(field(app, "root"), app.frame.contentPane)
                    assertSame(field(app, "footerDock"), (field(app, "progressRow") as Component).parent)
                    assertNull(field(app, "fullscreenWindow"))
                    assertTrue(app.frame.isDisplayable)
                }
                SwingUtilities.invokeAndWait {}
            }
            SwingUtilities.invokeAndWait {
                call(app, "toggleMini")
                call(app, "fullscreen")
                call(app, "toggleMini")
                assertNull(field(app, "fullscreenWindow"))
                assertFalse((field(app, "stage") as Stage).mini)
                call(app, "openSettings")
                val settings = field(app, "settingsWindow") as SettingsDialog
                val dialog = field(settings, "dialog") as JDialog
                descendants(dialog).filterIsInstance<PlayerButton>().first { it.text == "Performance" }.doClick()
                UiMotion.reduced = true
                capture(dialog.contentPane as JComponent, "performance-settings")
                settings.dispose()
            }
            SwingUtilities.invokeAndWait {}
            assertTrue(failures.joinToString { it.stackTraceToString() }, failures.isEmpty())
        } finally {
            SwingUtilities.invokeAndWait {
                if (::app.isInitialized) {
                    app.frame.dispose()
                    call(app, "close")
                }
            }
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    private fun capture(component: JComponent, name: String) {
        fun layout(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layout)
        }
        layout(component)
        val image = BufferedImage(component.width, component.height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().useGraphics { component.paint(it) }
        val directory = File("build/checks").apply { mkdirs() }
        ImageIO.write(image, "png", File(directory, "$name.png"))
    }

    private fun descendants(container: Container): List<Component> = container.components.flatMap {
        listOf(it) + if (it is Container) descendants(it) else emptyList()
    }
}

internal fun call(owner: Any, name: String, types: Array<Class<*>> = emptyArray(), vararg args: Any?) =
    owner.javaClass.getDeclaredMethod(name, *types).apply { isAccessible = true }.invoke(owner, *args)
