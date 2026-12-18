package io.nekowarp.blocks

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Typeface
import kotlin.math.abs
import kotlin.math.max

/**
 * One drawn block: its geometry ([geom], in pixels relative to [origin]), where it sits on the
 * canvas, and the connection points the drag code snaps to.
 */
class LaidBlock(
    val id: String,
    val spec: BlockSpec,
    /** Canvas pixels of the block's own (0,0) -- what `x` / `y` in project.json mean. */
    val origin: Offset,
    val geom: Geom,
    /** Canvas pixels of the painted outline, the hat bulge above the origin included. */
    val rect: Rect,
    /** Where a block hung under this one starts, or null when it cannot carry a `next`. */
    val next: Offset?,
    val slots: List<SlotRect>,
    val mouths: List<MouthRect>,
    val color: Int,
)

class SlotRect(val name: String, val kind: SlotKind, val rect: Rect, val filled: Boolean) {
    fun center(): Pair<Float, Float> = (rect.left + rect.right) / 2 to (rect.top + rect.bottom) / 2
}

class MouthRect(val name: String, val rect: Rect)

/** Where a dragged block would land if it were dropped now: the origin it would take. */
class Snap(val anchor: BlockStore.Anchor, val x: Float, val y: Float)

/**
 * Measures and places blocks: one pass over a target's top-level scripts, recursing into the
 * mouths and the value inputs. Every size and every outline comes from [BlockGeometry], the port
 * of scratch-blocks' own renderer, so the shapes here are the shapes the JS draws.
 *
 * Everything it produces is in canvas pixels; [scale] is the display density times
 * [Blocks.DEFAULT_SCALE], so the sizes stay the same number of dp on any screen. The `x` / `y`
 * a block carries in project.json are in Blockly's own units -- [toUnits] converts back.
 */
class BlockLayout(val typeface: Typeface, val font: Font, val scale: Float) {

    private val geometry = BlockGeometry(font, scale)
    private val notchH = Blocks.NOTCH_HEIGHT * scale
    private val reach = SNAP_RADIUS * scale

    val laid = ArrayList<LaidBlock>()
    private val geoms = HashMap<String, Geom>()

    /** Lays out every script of [store]. */
    fun layout(store: BlockStore) {
        laid.clear()
        geoms.clear()
        for (top in store.topLevelIds()) {
            placeChain(store, top, store.x(top).toFloat() * scale, store.y(top).toFloat() * scale)
        }
    }

    /** Canvas pixels -> the units project.json stores `x` / `y` in. */
    fun toUnits(px: Float): Float = px / scale

    fun laidOf(id: String): LaidBlock? = laid.firstOrNull { it.id == id }

    fun textWidth(text: String): Float = geometry.textWidth(text)

    // ------------------------------------------------------------------ measure

    /** The geometry of one block; children are measured through [GeomContent] on the way. */
    private fun geomOf(store: BlockStore, id: String): Geom {
        geoms[id]?.let { return it }
        val spec = specOf(store, id)
        val content = object : GeomContent {
            override fun fieldText(part: Part.Field): String =
                store.field(id, part.name) ?: part.default

            override fun inputText(part: Part.Input): String = inputText(store, id, part)

            override fun inputChild(name: String): Pair<Float, Float>? {
                val child = store.inputBlock(id, name) ?: return null
                // A menu's shadow block is not a block on the canvas: it is the pill its slot draws.
                if (store.isShadow(child)) return null
                val g = geomOf(store, child)
                return g.width to g.height
            }

            override fun mouthChild(name: String): MouthContent? {
                val child = store.inputBlock(id, name) ?: return null
                return chainOf(store, child)
            }
        }
        val g = geometry.compose(spec, content)
        geoms[id] = g
        return g
    }

    /**
     * The text a value input shows: the shadow block's field for a menu, the inline primitive for
     * a literal, and nothing at all when a reporter is plugged in.
     */
    private fun inputText(store: BlockStore, id: String, part: Part.Input): String {
        val child = store.inputBlock(id, part.name)
        if (child != null && store.isShadow(child)) {
            val field = part.menu?.field
            return (field?.let { store.field(child, it) }) ?: part.menu?.default ?: part.default
        }
        if (child != null) return ""
        return when (part.kind) {
            SlotKind.MENU -> part.menu?.default ?: part.default
            SlotKind.TEXT, SlotKind.NUMBER -> store.literal(id, part.name) ?: part.default
            else -> ""
        }
    }

