package spicy.desktop

import com.google.gson.Gson
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import java.io.File

internal data class WindowPlacement(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val maximized: Boolean,
) {
    constructor(bounds: Rectangle, maximized: Boolean) :
        this(bounds.x, bounds.y, bounds.width, bounds.height, maximized)

    val bounds get() = Rectangle(x, y, width, height)

    fun save(file: File) = atomicText(file, Gson().toJson(this))

    companion object {
        fun load(file: File): WindowPlacement? = runCatching {
            Gson().fromJson(file.readText(), WindowPlacement::class.java)
                ?.takeIf { it.width > 0 && it.height > 0 }
        }.getOrNull()
    }
}

internal fun workArea(config: GraphicsConfiguration): Rectangle {
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
    return Rectangle(config.bounds).apply {
        x += insets.left
        y += insets.top
        width -= insets.left + insets.right
        height -= insets.top + insets.bottom
    }
}

internal fun fitToWorkArea(bounds: Rectangle, area: Rectangle): Rectangle {
    val width = bounds.width.coerceIn(1, area.width.coerceAtLeast(1))
    val height = bounds.height.coerceIn(1, area.height.coerceAtLeast(1))
    return Rectangle(
        bounds.x.coerceIn(area.x, area.x + (area.width - width).coerceAtLeast(0)),
        bounds.y.coerceIn(area.y, area.y + (area.height - height).coerceAtLeast(0)),
        width, height,
    )
}

internal fun restoreWindowBounds(saved: Rectangle?, defaultArea: Rectangle): Rectangle {
    if (saved != null) {
        val displays = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        val area = displays.map { workArea(it.defaultConfiguration) }
            .maxByOrNull { candidate ->
                val overlap = candidate.intersection(saved)
                if (overlap.isEmpty) 0L else overlap.width.toLong() * overlap.height
            }
        if (area != null && area.intersects(saved)) return fitToWorkArea(saved, area)
    }
    val width = saved?.width ?: 1180
    val height = saved?.height ?: 790
    return fitToWorkArea(Rectangle(
        defaultArea.x + (defaultArea.width - width) / 2,
        defaultArea.y + (defaultArea.height - height) / 2,
        width, height,
    ), defaultArea)
}
