package io.nekowarp.blocks

import org.jetbrains.skia.Font
import java.util.Locale
import kotlin.math.max

/**
 * The block renderer of scratch-blocks, ported from `core/block_render_svg_vertical.js`.
 *
 * The metrics are that file's constants, the rows come from `renderCompute_`, and the outline is
 * assembled by the same steps as `renderDrawTop_` / `renderDrawRight_` / `renderDrawBottom_` /
 * `renderDrawLeft_` -- so a block gets the notches, the hat, the C-shaped mouths and the
 * rounded/hexagonal reporter caps the JS renderer gives it. A block that looks different here is
 * a bug in this port, not a design choice.
 *
 * Everything it returns is in canvas pixels relative to the block's own (0,0), which is the point
 * `x` / `y` in project.json name. [scale] is display density x [Blocks.DEFAULT_SCALE], i.e. the
 * SVG group transform Blockly puts around a block.
 */
object Blocks {
    const val GRID_UNIT = 4f
    const val SEP_SPACE_X = 2 * GRID_UNIT                  // 8
    const val MIN_BLOCK_X = 16 * GRID_UNIT                 // 64
    const val MIN_BLOCK_X_OUTPUT = 12 * GRID_UNIT          // 48
    const val MIN_BLOCK_X_SHADOW_OUTPUT = 10 * GRID_UNIT   // 40
    const val MIN_BLOCK_Y = 12 * GRID_UNIT                 // 48
    const val EXTRA_STATEMENT_ROW_Y = 8 * GRID_UNIT        // 32
    const val MIN_BLOCK_X_WITH_STATEMENT = 40 * GRID_UNIT  // 160
    const val MIN_BLOCK_Y_REPORTER = 10 * GRID_UNIT        // 40
    const val MIN_STATEMENT_INPUT_HEIGHT = 6 * GRID_UNIT   // 24
    const val NOTCH_WIDTH = 8 * GRID_UNIT                  // 32
    const val NOTCH_HEIGHT = 2 * GRID_UNIT                 // 8
    const val CORNER_RADIUS = GRID_UNIT                    // 4
    const val STATEMENT_INPUT_EDGE_WIDTH = 4 * GRID_UNIT   // 16
    const val STATEMENT_INPUT_INNER_SPACE = 2 * GRID_UNIT  // 8
    const val START_HAT_HEIGHT = 16f
    const val NOTCH_START_PADDING = 3 * GRID_UNIT          // 12
    const val INPUT_SHAPE_HEXAGONAL_WIDTH = 12 * GRID_UNIT // 48
    const val INPUT_SHAPE_SQUARE_WIDTH = 10 * GRID_UNIT    // 40
    const val INPUT_SHAPE_HEIGHT = 8 * GRID_UNIT           // 32
    const val BOX_FIELD_PADDING = 2 * GRID_UNIT            // 8
    const val DROPDOWN_ARROW_PADDING = 2 * GRID_UNIT       // 8
    const val ARROW_SIZE = 12f
    const val INPUT_AND_FIELD_MIN_X = 12 * GRID_UNIT       // 48
    const val INLINE_PADDING_Y = GRID_UNIT                 // 4
    const val EDITABLE_FIELD_PADDING = 6f
    const val FLYOUT_MARGIN = 12f                          // Flyout.prototype.MARGIN
    /** `core/constants.js`: a flyout drag starts only after this many pixels of movement. */
    const val FLYOUT_DRAG_RADIUS = 10f
    /** `flyout_base.js`: and only within this many degrees of straight toward the workspace. */
    const val FLYOUT_DRAG_ANGLE_RANGE = 70f
    /** `.blocklyText { font-size: 12pt }` -- 16 CSS pixels. */
    const val FONT_SIZE = 16f
    /**
     * scratch-gui's `BLOCKS_DEFAULT_SCALE` (`layout-constants.js`), handed to Blockly as
     * `zoom.startScale`: the block units above are drawn that much smaller than a CSS pixel.
     */
    const val DEFAULT_SCALE = 0.675f
}

enum class EdgeShape { NONE, ROUND, HEXAGONAL }

