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
    const val INPUT_SHAPE_ROUND_WIDTH = 12 * GRID_UNIT     // 48
    const val INPUT_SHAPE_SQUARE_WIDTH = 10 * GRID_UNIT    // 40
    const val INPUT_SHAPE_HEIGHT = 8 * GRID_UNIT           // 32
    /** A colour-picker input is a swatch, not a text field: same pill height, fixed width. */
    const val COLOUR_PICKER_WIDTH = 14 * GRID_UNIT         // 56
    const val BOX_FIELD_PADDING = 2 * GRID_UNIT            // 8
    const val DROPDOWN_ARROW_PADDING = 2 * GRID_UNIT       // 8
    const val ARROW_SIZE = 12f
    const val INPUT_AND_FIELD_MIN_X = 12 * GRID_UNIT       // 48
    const val INLINE_PADDING_Y = GRID_UNIT                 // 4
    const val EDITABLE_FIELD_PADDING = 6f
    const val FLYOUT_MARGIN = 12f                          // Flyout.prototype.MARGIN
    // VerticalFlyout checkbox metrics (`core/flyout_vertical.js`), in Blockly units.
    const val CHECKBOX_SIZE = 25f
    const val CHECKBOX_TOUCH_PADDING = 12f
    const val CHECKBOX_CORNER_RADIUS = 5f
    /** How far the block shifts right to make room for its checkbox (SIZE + MARGIN). */
    const val CHECKBOX_SPACE_X = CHECKBOX_SIZE + FLYOUT_MARGIN
    /** How far to the right of a block its dashed outlet sits (`block_render_svg_vertical.js`). */
    const val DASHED_OUTLET_GAP = 8 * GRID_UNIT
    /** Dropdown boxes fill at least this much of the block's visible row height. */
    const val DROPDOWN_HEIGHT_RATIO = 0.70f
    /** `core/constants.js`: a press must move this far before it becomes a block drag. */
    const val DRAG_RADIUS = 3f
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

/** A variable/list primitive carried inline in an input instead of as a shadow block. */
class InlineSlot(val text: String, val category: String, val arrow: Boolean = false)

/** What [BlockGeometry] reads about a block's contents while it measures. */
interface GeomContent {
    fun fieldText(part: Part.Field): String
    fun inputText(part: Part.Input): String
    /** An inline variable/list primitive filling the slot, if any. */
    fun inputInline(part: Part.Input): InlineSlot? = null
    fun textFieldText(part: Part.TextField): String = part.text
    /** Size of a reporter plugged into a value input, or null when the slot holds a shadow. */
    fun inputChild(name: String): Pair<Float, Float>?
    /** The stack inside a statement input, or null when the mouth is empty. */
    fun mouthChild(name: String): MouthContent?
    /** Whether an editor switch part is currently on. */
    fun editorSwitchOn(part: Part.EditorSwitch): Boolean = false
}

/** An inline editable text field box: where its coloured backing and text sit. */
class TextFieldGeom(
    val name: String,
    val text: String,
    val x: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val textX: Float,
    val centreY: Float,
)

/** An inline SVG asset sitting inside a block: its name and its box. */
class IconGeom(
    val asset: String,
    val x: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

/** An editor switch button embedded in a block. */
class EditorSwitchGeom(
    val name: String,
    val x: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val shape: EditorSwitchShape,
    val on: Boolean,
    val asset: String,
)

/** A stack sitting in a mouth: its height, its widest block, and whether it ends in a `next`. */
class MouthContent(val height: Float, val width: Float, val openEnd: Boolean)

class TextRun(val text: String, val x: Float, val centreY: Float, val width: Float, val height: Float)

/** A field box living in the block itself: the block's own colour, optionally with an arrow. */
class DropBox(
    val text: String,
    val x: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val field: Part.Field? = null,
    val arrow: Boolean = true,
    /** False for plain-character reporters: text only, no field backing or outline. */
    val framed: Boolean = true,
)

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
    val reporter: Boolean = false,
    /** Non-null for a colour-picker slot: the swatch fill; [text] still carries the hex value. */
    val colour: Int? = null,
)

