package spicy.desktop

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.max
import okhttp3.Response

class ArtworkCache(
    private val directory: File,
    private val maxBytes: Long = 64L * 1024 * 1024,
    private val maxEntries: Int = 256,
) {
    private val memory = object : LinkedHashMap<String, BufferedImage>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BufferedImage>) = size > 12
    }

    @Synchronized fun get(key: String): BufferedImage? {
        memory[key]?.let { return it }
        val file = file(key)
        if (!file.isFile) return null
        val image = runCatching {
            if (file.length() !in 1..MAX_ARTWORK_BYTES) null else decodeArtwork(file.readBytes())
        }.getOrNull()
        if (image == null) file.delete()
        else {
            memory[key] = image
            file.setLastModified(System.currentTimeMillis())
        }
        return image
    }

    @Synchronized fun put(key: String, image: BufferedImage): BufferedImage {
        val stored = fitArtwork(image)
        memory[key] = stored
        runCatching {
            Files.createDirectories(directory.toPath())
            val target = file(key).toPath()
            val temp = Files.createTempFile(directory.toPath(), "cover-", ".tmp")
            try {
                check(ImageIO.write(stored, "png", temp.toFile()))
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            } finally { Files.deleteIfExists(temp) }
            prune()
        }
        return stored
    }

    @Synchronized fun clear() {
        memory.clear()
        directory.listFiles()?.filter { it.extension == "png" }?.forEach { it.delete() }
    }

    private fun file(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return File(directory, digest.joinToString("") { "%02x".format(it) } + ".png")
    }

    private fun prune() {
        val files = directory.listFiles()?.filter { it.extension == "png" }?.sortedByDescending { it.lastModified() }.orEmpty()
        var bytes = 0L
        files.forEachIndexed { index, file ->
            bytes += file.length()
            if (index >= maxEntries || bytes > maxBytes) file.delete()
        }
    }
}

internal const val MAX_ARTWORK_BYTES = 4L * 1024 * 1024
private const val MAX_ARTWORK_EDGE = 1024

internal fun readArtwork(response: Response): BufferedImage? {
    val body = response.body ?: return null
    if (!response.isSuccessful || body.contentLength() > MAX_ARTWORK_BYTES) return null
    return decodeArtwork(body.byteStream().readNBytes((MAX_ARTWORK_BYTES + 1).toInt()))
}

internal fun artworkKey(track: Track): String {
    val fileKey = track.file?.let {
        val file = File(it)
        "${file.absolutePath}:${file.length()}:${file.lastModified()}"
    }.orEmpty()
    return listOfNotNull(track.key, track.album, fileKey, track.spotifyId).joinToString("\u001f")
}

internal fun decodeArtwork(bytes: ByteArray): BufferedImage? = runCatching {
    if (bytes.size.toLong() !in 1..MAX_ARTWORK_BYTES) return null
    MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
        try {
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width !in 1..8192 || height !in 1..8192) return null
            val step = (max(width, height) / MAX_ARTWORK_EDGE).coerceAtLeast(1)
            fitArtwork(reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }))
        } finally { reader.dispose() }
    }
}.getOrNull()

private fun fitArtwork(image: BufferedImage): BufferedImage {
    val scale = MAX_ARTWORK_EDGE.toDouble() / max(image.width, image.height)
    if (scale >= 1) return image
    return BufferedImage((image.width * scale).toInt().coerceAtLeast(1),
        (image.height * scale).toInt().coerceAtLeast(1), BufferedImage.TYPE_INT_ARGB_PRE).also { output ->
        output.createGraphics().useGraphics {
            it.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            it.drawImage(image, 0, 0, output.width, output.height, null)
        }
    }
}

internal class ArtworkRetry {
    private var key: String? = null
    private var attempts = 0
    private var next = 0L

    fun due(identity: String, now: Long): Boolean {
        if (key != identity) { key = identity; attempts = 0; next = 0 }
        return attempts < 4 && now >= next
    }

    fun completed(success: Boolean, now: Long) {
        attempts = if (success) 4 else attempts + 1
        next = now + 5_000
    }

    fun reset() { key = null }
}