    /** A stack sitting in a mouth: getHeightWidth() over the whole chain, notches deducted. */
    private fun chainOf(store: BlockStore, start: String): MouthContent {
        var total = 0f
        var widest = 0f
        var count = 0
        var last: String? = null
        var cur: String? = start
        while (cur != null) {
            val g = geomOf(store, cur)
            total += g.height
            widest = max(widest, g.width)
            count++
            last = cur
            cur = store.next(cur)
        }
        // Each connected pair shares one notch, and a chain ending in a block with a `next` gets
        // its own notch drawn at the bottom of the mouth.
        val height = total - notchH * (count - 1)
        val openEnd = last != null && specOf(store, last).connectsBelow
        return MouthContent(height, widest, openEnd)
    }

    // ------------------------------------------------------------------ place

    private fun placeChain(store: BlockStore, start: String, x: Float, y: Float) {
        var cur: String? = start
        var cx = x
        var cy = y
        while (cur != null) {
            val g = geomOf(store, cur)
            place(store, cur, cx, cy, g)
            // A block below interlocks: its origin sits one notch above this block's bottom.
            cy = cy + g.height - (if (g.hasNext) notchH else 0f)
            cur = store.next(cur)
        }
    }

    private fun place(store: BlockStore, id: String, x: Float, y: Float, g: Geom) {
        val spec = specOf(store, id)
        val slots = g.slots.map {
            SlotRect(it.name, it.kind,
                Rect(x + it.x, y + it.top, x + it.x + it.width, y + it.top + it.height),
                filled = it.shape == null)
        }
        val mouths = g.mouths.map {
            MouthRect(it.name, Rect(x + it.x, y + it.top, x + g.width, y + it.top + it.height))
        }
        laid.add(LaidBlock(
            id, spec,
            Offset(x, y), g,
            Rect(x, y - g.hatHeight, x + g.width, y + g.height),
            if (g.hasNext) Offset(x, y + g.height - notchH) else null,
            slots, mouths, Palette.primaryOf(spec.category)))

        // Nested reporters: the slot geometry already points at where the child's origin goes.
        for (slot in g.slots) {
            val child = store.inputBlock(id, slot.name) ?: continue
            if (store.isShadow(child)) continue
            placeChain(store, child, x + slot.x, y + slot.top)
        }
        // Mouths: the inner stack hangs from the statement connection.
        for (mouth in g.mouths) {
            val child = store.inputBlock(id, mouth.name) ?: continue
            placeChain(store, child, x + mouth.x, y + mouth.top)
        }
    }

    // ------------------------------------------------------------------ hit / snap

    fun hitTest(x: Float, y: Float): String? {
        for (block in laid.asReversed()) {
            if (block.rect.contains(Offset(x, y))) return block.id
        }
        return null
    }

    /**
     * The nearest connection a block being dragged could make: the bottom of a stack that
     * connects below, the empty mouth of a C block, or an empty input slot of the matching
     * kind. [px]/[py] is the dragged block's origin, [draggedH] its height.
     *
     * Every candidate is stored as the origin the dragged block's head would take, so the
     * caller can both draw the insertion marker there and hand the anchor to `place`.
     */
    fun findSnap(store: BlockStore, draggedId: String, draggedShape: Shape,
                 draggedH: Float, px: Float, py: Float): Snap? {
        val declining = draggedShape == Shape.HAT
        // A hat can neither hang under a block nor go into a mouth; a reporter or boolean
        // only has an output connection, so all it can do is fill a value input.
        val statementDrag = !declining &&
            draggedShape != Shape.REPORTER && draggedShape != Shape.BOOLEAN
        var best: Snap? = null
        var bestDistance = Float.MAX_VALUE

        for (block in laid) {
            if (block.id == draggedId || store.isDescendant(block.id, draggedId)) continue
            val below = block.next
            if (below != null && statementDrag) {
                val distance = abs(px - below.x) + abs(py - below.y)
                if (distance < reach && distance < bestDistance) {
                    bestDistance = distance
                    best = Snap(BlockStore.Anchor.After(block.id), below.x, below.y)
                }
            }
            if (statementDrag) {
                for (mouth in block.mouths) {
                    // An occupied mouth is entered below its stack: that connection is the
                    // inner blocks' own `next`, which the loop above already offers.
                    if (store.inputBlock(block.id, mouth.name) != null) continue
                    val distance = abs(px - mouth.rect.left) + abs(py - mouth.rect.top)
                    if (distance < reach && distance < bestDistance) {
                        bestDistance = distance
                        best = Snap(BlockStore.Anchor.Slot(block.id, mouth.name, SlotKind.SUBSTACK),
                            mouth.rect.left, mouth.rect.top)
                    }
                }
            }
            for (slot in block.slots) {
                if (slot.filled) continue
                val matches = (draggedShape == Shape.REPORTER &&
                    slot.kind in setOf(SlotKind.TEXT, SlotKind.NUMBER, SlotKind.REPORT)) ||
                    (draggedShape == Shape.BOOLEAN && slot.kind == SlotKind.BOOLEAN)
                if (!matches) continue
                // A reporter's output connection is its own left edge, half its height down.
                val (_, cy) = slot.center()
                val tx = slot.rect.left
                val ty = cy - draggedH / 2
                val distance = abs(px - tx) + abs(py - ty)
                if (distance < reach && distance < bestDistance) {
                    bestDistance = distance
                    best = Snap(BlockStore.Anchor.Slot(block.id, slot.name, slot.kind), tx, ty)
                }
            }
        }
        return best
    }

