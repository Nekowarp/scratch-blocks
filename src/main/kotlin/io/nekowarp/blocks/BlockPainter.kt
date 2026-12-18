package io.nekowarp.blocks

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Path
import org.jetbrains.skia.RRect

/**
 * Paints laid-out blocks on a Skia canvas. The outline is the SVG path [BlockGeometry] built --
 * the same path scratch-blocks writes into `svgPath_` -- filled with the category's primary colour
 * and stroked with its tertiary one, which is what `updateColour` does to a block.
 */
object BlockPainter {

    /** `Colours.insertionMarker` at `insertionMarkerOpacity`. */
    private const val INSERTION_MARKER = 0x33000000

    fun paint(canvas: Canvas, laid: List<LaidBlock>, selected: String?, dragging: String?,
              snap: Snap?, font: Font, scale: Float) {
        // Where the block being dragged would land: Blockly draws the block's own outline in
        // black at 20% there, under everything else.
        val moving = dragging?.let { id -> laid.firstOrNull { it.id == id } }
        if (moving != null && snap != null) {
            canvas.save()
            canvas.translate(snap.x, snap.y)
            path(moving.geom.path)?.let { canvas.drawPath(it, Paint().apply { color = INSERTION_MARKER }) }
            canvas.restore()
        }
        for (block in laid) paintBlock(canvas, block, font, scale)
        selected?.let { id ->
            laid.firstOrNull { it.id == id }?.let { block ->
                // looks-secondary around the picked block, following its outline.
                canvas.save()
                canvas.translate(block.origin.x, block.origin.y)
                path(block.geom.path)?.let { canvas.drawPath(it, stroke(Palette.secondaryOf("looks"), 2f * scale)) }
                canvas.restore()
            }
        }
    }

    private fun paintBlock(canvas: Canvas, block: LaidBlock, font: Font, scale: Float) {
        val g = block.geom
        val primary = Palette.primaryOf(block.spec.category)
        val tertiary = Palette.tertiaryOf(block.spec.category)
        val pad = Blocks.SEP_SPACE_X * scale
        val arrowSize = Blocks.ARROW_SIZE * scale
        val white = Paint().apply { color = 0xFFFFFFFF.toInt() }

        canvas.save()
        canvas.translate(block.origin.x, block.origin.y)

        val body = path(g.path)
        if (body != null) {
            canvas.drawPath(body, Paint().apply { color = primary })
            canvas.drawPath(body, stroke(tertiary, scale))   // `.blocklyPath { stroke-width: 1px }`
        }

        // A dropdown that lives in the block: `field_dropdown`'s box, radius 4 in the block's own
        // colour, with the arrow image on the right.
        for (box in g.boxes) {
            val rr = RRect.makeXYWH(box.x, box.top, box.width, box.height, Blocks.CORNER_RADIUS * scale)
            canvas.drawRRect(rr, Paint().apply { color = primary })
            canvas.drawRRect(rr, stroke(tertiary, scale))
            canvas.drawString(box.text, box.x + pad, baseline(box.top + box.height / 2, font), font, white)
            arrow(canvas, box.x + box.width - pad - arrowSize, box.top + box.height / 2, arrowSize)
        }

        // Value inputs: shadow pills, empty input shapes, or a reporter plugged in (which has its
        // own LaidBlock and is painted there).
        for (slot in g.slots) {
            slot.shape?.let { shape ->
                val p = path(shape)
                if (p != null) {
                    canvas.save()
                    canvas.translate(slot.x, slot.top)
                    canvas.drawPath(p, Paint().apply { color = slot.fill })
                    if (slot.stroke != slot.fill) canvas.drawPath(p, stroke(slot.stroke, scale))
                    canvas.restore()
                }
            }
            if (slot.text.isNotEmpty()) {
                canvas.drawString(slot.text, slot.textX, baseline(slot.textCentreY, font), font,
                    Paint().apply { color = slot.textColor })
            }
            if (slot.arrow) {
                arrow(canvas, slot.x + slot.width - pad - arrowSize, slot.textCentreY, arrowSize)
            }
        }

        for (label in g.labels) {
            canvas.drawString(label.text, label.x, baseline(label.centreY, font), font, white)
        }

        canvas.restore()
    }

    private fun path(svg: String): Path? = Path.makeFromSVGString(svg)

    private fun stroke(colour: Int, width: Float) = Paint().apply {
        color = colour
        mode = PaintMode.STROKE
        strokeWidth = width
    }

    /** The vertical centre of a text line box to the baseline, from the font's own metrics. */
    private fun baseline(centreY: Float, font: Font): Float {
        val m = font.metrics
        return centreY - (m.ascent + m.descent) / 2
    }

    /** `dropdown-arrow.svg`: a small downward triangle. */
    private fun arrow(canvas: Canvas, x: Float, centreY: Float, size: Float) {
        val top = centreY - size * 0.28f
        val svg = "M $x,$top H ${x + size} L ${x + size / 2},${top + size * 0.64f} z"
        path(svg)?.let { canvas.drawPath(it, Paint().apply { color = 0xFFFFFFFF.toInt() }) }
    }
}