/** What [BlockGeometry] reads about a block's contents while it measures. */
interface GeomContent {
    fun fieldText(part: Part.Field): String
    fun inputText(part: Part.Input): String
    /** Size of a reporter plugged into a value input, or null when the slot holds a shadow. */
    fun inputChild(name: String): Pair<Float, Float>?
    /** The stack inside a statement input, or null when the mouth is empty. */
    fun mouthChild(name: String): MouthContent?
}

/** A stack sitting in a mouth: its height, its widest block, and whether it ends in a `next`. */
class MouthContent(val height: Float, val width: Float, val openEnd: Boolean)

class TextRun(val text: String, val x: Float, val centreY: Float, val width: Float, val height: Float)

/** A dropdown field that lives in the block itself: a box in the block's own colour. */
class DropBox(val text: String, val x: Float, val top: Float, val width: Float, val height: Float)

/**
 * A value input: a shadow block (white pill for a literal, category pill for a menu), an empty
 * input shape, or a reporter plugged into the slot ([shape] is null then, and the reporter is
 * drawn by its own [LaidBlock]).
 */
class SlotGeom(
    val name: String,
    val kind: SlotKind,
    val x: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val shape: String?,
    val fill: Int,
    val stroke: Int,
    val text: String,
    val textX: Float,
    val textCentreY: Float,
    val textColor: Int,
    val arrow: Boolean,
)

class MouthGeom(
    val name: String,
    val x: Float,
    val top: Float,
    val height: Float,
    val notchAtBottom: Boolean,
)

/** A block's outline and contents, in pixels relative to its own (0,0). */
class Geom(
    val width: Float,
    val height: Float,
    val hatHeight: Float,
    val edgeShape: EdgeShape,
    val edgeWidth: Float,
    val path: String,
    val labels: List<TextRun>,
    val boxes: List<DropBox>,
    val slots: List<SlotGeom>,
    val mouths: List<MouthGeom>,
    val hasNext: Boolean,
)

private enum class RowType { INLINE, STATEMENT }
private enum class ItemKind { LABEL, DROP, SLOT }

private class Item(
    val kind: ItemKind,
    val text: String,
    val width: Float,
    val height: Float,
    val input: Part.Input? = null,
    /** True when a reporter fills the slot, so nothing of the slot itself is drawn. */
    val filled: Boolean = false,
) {
    var x = 0f
}

private class Row(val type: RowType) {
    val items = ArrayList<Item>()
    var height = 0f
    var width = 0f
    var mouthName: String? = null
    var mouthWidth = 0f
    var notchAtBottom = true
}

class BlockGeometry(val font: Font, val scale: Float) {

    private val u = scale

    /** The text line box, the way a field's `getSize().height` would report it. */
    private val textH: Float = font.metrics.descent - font.metrics.ascent

    fun textWidth(text: String): Float = if (text.isEmpty()) 0f else font.measureTextWidth(text)