class MouthGeom(
    val name: String,
    val x: Float,
    val top: Float,
    val height: Float,
    val notchAtBottom: Boolean,
)

/** A Returner outlet hanging off the block's right edge: connection point and fill state. */
class DashedOutletGeom(
    val name: String,
    val x: Float,
    val y: Float,
    val filled: Boolean,
    val kind: SlotKind = SlotKind.REPORT,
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
    val fields: List<TextFieldGeom> = emptyList(),
    val dashedOutlets: List<DashedOutletGeom> = emptyList(),
    val icons: List<IconGeom> = emptyList(),
    val switches: List<EditorSwitchGeom> = emptyList(),
)

private enum class RowType { INLINE, STATEMENT }
private enum class ItemKind { LABEL, DROP, SLOT, TEXT_FIELD, ICON, SWITCH }

private class Item(
    val kind: ItemKind,
    val text: String,
    val width: Float,
    val height: Float,
    val input: Part.Input? = null,
    /** True when a reporter fills the slot, so nothing of the slot itself is drawn. */
    val filled: Boolean = false,
    val textField: Part.TextField? = null,
    val field: Part.Field? = null,
    val icon: Part.Icon? = null,
    val inline: InlineSlot? = null,
    val switch: Part.EditorSwitch? = null,
    val colour: Boolean = false,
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

class BlockGeometry(val font: Font, val scale: Float, val latinFont: Font = font) {

    private val u = scale

    /** The text line box, tall enough for both faces, the way a field's `getSize().height` reports it. */
    private val textH: Float = maxOf(
        font.metrics.descent - font.metrics.ascent,
        latinFont.metrics.descent - latinFont.metrics.ascent,
    )

    fun textWidth(text: String): Float = BlockText.width(text, font, latinFont)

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
                    val arrow = if (part.dropdown) arrowW else 0f
                    inline.items.add(Item(ItemKind.DROP, text,
                        textWidth(text) + arrow + 2 * boxPad, textH, field = part))
                }
                is Part.TextField -> {
                    val text = content.textFieldText(part)
                    val w = textWidth(text) + 2 * Blocks.EDITABLE_FIELD_PADDING * u
                    val h = textH + 2 * Blocks.INLINE_PADDING_Y * u
                    inline.items.add(Item(ItemKind.TEXT_FIELD, text, w, h, textField = part))
                }
                is Part.Icon -> {
                    val size = part.size * u
                    inline.items.add(Item(ItemKind.ICON, "", size, size, icon = part))
                }
                is Part.EditorSwitch -> {
                    val size = part.size * u
                    inline.items.add(Item(ItemKind.SWITCH, "", size, size, switch = part))
                }
                is Part.Input -> if (part.kind != SlotKind.SUBSTACK && !part.dashed) {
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
                    // A value input's row is padded above and below by INLINE_PADDING_Y; an
                    // inline embedded block (a procedure prototype in its definition hat) gets
                    // the same inset so the hat's colour frames it like scratch-blocks does.
                    val itemH = if (item.kind == ItemKind.SLOT &&
                        (!item.filled || item.input?.kind == SlotKind.BLOCK)) item.height + 2 * inlinePadY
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
        val edgeWidth = if (outputShape != EdgeShape.NONE) bottomEdge / 2 else 0f
        // A hexagonal output's two tips are attached outside the parallel body: the body
        // starts one tip-width in, and content is laid out relative to the body, not the
        // outer outline. Round reporters keep the scratch-blocks layout.
        val edgeInset = if (outputShape == EdgeShape.HEXAGONAL) edgeWidth else 0f
        val statementEdge = Blocks.STATEMENT_INPUT_EDGE_WIDTH * u
        var rightEdge = 0f
        var statementWidth = 0f
        for (row in rows) {
            if (row.type == RowType.INLINE) {
                // The hexagonal body starts at its parallel edge (edgeInset); bool content
                // sits flush against both body edges, while other shapes keep SEP_SPACE_X.
                val edgePad = if (outputShape == EdgeShape.HEXAGONAL) 0f else Blocks.SEP_SPACE_X * u
                var x = edgeInset + edgePad
                for (item in row.items) {
                    // renderFields_: fields that are not labels are pushed clear of the top notch
                    if (hasPrev && item.kind != ItemKind.LABEL) x = max(x, Blocks.INPUT_AND_FIELD_MIN_X * u)
                    item.x = x
                    x += item.width + sepX
                }
                // "Remove final separator and replace it with right-padding."
                x -= sepX
                x += edgePad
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
            hasOutput && outputShape == EdgeShape.HEXAGONAL -> {
                // The tips sit outside the body: subtract the leading inset to measure the
                // parallel part, apply the minimum to the body only, then add both tips back.
                val bodyWidth = max(rightEdge - edgeInset, Blocks.MIN_BLOCK_X_OUTPUT * u)
                bodyWidth + 2 * edgeWidth
            }
            hasOutput -> max(rightEdge, Blocks.MIN_BLOCK_X_OUTPUT * u)
            else -> rightEdge
        }
        if (hasStatement) rightEdge = max(rightEdge, Blocks.MIN_BLOCK_X_WITH_STATEMENT * u)
        if (startHat) rightEdge = max(rightEdge, 100f * u)
        val width = max(rightEdge, statementWidth)

        // ---------------------------------------------------------------- draw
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
        val fields = ArrayList<TextFieldGeom>()
        val icons = ArrayList<IconGeom>()
        val switches = ArrayList<EditorSwitchGeom>()

        var cursorY = 0f
        for ((i, row) in rows.withIndex()) {
            if (row.type == RowType.INLINE) {
                val midY = cursorY + row.height / 2
                val rowVisualH = row.height + if (hasNext) notchH else 0f
                val minControlH = rowVisualH * Blocks.DROPDOWN_HEIGHT_RATIO
                for (item in row.items) {
                    when (item.kind) {
                        ItemKind.LABEL -> labels.add(
                            TextRun(item.text, item.x, midY, item.width, item.height))
                        ItemKind.DROP -> {
                            val framed = item.field?.dropdown != false
                            val boxH = if (framed) max(item.height, minControlH) else item.height
                            boxes.add(DropBox(item.text, item.x, midY - boxH / 2f,
                                item.width, boxH, field = item.field,
                                arrow = item.field?.dropdown ?: true, framed = framed))
                        }
                        ItemKind.SLOT -> slots.add(slotGeom(item, midY, spec, minControlH))
                        ItemKind.TEXT_FIELD -> fields.add(TextFieldGeom(
                            item.textField?.name ?: "", item.text,
                            item.x, midY - item.height / 2, item.width, item.height,
                            item.x + Blocks.EDITABLE_FIELD_PADDING * u, midY,
                        ))
                        ItemKind.ICON -> icons.add(IconGeom(
                            item.icon?.asset ?: "", item.x, midY - item.height / 2,
                            item.width, item.height,
                        ))
                        ItemKind.SWITCH -> {
                            val part = item.switch!!
                            switches.add(EditorSwitchGeom(
                                part.name, item.x, midY - item.height / 2,
                                item.width, item.height, part.shape,
                                content.editorSwitchOn(part), part.asset,
                            ))
                        }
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

        val dashedOutlets = spec.parts.filterIsInstance<Part.Input>()
            .filter { it.dashed }
            .map { part ->
                DashedOutletGeom(
                    name = part.name,
                    x = width + Blocks.DASHED_OUTLET_GAP * u,
                    y = height / 2f,
                    filled = content.inputChild(part.name) != null,
                    kind = part.kind,
                )
            }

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
            fields = fields,
            dashedOutlets = dashedOutlets,
            icons = icons,
            switches = switches,
        )
    }

    // ------------------------------------------------------------------ items

    private fun slotItem(part: Part.Input, content: GeomContent, arrowW: Float): Item {
        val inline = content.inputInline(part)
        val text = inline?.text ?: content.inputText(part)
        val child = content.inputChild(part.name)
        val shapeH = Blocks.INPUT_SHAPE_HEIGHT * u
        if (child != null) {
            return Item(ItemKind.SLOT, text, child.first, child.second, part, filled = true)
        }
        if (inline != null) {
            val arrow = if (inline.arrow) arrowW else 0f
            val w = max(Blocks.MIN_BLOCK_X_SHADOW_OUTPUT * u,
                textWidth(inline.text) + arrow + 2 * Blocks.SEP_SPACE_X * u)
            return Item(ItemKind.SLOT, inline.text, w, shapeH, part, inline = inline)
        }
        val colour = part.menu?.shadowOpcode == "colour_picker"
        val w = if (colour) {
            Blocks.COLOUR_PICKER_WIDTH * u
        } else when (part.kind) {
            // Shadow blocks: a lone field reporter, MIN_BLOCK_X_SHADOW_OUTPUT wide at least.
            SlotKind.MENU -> max(Blocks.MIN_BLOCK_X_SHADOW_OUTPUT * u,
                textWidth(text) + arrowW + 2 * Blocks.SEP_SPACE_X * u)
            SlotKind.TEXT, SlotKind.NUMBER -> max(Blocks.MIN_BLOCK_X_SHADOW_OUTPUT * u,
                textWidth(text) + Blocks.EDITABLE_FIELD_PADDING * u + 2 * Blocks.SEP_SPACE_X * u)
            SlotKind.BOOLEAN -> Blocks.INPUT_SHAPE_HEXAGONAL_WIDTH * u
            else -> Blocks.INPUT_SHAPE_SQUARE_WIDTH * u
        }
        return Item(ItemKind.SLOT, text, w, shapeH, part, colour = colour)
    }

    private fun slotGeom(item: Item, midY: Float, spec: BlockSpec,
                         minControlHeight: Float): SlotGeom {
        val part = item.input!!
        val textX = item.x + Blocks.SEP_SPACE_X * u
        if (item.filled) {
            // A reporter is plugged in: the slot only reports where that block's origin goes.
            val top = midY - item.height / 2
            return SlotGeom(part.name, part.kind, item.x, top, item.width, item.height,
                null, 0, 0, "", textX, midY, 0, false)
        }
        val boxH = if (part.kind == SlotKind.MENU || item.inline != null) {
            max(item.height, minControlHeight)
        } else item.height
        val top = midY - boxH / 2
        item.inline?.let { inline ->
            return SlotGeom(part.name, part.kind, item.x, top, item.width, boxH,
                pill(item.width, boxH), Palette.primaryOf(inline.category),
                Palette.tertiaryOf(inline.category), item.text, textX, midY,
                Palette.TEXT, arrow = inline.arrow, reporter = true)
        }
        val secondary = Palette.secondaryOf(spec.category)
        val tertiary = Palette.tertiaryOf(spec.category)
        if (item.colour) {
            val fill = ColourMath.parse(item.text) ?: 0xFFFF0000.toInt()
            // scratch-blocks' colourPickerStroke: a white frame around the swatch.
            return SlotGeom(part.name, part.kind, item.x, top, item.width, boxH,
                pill(item.width, boxH), fill, 0xFFFFFFFF.toInt(),
                item.text, textX, midY, Palette.TEXT, arrow = false, colour = fill)
        }
        return when (part.kind) {
            SlotKind.MENU -> SlotGeom(part.name, part.kind, item.x, top, item.width, boxH,
                pill(item.width, boxH), secondary, tertiary,
                item.text, textX, midY, Palette.TEXT, arrow = true)
            SlotKind.TEXT, SlotKind.NUMBER -> SlotGeom(part.name, part.kind, item.x, top,
                item.width, boxH, pill(item.width, boxH),
                Palette.TEXT_FIELD, Palette.TEXT_FIELD, item.text,
                item.x + (item.width - textWidth(item.text)) / 2f, midY,
                Palette.TEXT_FIELD_TEXT, arrow = false)
            SlotKind.BOOLEAN -> SlotGeom(part.name, part.kind, item.x, top, item.width, boxH,
                hexagon(), tertiary, tertiary, "", textX, midY, 0, false)
            else -> SlotGeom(part.name, part.kind, item.x, top, item.width, boxH,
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
