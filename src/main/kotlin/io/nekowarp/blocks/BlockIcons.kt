package io.nekowarp.blocks

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Data
import org.jetbrains.skia.svg.SVGDOM

/**
 * Inline block icons: the SVG bytes come from the workspace `assets` folder, which the GUI
 * packages as classpath resources. A missing resource simply draws nothing.
 */
object BlockIcons {

    private val doms = HashMap<String, SVGDOM?>()

    @Synchronized
    private fun dom(asset: String): SVGDOM? = dom(asset, tint = null)

    @Synchronized
    private fun dom(asset: String, tint: Int?): SVGDOM? {
        val key = if (tint == null) asset else "$asset@${tint.toUInt().toString(16)}"
        if (doms.containsKey(key)) return doms[key]
        var bytes = load(asset)
        if (bytes != null && tint != null) {
            val colour = "#%06X".format(tint and 0xFFFFFF)
            val text = String(bytes, Charsets.UTF_8).replace("currentColor", colour)
            bytes = text.toByteArray(Charsets.UTF_8)
        }
        val created = if (bytes == null) null else runCatching {
            SVGDOM(Data.makeFromBytes(bytes))
        }.getOrNull()
        doms[key] = created
        return created
    }

    private fun load(asset: String): ByteArray? {
        val loader = Thread.currentThread().contextClassLoader ?: BlockIcons::class.java.classLoader
        val stream = loader.getResourceAsStream(asset) ?: loader.getResourceAsStream("/$asset")
            ?: return null
        return stream.use { it.readBytes() }
    }

    fun paint(canvas: Canvas, asset: String, x: Float, y: Float, width: Float, height: Float) {
        paint(canvas, asset, x, y, width, height, tint = null)
    }

    /** Paints an SVG whose `currentColor` placeholders are replaced by [tint]. */
    fun paint(canvas: Canvas, asset: String, x: Float, y: Float, width: Float, height: Float,
              tint: Int?) {
        val dom = dom(asset, tint) ?: return
        if (width <= 0f || height <= 0f) return
        canvas.save()
        canvas.translate(x, y)
        dom.setContainerSize(width, height)
        dom.render(canvas)
        canvas.restore()
    }
}