    fun compose(spec: BlockSpec, content: GeomContent): Geom {
        val shape = spec.shape
        val hasOutput = shape == Shape.REPORTER || shape == Shape.BOOLEAN
        val hasPrev = shape == Shape.STACK || shape == Shape.CAP || shape == Shape.C
        val hasNext = spec.connectsBelow
        val startHat = !hasOutput && !hasPrev
        val outputShape = when (shape) {
            Shape.REPORTER -> EdgeShape.ROUND
            Shape.BOOLEAN -> EdgeShape.HEXAGONAL
            else -> EdgeShape.NONE
        }

        val sepX = Blocks.SEP_SPACE_X * u
        val corner = Blocks.CORNER_RADIUS * u
        val notchW = Blocks.NOTCH_WIDTH * u
        val notchH = Blocks.NOTCH_HEIGHT * u
        val arrowW = (Blocks.ARROW_SIZE + Blocks.DROPDOWN_ARROW_PADDING) * u
        val boxPad = Blocks.BOX_FIELD_PADDING * u

        // ---------------------------------------------------------------- rows
        val rows = ArrayList<Row>()
        val inline = Row(RowType.INLINE)
        rows.add(inline)

        for (part in spec.parts) {
            when (part) {
                is Part.Label -> inline.items.add(
                    Item(ItemKind.LABEL, part.text, textWidth(part.text), textH))
                is Part.Field -> {
                    val text = content.fieldText(part)
                    inline.items.add(Item(ItemKind.DROP, text, textWidth(text) + arrowW + 2 * boxPad, textH))
                }
                is Part.Input -> if (part.kind != SlotKind.SUBSTACK) {
                    inline.items.add(slotItem(part, content, arrowW))
                }
            }
        }
        if (inline.items.isEmpty()) rows.remove(inline)
        // Every statement input is one row of its own; `substackLabels` is the extra message
        // line scratch-blocks puts in front of one (if / else).
        spec.substacks.forEachIndexed { i, name ->
            val label = spec.substackLabels.getOrNull(i).orEmpty()
            if (label.isNotEmpty()) {
                val row = Row(RowType.INLINE)
                row.items.add(Item(ItemKind.LABEL, label, textWidth(label), textH))
                rows.add(row)
            }
            val row = Row(RowType.STATEMENT)
            row.mouthName = name
            rows.add(row)
        }

        // ---- heights: computeInputHeight_ and the row rules of renderCompute_
        val inlinePadY = Blocks.INLINE_PADDING_Y * u
        val minBlockY = Blocks.MIN_BLOCK_Y * u
        val extraRowY = Blocks.EXTRA_STATEMENT_ROW_Y * u
        val minStatementInput = Blocks.MIN_STATEMENT_INPUT_HEIGHT * u
        val minReporter = Blocks.MIN_BLOCK_Y_REPORTER * u

        var prevType: RowType? = null
        var bottomEdge = 0f
        var hasStatement = false
        for (row in rows) {
            var h = when {
                hasOutput -> minReporter
                row.type == RowType.STATEMENT -> {
                    hasStatement = true
                    minStatementInput
                }
                prevType == RowType.STATEMENT -> extraRowY
                else -> minBlockY
            }
            if (row.type == RowType.STATEMENT) {
                val mouth = content.mouthChild(row.mouthName!!)
                // The inner notch is drawn unless the stack ends in a block without a `next`.
                row.notchAtBottom = mouth == null || mouth.openEnd
                if (mouth != null) {
                    h = max(h, mouth.height - if (row.notchAtBottom) notchH else 0f)
                    row.mouthWidth = mouth.width
                }
            } else {
                for (item in row.items) {
                    // A value input's row is padded above and below by INLINE_PADDING_Y.
                    val itemH = if (item.kind == ItemKind.SLOT && !item.filled) item.height + 2 * inlinePadY
                    else item.height
                    h = max(h, itemH)
                }
            }
            row.height = h
            bottomEdge += h
            prevType = row.type
        }

        // ---- widths: renderDrawRight_'s cursor walk, done before drawing so every row
        //      stretches to the same right edge
        val statementEdge = Blocks.STATEMENT_INPUT_EDGE_WIDTH * u
        var rightEdge = 0f
        var statementWidth = 0f
        for (row in rows) {
            if (row.type == RowType.INLINE) {
                var x = Blocks.SEP_SPACE_X * u
                for (item in row.items) {
                    // renderFields_: fields that are not labels are pushed clear of the top notch
                    if (hasPrev && item.kind != ItemKind.LABEL) x = max(x, Blocks.INPUT_AND_FIELD_MIN_X * u)
                    item.x = x
                    x += item.width + sepX
                }
                // "Remove final separator and replace it with right-padding."
                x -= sepX
                x += Blocks.SEP_SPACE_X * u
                row.width = x
            } else {
                // A statement input does not stretch the outline: renderDrawRight_ leaves
                // `rightEdge` to the inline rows and only widens `this.width` (the bounding
                // box) to statementEdge + the inner stack's width.
                row.width = 0f
                statementWidth = max(statementWidth, statementEdge + row.mouthWidth)
            }
            rightEdge = max(rightEdge, row.width)
        }

        // ---- computeRightEdge_
        rightEdge = when {
            hasPrev || hasNext -> max(rightEdge, Blocks.MIN_BLOCK_X * u)
            hasOutput -> max(rightEdge, Blocks.MIN_BLOCK_X_OUTPUT * u)
            else -> rightEdge
        }
        if (hasStatement) rightEdge = max(rightEdge, Blocks.MIN_BLOCK_X_WITH_STATEMENT * u)
        if (startHat) rightEdge = max(rightEdge, 100f * u)
        val width = max(rightEdge, statementWidth)

        // ---------------------------------------------------------------- draw
        val edgeWidth = if (outputShape != EdgeShape.NONE) bottomEdge / 2 else 0f
        val squareTopLeft = startHat || edgeWidth > 0f

        val path = StringBuilder()
        fun step(s: String) {
            if (path.isNotEmpty()) path.append(' ')
            path.append(s)
        }
        fun num(v: Float): String = String.format(Locale.ROOT, "%.2f", v)

        val notchLeft = "c ${num(2 * u)},0 ${num(3 * u)},${num(u)} ${num(4 * u)},${num(2 * u)}" +
            " l ${num(4 * u)},${num(4 * u)}" +
            " c ${num(u)},${num(u)} ${num(2 * u)},${num(2 * u)} ${num(4 * u)},${num(2 * u)}" +
            " h ${num(12 * u)}" +
            " c ${num(2 * u)},0 ${num(3 * u)},${num(-u)} ${num(4 * u)},${num(-2 * u)}" +
            " l ${num(4 * u)},${num(-4 * u)}" +
            " c ${num(u)},${num(-u)} ${num(2 * u)},${num(-2 * u)} ${num(4 * u)},${num(-2 * u)}"
        val notchRight = "c ${num(-2 * u)},0 ${num(-3 * u)},${num(u)} ${num(-4 * u)},${num(2 * u)}" +
            " l ${num(-4 * u)},${num(4 * u)}" +
            " c ${num(-u)},${num(u)} ${num(-2 * u)},${num(2 * u)} ${num(-4 * u)},${num(2 * u)}" +
            " h ${num(-12 * u)}" +
            " c ${num(-2 * u)},0 ${num(-3 * u)},${num(-u)} ${num(-4 * u)},${num(-2 * u)}" +
            " l ${num(-4 * u)},${num(-4 * u)}" +
            " c ${num(-u)},${num(-u)} ${num(-2 * u)},${num(-2 * u)} ${num(-4 * u)},${num(-2 * u)}"

        // ---- renderDrawTop_
        if (squareTopLeft) {
            step("m 0,0")
            if (startHat) step("c ${num(25 * u)},${num(-22 * u)} ${num(71 * u)},${num(-22 * u)} ${num(96 * u)},0")
            if (edgeWidth > 0f) step("m ${num(edgeWidth)},0")
        } else {
            step("m 0,${num(corner)}")
            step("A ${num(corner)},${num(corner)} 0 0,1 ${num(corner)},0")
        }
        if (hasPrev) {
            step("H ${num(Blocks.NOTCH_START_PADDING * u)}")
            step(notchLeft)
        }

        val labels = ArrayList<TextRun>()
        val boxes = ArrayList<DropBox>()
        val slots = ArrayList<SlotGeom>()
        val mouths = ArrayList<MouthGeom>()

        var cursorY = 0f
        for ((i, row) in rows.withIndex()) {
            if (row.type == RowType.INLINE) {
                val midY = cursorY + row.height / 2
                for (item in row.items) {
                    when (item.kind) {
                        ItemKind.LABEL -> labels.add(
                            TextRun(item.text, item.x, midY, item.width, item.height))
                        ItemKind.DROP -> boxes.add(
                            DropBox(item.text, item.x, midY - item.height / 2, item.width, item.height))
                        ItemKind.SLOT -> slots.add(slotGeom(item, midY, spec))
                    }
                }
                val rowRight = max(row.width, rightEdge)
                if (edgeWidth <= 0f) {
                    step("H ${num(rowRight - corner)}")
                    step("a ${num(corner)},${num(corner)} 0 0,1 ${num(corner)},${num(corner)}")
                    step("v ${num(row.height - 2 * corner)}")
                } else {
                    step("H ${num(rowRight - edgeWidth)}")
                }
            } else {
                val name = row.mouthName!!
                val cx = statementEdge + notchW
                // The statement connection sits at (statementEdge + NOTCH_WIDTH, cursorY) and
                // a block's own previous connection is NOTCH_WIDTH in from its left, so the
                // stack inside the mouth starts at statementEdge -- `tighten_` lines the two
                // connection points up, not the block edges.
                mouths.add(MouthGeom(name, statementEdge, cursorY, row.height, row.notchAtBottom))
                // drawStatementInputTop_
                step("a ${num(corner)},${num(corner)} 0 0,1 ${num(-corner)},${num(corner)}")
                step("H ${num(cx + Blocks.STATEMENT_INPUT_INNER_SPACE * u + 2 * corner)}")
                step(notchRight)
                step("h ${num(-Blocks.STATEMENT_INPUT_INNER_SPACE * u)}")
                step("a ${num(corner)},${num(corner)} 0 0,0 ${num(-corner)},${num(corner)}")
                step("v ${num(row.height - 2 * corner)}")
                // drawStatementInputBottom_
                step("a ${num(corner)},${num(corner)} 0 0,0 ${num(corner)},${num(corner)}")
                if (row.notchAtBottom) {
                    step("h ${num(Blocks.STATEMENT_INPUT_INNER_SPACE * u)}")
                    step(notchLeft)
                }
                step("H ${num(rightEdge - corner)}")
                // "If the final input is a statement stack, add a small row underneath."
                if (i == rows.lastIndex || rows[i + 1].type == RowType.STATEMENT) {
                    step("a ${num(corner)},${num(corner)} 0 0,1 ${num(corner)},${num(corner)}")
                    step("v ${num(extraRowY - 2 * corner)}")
                    cursorY += extraRowY
                }
            }
            cursorY += row.height
        }

        // ---- drawEdgeShapeRight_, renderDrawBottom_, renderDrawLeft_
        if (edgeWidth > 0f) {
            if (outputShape == EdgeShape.ROUND) {
                step("a ${num(edgeWidth)},${num(edgeWidth)} 0 0,1 0 ${num(edgeWidth * 2)}")
            } else {
                step("l ${num(edgeWidth)},${num(edgeWidth)}")
                step("l ${num(-edgeWidth)},${num(edgeWidth)}")
            }
        }
        if (edgeWidth <= 0f) {
            step("a ${num(corner)},${num(corner)} 0 0,1 ${num(-corner)},${num(corner)}")
        }
        var height = cursorY
        if (hasNext) {
            step("H ${num(notchW + Blocks.NOTCH_START_PADDING * u + corner)}")
            step(notchRight)
            height += notchH
        }
        if (edgeWidth <= 0f) {
            step("H ${num(corner)}")
            step("a ${num(corner)},${num(corner)} 0 0,1 ${num(-corner)},${num(-corner)}")
        } else {
            step("H ${num(edgeWidth)}")
        }
        if (edgeWidth > 0f) {
            if (outputShape == EdgeShape.ROUND) {
                step("a ${num(edgeWidth)},${num(edgeWidth)} 0 0,1 0 ${num(-edgeWidth * 2)}")
            } else {
                step("l ${num(-edgeWidth)},${num(-edgeWidth)}")
                step("l ${num(edgeWidth)},${num(-edgeWidth)}")
            }
        }
        step("z")

        return Geom(
            width = width,
            height = height,
            hatHeight = if (startHat) Blocks.START_HAT_HEIGHT * u else 0f,
            edgeShape = outputShape,
            edgeWidth = edgeWidth,
            path = path.toString(),
            labels = labels,
            boxes = boxes,
            slots = slots,
            mouths = mouths,
            hasNext = hasNext,
        )
    }

