package io.nekowarp.blocks

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathEffect
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect

/**
 * Paints laid-out blocks on a Skia canvas. The outline is the SVG path [BlockGeometry] built --
 * the same path scratch-blocks writes into `svgPath_` -- filled with the category's primary colour
 * and stroked with its tertiary one, which is what `updateColour` does to a block.
 */
object BlockPainter {

    /** scratch-gui `themes/blocks/three.js`: `stackGlow` #FFF200, `stackGlowSize` 4. */
    private const val STACK_GLOW = 0xFFFFF200.toInt()
    private const val STACK_GLOW_SOFT = 0x66FFF200
    private const val BADGE_SIZE = 12f
    private const val BADGE_INSET = 3f
    private const val ADDED_BADGE_BLUE = 0xFF2F80ED.toInt()
    private const val EXTENSION_BADGE_GREEN = 0xFF34A853.toInt()

    /** World-pixel bounds of a block's corner badge, or null when it carries none. */
    fun badgeRect(block: LaidBlock, scale: Float): Rect? {
        if (!block.notice && !block.added && block.spec.extensionId == null) return null
        val size = BADGE_SIZE * scale
        val inset = BADGE_INSET * scale
        return Rect.makeXYWH(
            block.origin.x + block.geom.width - size - inset,
            block.origin.y + block.geom.height - size - inset,
            size, size,
        )
    }

    fun paint(canvas: Canvas, laid: List<LaidBlock>, selected: String?, dragging: String?,
              snap: Snap?, font: Font, scale: Float, glowing: Set<String> = emptySet(),
              skip: Set<String> = emptySet(), latinFont: Font = font,
              viewport: Rect? = null) {
        fun visible(block: LaidBlock): Boolean {
            val v = viewport ?: return true
            val r = block.rect
            return r.right >= v.left && r.left <= v.right &&
                r.bottom >= v.top && r.top <= v.bottom
        }
        // Where the block being dragged would land: Blockly draws the block's own outline in
        // black at 20% there, under everything else.
        val moving = dragging?.let { id -> laid.firstOrNull { it.id == id } }
        if (moving != null && snap != null) {
            canvas.save()
            canvas.translate(snap.x, snap.y)
            path(moving.geom.path)?.let { canvas.drawPath(it, Paint().apply { color = Palette.INSERTION_MARKER }) }
            canvas.restore()
        }
        // Running scripts: scratch-blocks' `blocklyStackGlowFilter` is a blur made solid, then
        // flooded yellow and drawn behind the blocks. Two strokes under the whole stack give
        // the same halo around its outside edge; block fills cover the parts inside.
        if (glowing.isNotEmpty()) {
            for (block in laid) {
                if (block.id !in glowing || block.id in skip || !visible(block)) continue
                val body = path(block.geom.path) ?: continue
                canvas.save()
                canvas.translate(block.origin.x, block.origin.y)
                canvas.drawPath(body, stroke(STACK_GLOW_SOFT, 12f * scale))
                canvas.drawPath(body, stroke(STACK_GLOW, 8f * scale))
                canvas.restore()
            }
        }
        for (block in laid) {
            if (block.id !in skip && visible(block)) {
                paintBlock(canvas, block, font, latinFont, scale)
            }
        }
        selected?.let { id ->
            if (id in skip) return@let
            laid.firstOrNull { it.id == id }?.let { block ->
                if (!visible(block)) return@let
                // looks-secondary around the picked block, following its outline.
                canvas.save()
                canvas.translate(block.origin.x, block.origin.y)
                path(block.geom.path)?.let { canvas.drawPath(it, stroke(Palette.secondaryOf("looks"), 2f * scale)) }
                canvas.restore()
            }
        }
    }