    /**
     * Lays the flyout out: one column of single blocks built straight from their [BlockSpec],
     * carrying default field and literal values -- there is no store behind a palette entry
     * until one is used. VerticalFlyout.layout_ puts the first block one MARGIN down and leaves
     * one MARGIN between entries, plus START_HAT_HEIGHT above a hat.
     */
    fun layoutPalette(specs: List<BlockSpec>): List<LaidBlock> {
        val out = ArrayList<LaidBlock>()
        val margin = Blocks.FLYOUT_MARGIN * scale
        var y = margin
        for (spec in specs) {
            val g = geometry.compose(spec, paletteContent)
            val originY = y + g.hatHeight
            val originX = margin
            val slots = g.slots.map {
                SlotRect(it.name, it.kind,
                    Rect(originX + it.x, originY + it.top,
                        originX + it.x + it.width, originY + it.top + it.height),
                    filled = false)
            }
            out.add(LaidBlock(
                spec.opcode, spec, Offset(originX, originY), g,
                Rect(originX, originY - g.hatHeight, originX + g.width, originY + g.height),
                if (g.hasNext) Offset(originX, originY + g.height - notchH) else null,
                slots, emptyList(), Palette.primaryOf(spec.category)))
            y += g.hatHeight + g.height + margin
        }
        return out
    }

    /** A free spot on the workspace for a block added from the palette. */
    fun freeSpot(store: BlockStore): Pair<Float, Float> {
        val tops = store.topLevelIds()
        if (tops.isEmpty()) return 40f to 40f
        var bottom = 0f
        for (id in tops) {
            val block = laidOf(id) ?: continue
            bottom = max(bottom, block.rect.bottom)
        }
        return 40f to (toUnits(bottom) + 24f)
    }

    private val paletteContent = object : GeomContent {
        override fun fieldText(part: Part.Field): String =
            if (part.default.isEmpty()) part.name else part.default

        override fun inputText(part: Part.Input): String =
            if (part.kind == SlotKind.MENU) part.menu?.default ?: part.default else part.default

        override fun inputChild(name: String): Pair<Float, Float>? = null

        override fun mouthChild(name: String): MouthContent? = null
    }

    companion object {
        /** Blockly.SNAP_RADIUS: how near a connection has to be to grab. */
        private const val SNAP_RADIUS = 48f

        fun typeface(): Typeface {
            val manager = FontMgr.default
            return manager.matchFamilyStyle("Microsoft YaHei", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle("Segoe UI", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle(null, FontStyle.NORMAL)
                ?: manager.legacyMakeTypeface("", FontStyle.NORMAL)!!
        }

        /** Pixels per block unit: the display density times the workspace's default zoom. */
        fun scaleOf(density: Float): Float = density * Blocks.DEFAULT_SCALE

        /** `.blocklyText { font-size: 12pt }`: 16px at zoom 1, scaled by [scaleOf]. */
        fun font(scale: Float): Font = Font(typeface(), Blocks.FONT_SIZE * scale)

        fun specOf(store: BlockStore, id: String): BlockSpec {
            val opcode = store.opcode(id)
            Palette.spec(opcode)?.let { return it }
            // A block the palette does not know (loaded from a file): draw it as a plain stack
            // block carrying its opcode, so it is still visible and deletable.
            return BlockSpec(opcode, "motion", Shape.STACK,
                listOf(Part.Label(opcode), Part.Label(store.field(id, "") ?: "")))
        }
    }
}