    // ------------------------------------------------------------------ items

    private fun slotItem(part: Part.Input, content: GeomContent, arrowW: Float): Item {
        val text = content.inputText(part)
        val child = content.inputChild(part.name)
        val shapeH = Blocks.INPUT_SHAPE_HEIGHT * u
        if (child != null) {
            return Item(ItemKind.SLOT, text, child.first, child.second, part, filled = true)
        }
        val w = when (part.kind) {
            // Shadow blocks: a lone field reporter, MIN_BLOCK_X_SHADOW_OUTPUT wide at least.
            SlotKind.MENU -> max(Blocks.MIN_BLOCK_X_SHADOW_OUTPUT * u,
                textWidth(text) + arrowW + 2 * Blocks.SEP_SPACE_X * u)
            SlotKind.TEXT, SlotKind.NUMBER -> max(Blocks.MIN_BLOCK_X_SHADOW_OUTPUT * u,
                textWidth(text) + Blocks.EDITABLE_FIELD_PADDING * u + 2 * Blocks.SEP_SPACE_X * u)
            SlotKind.BOOLEAN -> Blocks.INPUT_SHAPE_HEXAGONAL_WIDTH * u
            else -> Blocks.INPUT_SHAPE_SQUARE_WIDTH * u
        }
        return Item(ItemKind.SLOT, text, w, shapeH, part)
    }