    /**
     * Paint the flyout monitor checkboxes. [checked] holds indices into [laid], so two
     * palette entries with the same opcode (two variables) keep independent states.
     */
    fun paintCheckboxes(canvas: Canvas, laid: List<LaidBlock>, checked: Set<Int>, scale: Float) {
        for ((index, block) in laid.withIndex()) {
            val box = block.checkbox ?: continue
            val isChecked = index in checked
            val radius = Blocks.CHECKBOX_CORNER_RADIUS * scale
            val rr = RRect.makeXYWH(box.left, box.top, box.width, box.height, radius)
            canvas.drawRRect(rr, Paint().apply {
                color = if (isChecked) Palette.CHECKBOX_ACTIVE_BACKGROUND
                else Palette.CHECKBOX_INACTIVE_BACKGROUND
            })
            canvas.drawRRect(rr, stroke(
                if (isChecked) Palette.CHECKBOX_ACTIVE_BORDER
                else Palette.CHECKBOX_INACTIVE_BORDER, scale))
            if (isChecked) {
                // CHECKMARK_PATH from core/flyout_vertical.js, in the checkbox's own box.
                val ax = box.left + box.width / 4f
                val ay = box.top + box.height / 2f
                val bx = box.left + 5f * box.width / 12f
                val by = box.top + 2f * box.height / 3f
                val cx = box.left + 3f * box.width / 4f
                val cy = box.top + box.height / 3f
                path("M $ax,$ay L $bx,$by L $cx,$cy")?.let { mark ->
                    canvas.drawPath(mark, Paint().apply {
                        color = Palette.CHECKBOX_CHECK
                        mode = PaintMode.STROKE
                        strokeWidth = 3f * scale
                        strokeCap = PaintStrokeCap.ROUND
                        strokeJoin = PaintStrokeJoin.ROUND
                    })
                }
            }
        }
    }

