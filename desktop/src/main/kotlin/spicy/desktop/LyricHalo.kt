package spicy.desktop

import java.awt.AlphaComposite
import java.awt.Graphics2D
import java.awt.Paint
import java.awt.Rectangle
import java.awt.Shape
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.awt.image.ConvolveOp
import java.awt.image.Kernel
import kotlin.math.ceil
import kotlin.math.floor

internal class HaloLight(private val canvas: Graphics2D, private val projection: AffineTransform) {
    var ink: Rectangle? = null
        private set

    fun paint(text: Graphics2D, shape: Shape, paint: Paint) {
        val transform = AffineTransform(projection).apply { concatenate(text.transform) }
        canvas.transform = transform
        canvas.paint = paint
        canvas.fill(shape)
        val bounds = shape.bounds2D
        val x = floor(bounds.minX * transform.scaleX + transform.translateX).toInt()
        val y = floor(bounds.minY * transform.scaleY + transform.translateY).toInt()
        val right = ceil(bounds.maxX * transform.scaleX + transform.translateX).toInt()
        val bottom = ceil(bounds.maxY * transform.scaleY + transform.translateY).toInt()
        ink?.add(x, y)
        ink?.add(right, bottom)
        if (ink == null) ink = Rectangle(x, y, right - x, bottom - y)
    }
}

internal class LyricHalo {
    private var buffers: List<BufferedImage> = emptyList()
    private val weights = floatArrayOf(.05f, .105f, .21f, .27f, .21f, .105f, .05f)
    private val across = ConvolveOp(Kernel(weights.size, 1, weights))
    private val down = ConvolveOp(Kernel(1, weights.size, weights))

    fun begin(width: Int, height: Int): Graphics2D {
        val w = ceil(width * .32).toInt()
        val h = ceil(height * .32).toInt()
        if (buffers.firstOrNull()?.let { it.width == w && it.height == h } != true) {
            buffers = List(3) { BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE) }
        }
        return buffers[0].createGraphics().apply {
            composite = AlphaComposite.Clear
            fillRect(0, 0, w, h)
            composite = AlphaComposite.SrcOver
            quality()
            scale(w / width.toDouble(), h / height.toDouble())
        }
    }

    fun composite(canvas: Graphics2D, width: Int, height: Int, ink: Rectangle) {
        val image = buffers[2]
        ink.grow(5, 5) // Three convolution taps on each side, plus antialiasing and interpolation.
        val region = ink.intersection(Rectangle(0, 0, image.width, image.height))
        if (region.width < weights.size || region.height < weights.size) return
        val source = buffers[0].getSubimage(region.x, region.y, region.width, region.height)
        val horizontal = buffers[1].getSubimage(region.x, region.y, region.width, region.height)
        val blurred = image.getSubimage(region.x, region.y, region.width, region.height)
        across.filter(source, horizontal)
        down.filter(horizontal, blurred)
        (canvas.create() as Graphics2D).useGraphics { glow ->
            val sx = width.toDouble() / image.width
            val sy = height.toDouble() / image.height
            glow.scale(sx, sy)
            glow.clip(region)
            glow.composite = AlphaComposite.DstOver
            glow.drawImage(blurred, region.x, region.y, null)
        }
    }
}