    private fun slotGeom(item: Item, midY: Float, spec: BlockSpec): SlotGeom {
        val part = item.input!!
        val top = midY - item.height / 2
        val textX = item.x + Blocks.SEP_SPACE_X * u
        if (item.filled) {
            // A reporter is plugged in: the slot only reports where that block's origin goes.
            return SlotGeom(part.name, part.kind, item.x, top, item.width, item.height,
                null, 0, 0, "", textX, midY, 0, false)
        }
        val secondary = Palette.secondaryOf(spec.category)
        val tertiary = Palette.tertiaryOf(spec.category)
        return when (part.kind) {
            SlotKind.MENU -> SlotGeom(part.name, part.kind, item.x, top, item.width, item.height,
                pill(item.width, item.height), secondary, tertiary,
                item.text, textX, midY, 0xFFFFFFFF.toInt(), arrow = true)
            SlotKind.TEXT, SlotKind.NUMBER -> SlotGeom(part.name, part.kind, item.x, top,
                item.width, item.height, pill(item.width, item.height),
                Palette.TEXT_FIELD, Palette.TEXT_FIELD, item.text, textX, midY,
                Palette.TEXT_FIELD_TEXT, arrow = false)
            SlotKind.BOOLEAN -> SlotGeom(part.name, part.kind, item.x, top, item.width, item.height,
                hexagon(), tertiary, tertiary, "", textX, midY, 0, false)
            else -> SlotGeom(part.name, part.kind, item.x, top, item.width, item.height,
                squareShape(), tertiary, tertiary, "", textX, midY, 0, false)
        }
    }