    private fun paintBlock(canvas: Canvas, block: LaidBlock, font: Font, latinFont: Font,
                           scale: Float) {
        val g = block.geom
        val primary = Palette.primaryOf(block.spec.category)
        val secondary = Palette.secondaryOf(block.spec.category)
        val tertiary = Palette.tertiaryOf(block.spec.category)
        // scratch-blocks' updateColour: a shadow block paints with its secondary colour unless
        // it is one of the special duplicated argument-reporter shadows.
        val shadowed = block.shadow && !Procedures.isArgumentReporterOpcode(block.spec.opcode)
        val dark = Palette.theme.id == "dark"
        val comment = block.comment
        val fill = when {
            comment && !dark -> 0xFFFFFFFF.toInt()
            shadowed -> secondary
            else -> primary
        }
        val strokeColour = if (comment) {
            if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        } else tertiary
        val textColour = if (comment) {
            if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        } else Palette.TEXT
        val pad = Blocks.SEP_SPACE_X * scale
        val arrowSize = Blocks.ARROW_SIZE * scale
        val text = Paint().apply { color = textColour }

        canvas.save()
        canvas.translate(block.origin.x, block.origin.y)

        val body = path(g.path)
        if (body != null) {
            canvas.drawPath(body, Paint().apply { color = fill })
            canvas.drawPath(body, stroke(strokeColour, scale))   // `.blocklyPath { stroke-width: 1px }`
        }

        // A Returner's outlet: a dashed connector to the reporter hanging off the right edge,
        // or a dashed empty shape when the block is only a palette template.
        for (outlet in g.dashedOutlets) {
            val line = dashedStroke(scale)
            if (outlet.filled) {
                canvas.drawLine(g.width, outlet.y, outlet.x, outlet.y, line)
            } else {
                val h = Blocks.INPUT_SHAPE_HEIGHT * scale
                val w = Blocks.INPUT_SHAPE_HEXAGONAL_WIDTH * scale
                val dashed = dashedStroke(scale, dash = 6f * scale, gap = 4f * scale)
                if (outlet.kind == SlotKind.BOOLEAN) {
                    val tip = h / 2f
                    val hex = path("M ${outlet.x + tip},${outlet.y - h / 2f}" +
                        " H ${outlet.x + w - tip}" +
                        " L ${outlet.x + w},${outlet.y}" +
                        " L ${outlet.x + w - tip},${outlet.y + h / 2f}" +
                        " H ${outlet.x + tip}" +
                        " L ${outlet.x},${outlet.y} z")
                    if (hex != null) canvas.drawPath(hex, dashed)
                } else {
                    val rr = RRect.makeXYWH(outlet.x, outlet.y - h / 2f, w, h, h / 2f)
                    canvas.drawRRect(rr, dashed)
                }
            }
        }

        // Inline SVG assets declared by `Part.Icon` (rotate arrows, green flag).
        for (icon in g.icons) {
            BlockIcons.paint(canvas, icon.asset, icon.x, icon.top, icon.width, icon.height)
        }

        // Inline editable text fields (the custom-block declaration preview). Their coloured
        // backing is FieldTextInput's `sourceBlock.getColourTertiary()` box; shadow blocks such
        // as argument editors have no box, only text. The text itself is a Compose overlay.
        for (field in g.fields) {
            if (block.shadow) continue
            canvas.drawRect(Rect.makeXYWH(field.x, field.top, field.width, field.height),
                Paint().apply { color = tertiary })
        }

        // A dropdown that lives in the block: `field_dropdown`'s box, radius 4 in the block's own
        // colour, with the arrow image on the right.
        for (box in g.boxes) {
            if (box.framed) {
                val rr = RRect.makeXYWH(box.x, box.top, box.width, box.height,
                    Blocks.CORNER_RADIUS * scale)
                canvas.drawRRect(rr, Paint().apply { color = primary })
                canvas.drawRRect(rr, stroke(tertiary, scale))
            }
            BlockText.draw(canvas, box.text, box.x + pad, baseline(box.top + box.height / 2, font),
                font, latinFont, text)
            if (box.arrow) {
                arrow(canvas, box.x + box.width - pad - arrowSize, box.top + box.height / 2, arrowSize)
            }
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
                    if (slot.colour != null || slot.stroke != slot.fill) {
                        canvas.drawPath(p, stroke(slot.stroke, scale))
                    }
                    canvas.restore()
                }
            }
            if (slot.text.isNotEmpty() && slot.colour == null) {
                BlockText.draw(canvas, slot.text, slot.textX, baseline(slot.textCentreY, font),
                    font, latinFont, Paint().apply { color = slot.textColor })
            }
            if (slot.arrow) {
                arrow(canvas, slot.x + slot.width - pad - arrowSize, slot.textCentreY, arrowSize)
            }
        }

        for (label in g.labels) {
            BlockText.draw(canvas, label.text, label.x, baseline(label.centreY, font),
                font, latinFont, text)
        }

        for (sw in g.switches) {
            paintSwitch(canvas, sw, primary, dark, scale)
        }

        if (block.spec.extensionId != null) {
            extensionBadge(canvas, g.width, g.height, scale)
        } else if (block.added) {
            addedBadge(canvas, g.width, g.height, scale)
        } else if (block.notice) {
            noticeBadge(canvas, g.width, g.height, scale)
        }

        canvas.restore()
    }

    /** An editor switch button: shape/colours follow the comment style and its on/off state. */
    private fun paintSwitch(canvas: Canvas, sw: EditorSwitchGeom, blockPrimary: Int,
                            dark: Boolean, scale: Float) {
        val radius = when (sw.shape) {
            EditorSwitchShape.ROUND -> sw.height / 2f
            EditorSwitchShape.SQUARE -> Blocks.CORNER_RADIUS * scale
        }
        val bg = when {
            dark -> if (sw.on) 0xFFFFFFFF.toInt() else 0x33FFFFFF
            sw.on -> 0xFF000000.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
        val border = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val icon = when {
            dark -> if (sw.on) blockPrimary else 0xFFFFFFFF.toInt()
            sw.on -> 0xFFFFFFFF.toInt()
            else -> 0xFF000000.toInt()
        }
        val rr = RRect.makeXYWH(sw.x, sw.top, sw.width, sw.height, radius)
        canvas.drawRRect(rr, Paint().apply { color = bg })
        canvas.drawRRect(rr, stroke(border, scale))
        val pad = sw.width * 0.18f
        BlockIcons.paint(canvas, sw.asset, sw.x + pad, sw.top + pad,
            sw.width - 2 * pad, sw.height - 2 * pad, icon)
    }

    /** Small yellow warning badge with an exclamation mark at the block's bottom-right. */
    private fun noticeBadge(canvas: Canvas, width: Float, height: Float, scale: Float) {
        val size = BADGE_SIZE * scale
        val inset = BADGE_INSET * scale
        val left = width - size - inset
        val top = height - size - inset
        canvas.drawRRect(RRect.makeXYWH(left, top, size, size, 2.5f * scale),
            Paint().apply { color = 0xFFFFD400.toInt() })
        val mark = Paint().apply { color = 0xFF3B3600.toInt() }
        val bar = 1.7f * scale
        canvas.drawRect(Rect.makeXYWH(left + (size - bar) / 2f, top + size * 0.20f,
            bar, size * 0.38f), mark)
        canvas.drawCircle(left + size / 2f, top + size * 0.78f, size * 0.10f, mark)
    }

    /** Green square with a white plus at the block's bottom-right: extension-provided block. */
    private fun extensionBadge(canvas: Canvas, width: Float, height: Float, scale: Float) {
        val size = BADGE_SIZE * scale
        val inset = BADGE_INSET * scale
        val left = width - size - inset
        val top = height - size - inset
        canvas.drawRRect(RRect.makeXYWH(left, top, size, size, 2.5f * scale),
            Paint().apply { color = EXTENSION_BADGE_GREEN })
        val plus = stroke(0xFFFFFFFF.toInt(), 1.9f * scale).apply {
            strokeCap = PaintStrokeCap.ROUND
        }
        val cx = left + size / 2f
        val cy = top + size / 2f
        val arm = size * 0.28f
        canvas.drawLine(cx - arm, cy, cx + arm, cy, plus)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, plus)
    }

    /** Small blue info badge with a white "i" at the block's bottom-right. */
    private fun addedBadge(canvas: Canvas, width: Float, height: Float, scale: Float) {
        val size = BADGE_SIZE * scale
        val inset = BADGE_INSET * scale
        val left = width - size - inset
        val top = height - size - inset
        canvas.drawRRect(RRect.makeXYWH(left, top, size, size, 2.5f * scale),
            Paint().apply { color = ADDED_BADGE_BLUE })
        val mark = Paint().apply { color = 0xFFFFFFFF.toInt() }
        val bar = 1.7f * scale
        val cx = left + size / 2f
        canvas.drawCircle(cx, top + size * 0.26f, size * 0.085f, mark)
        canvas.drawRect(Rect.makeXYWH(cx - bar / 2f, top + size * 0.38f,
            bar, size * 0.42f), mark)
    }

    private fun path(svg: String): Path? = Path.makeFromSVGString(svg)

    private fun stroke(colour: Int, width: Float) = Paint().apply {
        color = colour
        mode = PaintMode.STROKE
        strokeWidth = width
    }

    /** `.blocklyDashedOutlet`: #575e75, 2px, 4 4 dash (`css.js`). */
    private fun dashedStroke(scale: Float, dash: Float = 4f * scale,
                             gap: Float = 4f * scale) = stroke(0xFF575E75.toInt(), 2f * scale).apply {
        pathEffect = PathEffect.makeDash(floatArrayOf(dash, gap), 0f)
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
        path(svg)?.let { canvas.drawPath(it, Paint().apply { color = Palette.ARROW }) }
    }
}