    // ------------------------------------------------------------------ shape paths

    private fun num(v: Float): String = String.format(Locale.ROOT, "%.2f", v)

    /** A lone-field shadow reporter: a pill, i.e. a block with the ROUND output shape. */
    private fun pill(w: Float, h: Float): String {
        val r = h / 2
        return "M ${num(r)},0 H ${num(w - r)}" +
            " A ${num(r)},${num(r)} 0 0,1 ${num(w - r)},${num(h)}" +
            " H ${num(r)} A ${num(r)},${num(r)} 0 0,1 ${num(r)},0 z"
    }

    /** BlockSvg.INPUT_SHAPE_HEXAGONAL. */
    private fun hexagon(): String {
        val g = Blocks.GRID_UNIT * u
        return "M ${num(4 * g)},0 h ${num(4 * g)} l ${num(4 * g)},${num(4 * g)}" +
            " l ${num(-4 * g)},${num(4 * g)} h ${num(-4 * g)} l ${num(-4 * g)},${num(-4 * g)}" +
            " l ${num(4 * g)},${num(-4 * g)} z"
    }

    /** BlockSvg.INPUT_SHAPE_SQUARE. */
    private fun squareShape(): String {
        val g = Blocks.GRID_UNIT * u
        val r = Blocks.CORNER_RADIUS * u
        return "m 0,${num(r)} A ${num(r)},${num(r)} 0 0,1 ${num(r)},0" +
            " h ${num(12 * g - 2 * r)} a ${num(r)},${num(r)} 0 0,1 ${num(r)},${num(r)}" +
            " v ${num(8 * g - 2 * r)} a ${num(r)},${num(r)} 0 0,1 ${num(-r)},${num(r)}" +
            " h ${num(-12 * g + 2 * r)} a ${num(r)},${num(r)} 0 0,1 ${num(-r)},${num(-r)} z"
    }
}
