package io.nekowarp.blocks

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWeight
import org.jetbrains.skia.Path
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
    /** Flyout monitor checkbox beside this palette entry, or null when it has none. */
    val checkbox: Rect? = null,
    /** A project.json shadow block; its rendering follows scratch-blocks' shadow colours. */
    val shadow: Boolean = false,
    /** Editor-only comment-class block (synthetic fold controls; never in project.json). */
    val comment: Boolean = false,
    /** Non-standard / legacy block or an unknown loaded opcode; paints the corner badge. */
    val notice: Boolean = false,
    /** A block invented by this project beyond original Scratch; paints the blue info badge. */
    val added: Boolean = false,
)

class SlotRect(
    val name: String,
    val kind: SlotKind,
    val rect: Rect,
    val filled: Boolean,
    /** True for a colour-picker shadow slot: click opens the colour picker, not a menu. */
    val colour: Boolean = false,
) {
    fun center(): Pair<Float, Float> = (rect.left + rect.right) / 2 to (rect.top + rect.bottom) / 2
}

class MouthRect(val name: String, val rect: Rect)

/** Where a dragged block would land if it were dropped now: the origin it would take. */
class Snap(val anchor: BlockStore.Anchor, val x: Float, val y: Float)

/** View-only folding state of one top-level script (never written to project.json). */
sealed interface ScriptFold {
    /** Hidden behind a `collapsed_block`; [hidden] is the direct stack-block count. */
    data class Collapsed(val hidden: Int) : ScriptFold

    /** Expanded with an `editor_pin_switch`; [pinned] scripts stay expanded. */
    data class Expanded(val pinned: Boolean = false) : ScriptFold
}

/** An editable inline literal under the pointer: the owning block and its slot. */
class SlotHit(val blockId: String, val slot: SlotRect)

/** A colour-picker swatch under the pointer: the owning block, its input, and its current hex. */
class ColourHit(
    val blockId: String,
    val spec: BlockSpec,
    val input: Part.Input,
    val rect: Rect,
    val value: String,
)

/** A clickable dropdown under the pointer: a field box or a menu input slot. */
sealed interface DropdownHit {
    val blockId: String
    val spec: BlockSpec
    val rect: Rect

    data class Field(
        override val blockId: String,
        override val spec: BlockSpec,
        val field: Part.Field,
        override val rect: Rect,
    ) : DropdownHit

    data class Menu(
        override val blockId: String,
        override val spec: BlockSpec,
        val input: Part.Input,
        override val rect: Rect,
    ) : DropdownHit
}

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

    val latinFont: Font = Font(latinTypeface(), font.size + 1f * scale)
    private val geometry = BlockGeometry(font, scale, latinFont)
    private val notchH = Blocks.NOTCH_HEIGHT * scale
    private val reach = SNAP_RADIUS * scale

    val laid = ArrayList<LaidBlock>()
    private val geoms = HashMap<String, Geom>()
    private val specs = HashMap<String, BlockSpec>()
    private var procedureIndex: Procedures.Index? = null
    private var geometryEpoch: Long = Long.MIN_VALUE
    private val bypass = HashSet<String>()

    /** The literal being typed, measured live without writing it to project.json. */
    private var liveEditBlock: String? = null
    private var liveEditInput: String? = null
    private var liveEditText: String? = null

    /** A dragged block and snap anchor rendered as a preview (not written to the tree). */
    private var previewDragged: String? = null
    private var previewAnchor: BlockStore.Anchor? = null

    /** Lays out every script of [store]; [folds] supplies view-only synthetic fold blocks. */
    fun layout(store: BlockStore, editBlock: String? = null, editInput: String? = null,
               editText: String? = null, previewBlock: String? = null,
               previewSnap: BlockStore.Anchor? = null,
               folds: Map<String, ScriptFold> = emptyMap(),
               geometryRevision: Long = Long.MIN_VALUE) {
        liveEditBlock = editBlock
        liveEditInput = editInput
        liveEditText = editText
        previewDragged = previewBlock
        previewAnchor = previewSnap
        if (geometryEpoch != geometryRevision) {
            geometryEpoch = geometryRevision
            geoms.clear()
            specs.clear()
            procedureIndex = Procedures.index(store)
        }
        bypass.clear()
        previewDragged?.let { dragged ->
            when (val anchor = previewAnchor) {
                is BlockStore.Anchor.Slot -> markGeometryAffected(store, anchor.ownerId)
                is BlockStore.Anchor.After ->
                    if (anchor.blockId != dragged) markGeometryAffected(store, anchor.blockId)
                else -> Unit
            }
        }
        editBlock?.let { markGeometryAffected(store, it) }
        laid.clear()
        for (top in store.topLevelIds()) {
            val x = store.x(top).toFloat() * scale
            val y = store.y(top).toFloat() * scale
            val fold = folds[top]
            if (fold == null) placeChain(store, top, x, y)
            else placeFolded(store, top, fold, x, y)
        }
    }

    /**
     * Blocks whose measured size changes with the live edit or snap preview, plus the owners
     * whose slots/mouths contain them. Everything else reuses the cached base geometry across
     * drag frames; only these few are recomposed.
     */
    private fun markGeometryAffected(store: BlockStore, id: String) {
        var cur: String? = id
        val guard = HashSet<String>()
        while (true) {
            val here = cur ?: break
            if (!guard.add(here)) break
            bypass.add(here)
            var walk = here
            val seen = HashSet<String>()
            var owner: String? = null
            while (seen.add(walk)) {
                val parent = store.parent(walk) ?: break
                if (store.next(parent) == walk) {
                    walk = parent
                    continue
                }
                owner = parent
                break
            }
            cur = owner
        }
    }

    /** Canvas pixels -> the units project.json stores `x` / `y` in. */
    fun toUnits(px: Float): Float = px / scale

    fun laidOf(id: String): LaidBlock? = laid.firstOrNull { it.id == id }

    fun textWidth(text: String): Float = geometry.textWidth(text)

    /** Resolves a block's spec once per layout: calls/outlets share one procedure index. */
    private fun specFor(store: BlockStore, id: String): BlockSpec {
        specs[id]?.let { return it }
        val spec = BlockLayout.specOf(store, id, procedureIndex)
        specs[id] = spec
        return spec
    }

    // ------------------------------------------------------------------ measure

    /** The geometry of one block; children are measured through [GeomContent] on the way. */
    private fun geomOf(store: BlockStore, id: String): Geom {
        val live = id in bypass
        if (!live) geoms[id]?.let { return it }
        val spec = specFor(store, id)
        val content = object : GeomContent {
            override fun fieldText(part: Part.Field): String =
                store.field(id, part.name) ?: part.default

            override fun inputText(part: Part.Input): String = inputText(store, id, part)

            override fun inputInline(part: Part.Input): InlineSlot? {
                val primitive = store.inlinePrimitive(id, part.name) ?: return null
                return when (primitive.code) {
                    12 -> InlineSlot(primitive.value, "variables")
                    13 -> InlineSlot(primitive.value, "lists")
                    else -> null
                }
            }

            override fun inputChild(name: String): Pair<Float, Float>? {
                if (previewSlot(id, name, substack = false)) {
                    val dragged = previewDragged ?: return null
                    val g = geomOf(store, dragged)
                    return g.width to g.height
                }
                val child = store.inputBlock(id, name) ?: return null
                // A menu's shadow block is not a block on the canvas: it is the pill its slot draws.
                // Procedure prototypes and argument reporters are real laid-out blocks though,
                // exactly as scratch-blocks renders those shadows.
                if (store.isShadow(child) && !isLaidShadow(store, child)) return null
                val g = geomOf(store, child)
                return g.width to g.height
            }

            override fun mouthChild(name: String): MouthContent? {
                if (previewSlot(id, name, substack = true)) {
                    val dragged = previewDragged ?: return null
                    return chainOf(store, dragged)
                }
                val child = store.inputBlock(id, name) ?: return null
                return chainOf(store, child)
            }
        }
        val g = geometry.compose(spec, content)
        if (!live) geoms[id] = g
        return g
    }

    /**
     * The text a value input shows: the shadow block's field for a menu, the inline primitive for
     * a literal, and nothing at all when a reporter is plugged in.
     */
    private fun inputText(store: BlockStore, id: String, part: Part.Input): String {
        if (id == liveEditBlock && part.name == liveEditInput) return liveEditText ?: ""
        val child = store.inputBlock(id, part.name)
        if (child != null && store.isShadow(child)) {
            val field = part.menu?.field
            return (field?.let { store.field(child, it) }) ?: part.menu?.default ?: part.default
        }
        if (child != null) return ""
        return when (part.kind) {
            SlotKind.MENU -> store.literal(id, part.name)?.takeIf { it.isNotEmpty() }
                ?: part.menu?.default ?: part.default
            SlotKind.TEXT, SlotKind.NUMBER -> store.literal(id, part.name) ?: part.default
            else -> ""
        }
    }

    private fun previewSlot(owner: String, input: String, substack: Boolean): Boolean {
        if (previewDragged == null) return false
        val anchor = previewAnchor as? BlockStore.Anchor.Slot ?: return false
        if (anchor.ownerId != owner || anchor.inputName != input) return false
        return (anchor.kind == SlotKind.SUBSTACK) == substack
    }

    /** A stack sitting in a mouth: getHeightWidth() over the whole chain, notches deducted. */
    private fun chainOf(store: BlockStore, start: String,
                        allowPreview: Boolean = true): MouthContent {
        var total = 0f
        var widest = 0f
        var count = 0
        var last: String? = null

        fun walk(first: String?, allowInsert: Boolean) {
            val seen = HashSet<String>()
            var cur = first
            while (cur != null && seen.add(cur)) {
                val g = geomOf(store, cur)
                total += g.height
                widest = max(widest, g.width)
                count++
                last = cur
                val dragged = previewDragged
                val anchor = previewAnchor
                if (allowInsert && allowPreview && dragged != null &&
                    anchor is BlockStore.Anchor.After && anchor.blockId == cur) {
                    walk(dragged, false)
                }
                cur = store.next(cur)
            }
        }
        walk(start, true)
        // Each connected pair shares one notch, and a chain ending in a block with a `next` gets
        // its own notch drawn at the bottom of the mouth.
        val height = if (count > 0) total - notchH * (count - 1) else 0f
        val openEnd = last != null && specFor(store, last!!).connectsBelow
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
            val dragged = previewDragged
            val anchor = previewAnchor
            if (dragged != null && dragged != cur &&
                anchor is BlockStore.Anchor.After && anchor.blockId == cur) {
                // Reserve the inserted stack's height: blocks below the snap move down now,
                // so the drop visibly makes room before the tree is committed.
                val inserted = chainOf(store, dragged, allowPreview = false)
                cy += inserted.height - notchH
            }
            cur = store.next(cur)
        }
    }

    /**
     * A folded top-level script. Hats stay visible; a hatless stack gets a synthetic hat-shaped
     * comment block so it reads as a script too. The original JSON is never touched.
     */
    private fun placeFolded(store: BlockStore, topId: String, fold: ScriptFold,
                            x: Float, y: Float) {
        val topSpec = specFor(store, topId)
        // Loose reporters are not stacks and have no script to fold.
        if (topSpec.shape == Shape.REPORTER || topSpec.shape == Shape.BOOLEAN) {
            placeChain(store, topId, x, y)
            return
        }
        val hasHat = topSpec.shape == Shape.HAT
        var cy = y
        if (hasHat) {
            val hatGeom = geomOf(store, topId)
            place(store, topId, x, cy, hatGeom)
            cy += hatGeom.height - if (hatGeom.hasNext) notchH else 0f
            when (fold) {
                is ScriptFold.Collapsed -> {
                    val spec = collapsedSpec(topSpec.category, fold.hidden, hatShape = false)
                    val g = syntheticGeom(spec, switchOn = false)
                    placeSynthetic(collapsedId(topId), spec, x, cy, g)
                }
                is ScriptFold.Expanded -> {
                    val body = store.next(topId)
                    val category = body?.let { specFor(store, it).category } ?: topSpec.category
                    val spec = pinSpec(category, hatShape = false)
                    val g = syntheticGeom(spec, switchOn = fold.pinned)
                    placeSynthetic(pinId(topId), spec, x, cy, g)
                    cy += g.height - if (g.hasNext) notchH else 0f
                    if (body != null) placeChain(store, body, x, cy)
                }
            }
        } else {
            when (fold) {
                is ScriptFold.Collapsed -> {
                    val spec = collapsedSpec(topSpec.category, fold.hidden, hatShape = true)
                    val g = syntheticGeom(spec, switchOn = false)
                    placeSynthetic(collapsedId(topId), spec, x, y, g)
                }
                is ScriptFold.Expanded -> {
                    val spec = pinSpec(topSpec.category, hatShape = true)
                    val g = syntheticGeom(spec, switchOn = fold.pinned)
                    placeSynthetic(pinId(topId), spec, x, y, g)
                    cy += g.height - if (g.hasNext) notchH else 0f
                    placeChain(store, topId, x, cy)
                }
            }
        }
    }

    private fun collapsedSpec(category: String, hidden: Int, hatShape: Boolean): BlockSpec =
        BlockSpec(
            COLLAPSED_OPCODE, category, if (hatShape) Shape.HAT else Shape.STACK,
            listOf(Part.Label("展开  剩余${hidden}积木▾")),
            comment = true,
        )

    private fun pinSpec(category: String, hatShape: Boolean): BlockSpec =
        BlockSpec(
            PIN_OPCODE, category, if (hatShape) Shape.HAT else Shape.STACK,
            listOf(
                Part.Label("脚本已展开"),
                Part.EditorSwitch("pin", "pin.svg", EditorSwitchShape.ROUND, 24f),
            ),
            comment = true,
        )

    private val syntheticGeoms = HashMap<String, Geom>()

    private fun syntheticGeom(spec: BlockSpec, switchOn: Boolean): Geom {
        val key = "${spec.opcode}|${spec.category}|${spec.shape}|${spec.parts}|$switchOn"
        syntheticGeoms[key]?.let { return it }
        val content = object : GeomContent {
            override fun fieldText(part: Part.Field): String = part.default
            override fun inputText(part: Part.Input): String = part.default
            override fun editorSwitchOn(part: Part.EditorSwitch): Boolean = switchOn
            override fun inputChild(name: String): Pair<Float, Float>? = null
            override fun mouthChild(name: String): MouthContent? = null
        }
        val g = geometry.compose(spec, content)
        syntheticGeoms[key] = g
        return g
    }

    /** The real block at the end of a folded script's hidden chain (or its hat). */
    private fun hiddenTail(store: BlockStore, topId: String): String? {
        if (store.block(topId) == null) return null
        val hasHat = specFor(store, topId).shape == Shape.HAT
        var cur = if (hasHat) store.next(topId) else topId
        if (cur == null) return if (hasHat) topId else null
        var last = cur
        val seen = HashSet<String>()
        while (cur != null && seen.add(cur)) {
            last = cur
            cur = store.next(cur)
        }
        return last
    }

    private fun placeSynthetic(id: String, spec: BlockSpec, x: Float, y: Float, g: Geom) {
        laid.add(LaidBlock(
            id, spec, Offset(x, y), g,
            Rect(x, y - g.hatHeight, x + g.width, y + g.height),
            if (g.hasNext) Offset(x, y + g.height - notchH) else null,
            emptyList(), emptyList(), Palette.primaryOf(spec.category),
            comment = true,
        ))
    }

    private fun place(store: BlockStore, id: String, x: Float, y: Float, g: Geom) {
        val spec = specFor(store, id)
        val slots = g.slots.map {
            SlotRect(it.name, it.kind,
                Rect(x + it.x, y + it.top, x + it.x + it.width, y + it.top + it.height),
                filled = it.shape == null || it.reporter,
                colour = it.colour != null)
        }
        val mouths = g.mouths.map {
            MouthRect(it.name, Rect(x + it.x, y + it.top, x + g.width, y + it.top + it.height))
        }
        laid.add(LaidBlock(
            id, spec,
            Offset(x, y), g,
            Rect(x, y - g.hatHeight, x + g.width, y + g.height),
            if (g.hasNext) Offset(x, y + g.height - notchH) else null,
            slots, mouths, Palette.primaryOf(spec.category),
            shadow = store.isShadow(id),
            comment = spec.comment,
            notice = spec.notice || Palette.isNonStandard(spec.opcode),
            added = spec.added))

        // Nested reporters: the slot geometry already points at where the child's origin goes.
        for (slot in g.slots) {
            val child = store.inputBlock(id, slot.name) ?: continue
            if (store.isShadow(child) && !isLaidShadow(store, child)) continue
            placeChain(store, child, x + slot.x, y + slot.top)
        }
        // A dashed outlet hangs off the right edge: the reporter's output connection sits at
        // the outlet point, half its own height down.
        for (outlet in g.dashedOutlets) {
            val child = store.inputBlock(id, outlet.name) ?: continue
            if (store.isShadow(child) && !isLaidShadow(store, child)) continue
            val childGeom = geomOf(store, child)
            placeChain(store, child, x + outlet.x, y + outlet.y - childGeom.height / 2f)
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
            if (!block.rect.contains(Offset(x, y))) continue
            // A C block's bounding box reaches as far as its widest mouth body, while its
            // painted outline ends at the header's right edge (scratch-blocks leaves the
            // mouth open). Hit the SVG outline itself so blank space beside a mouth does not
            // drag the enclosing block.
            val outline = Path.makeFromSVGString(block.geom.path)
            if (outline == null) return block.id
            try {
                if (outline.contains(x - block.origin.x, y - block.origin.y)) return block.id
            } finally {
                outline.close()
            }
        }
        return null
    }

    /** The editor switch button under a workspace layout point, with its owning laid block. */
    fun editorSwitchAt(x: Float, y: Float): Pair<LaidBlock, EditorSwitchGeom>? {
        for (block in laid.asReversed()) {
            for (sw in block.geom.switches) {
                val rect = Rect(block.origin.x + sw.x, block.origin.y + sw.top,
                    block.origin.x + sw.x + sw.width, block.origin.y + sw.top + sw.height)
                if (rect.contains(Offset(x, y))) return block to sw
            }
        }
        return null
    }

    /** The corner badge (extension, added, or notice) under a workspace point, or null. */
    fun addedBadgeAt(x: Float, y: Float): LaidBlock? = addedBadgeAt(laid, x, y)

    /** A block's corner badge under a point in an arbitrary laid-out list (palette too). */
    fun addedBadgeAt(laid: List<LaidBlock>, x: Float, y: Float): LaidBlock? {
        for (block in laid.asReversed()) {
            if (!block.added && block.spec.extensionId == null) continue
            val badge = BlockPainter.badgeRect(block, scale) ?: continue
            if (x >= badge.left && x <= badge.right && y >= badge.top && y <= badge.bottom) {
                return block
            }
        }
        return null
    }

    /**
     * The white text / number literal slot at the point, if any. A slot occupied by a reporter
     * ([SlotRect.filled]) has no literal to edit; nested blocks are laid out after their host so
     * the reverse walk sees the topmost block first.
     */
    fun literalSlotAt(x: Float, y: Float): SlotHit? {
        for (block in laid.asReversed()) {
            for (slot in block.slots) {
                if (slot.filled) continue
                if (slot.kind != SlotKind.TEXT && slot.kind != SlotKind.NUMBER) continue
                if (slot.rect.contains(Offset(x, y))) return SlotHit(block.id, slot)
            }
        }
        return null
    }

    /** The colour swatch under a point in a workspace or palette layout, or null. */
    fun colourSlotAt(x: Float, y: Float): ColourHit? = colourSlotAt(laid, x, y)

    fun colourSlotAt(laid: List<LaidBlock>, x: Float, y: Float): ColourHit? {
        for (block in laid.asReversed()) {
            for ((index, slot) in block.slots.withIndex()) {
                if (!slot.colour || !slot.rect.contains(Offset(x, y))) continue
                val input = block.spec.parts.filterIsInstance<Part.Input>()
                    .firstOrNull { it.name == slot.name } ?: continue
                val list = block.geom.slots.getOrNull(index)
                val value = list?.text ?: input.menu?.default ?: input.default
                return ColourHit(block.id, block.spec, input, slot.rect, value)
            }
        }
        return null
    }

    /** The dropdown under a canvas point, or null. Works on both workspace and palette layout. */
    fun dropdownAt(x: Float, y: Float): DropdownHit? = dropdownAt(laid, x, y)

    fun dropdownAt(laid: List<LaidBlock>, x: Float, y: Float): DropdownHit? {
        for (block in laid.asReversed()) {
            for (box in block.geom.boxes) {
                val field = box.field ?: continue
                if (!field.dropdown) continue
                val rect = Rect(
                    block.origin.x + box.x,
                    block.origin.y + box.top,
                    block.origin.x + box.x + box.width,
                    block.origin.y + box.top + box.height,
                )
                if (rect.contains(Offset(x, y))) {
                    return DropdownHit.Field(block.id, block.spec, field, rect)
                }
            }
            for (i in block.slots.indices) {
                val slot = block.slots[i]
                val g = block.geom.slots.getOrNull(i) ?: continue
                if (!g.arrow || !slot.rect.contains(Offset(x, y))) continue
                val input = block.spec.parts.filterIsInstance<Part.Input>()
                    .firstOrNull { it.name == slot.name } ?: continue
                return DropdownHit.Menu(block.id, block.spec, input, slot.rect)
            }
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
        val commentOrigins = laid.filter { it.comment }.mapTo(HashSet()) { it.origin }
        var best: Snap? = null
        var bestDistance = Float.MAX_VALUE

        for (block in laid) {
            // Shadow blocks are visual parts of their owner (a procedure prototype in its
            // definition hat, an argument reporter in that prototype); they never take a snap.
            if (block.shadow) continue
            if (block.comment) {
                // A collapsed script represents its whole hidden chain: dropping a statement
                // stack there appends to the real tail (and the editor expands it on drop).
                if (block.spec.opcode == COLLAPSED_OPCODE && statementDrag) {
                    val topId = foldTopId(block.id)
                    val tail = topId?.let { hiddenTail(store, it) }
                    val below = block.next
                    if (tail != null && below != null &&
                        specFor(store, tail).connectsBelow) {
                        val r = block.rect
                        val dx = when {
                            px < r.left -> r.left - px
                            px > r.right -> px - r.right
                            else -> 0f
                        }
                        val dy = when {
                            py < r.top -> r.top - py
                            py > r.bottom -> py - r.bottom
                            else -> 0f
                        }
                        val distance = minOf(dx + dy, abs(px - below.x) + abs(py - below.y))
                        if (distance < reach && distance < bestDistance) {
                            bestDistance = distance
                            best = Snap(BlockStore.Anchor.After(tail), below.x, below.y)
                        }
                    }
                }
                continue
            }
            if (block.id == draggedId || store.isDescendant(block.id, draggedId)) continue
            val below = block.next
            if (below != null && statementDrag && below !in commentOrigins) {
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
                    slot.kind in setOf(SlotKind.TEXT, SlotKind.NUMBER, SlotKind.REPORT,
                        SlotKind.MENU)) ||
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
    fun layoutPalette(
        specs: List<BlockSpec>,
        valueOverride: (BlockSpec, Part.Input) -> String? = { _, _ -> null },
        fieldOverride: (BlockSpec, Part.Field) -> String? = { _, _ -> null },
    ): List<LaidBlock> {
        val out = ArrayList<LaidBlock>()
        val margin = Blocks.FLYOUT_MARGIN * scale
        val checkboxSize = Blocks.CHECKBOX_SIZE * scale
        val checkboxShift = Blocks.CHECKBOX_SPACE_X * scale
        var y = margin
        for (spec in specs) {
            val content = object : GeomContent {
                override fun fieldText(part: Part.Field): String =
                    fieldOverride(spec, part) ?: paletteContent.fieldText(part)
                override fun inputText(part: Part.Input): String =
                    valueOverride(spec, part) ?: paletteContent.inputText(part)
                override fun inputChild(name: String): Pair<Float, Float>? = null
                override fun mouthChild(name: String): MouthContent? = null
            }
            val g = geometry.compose(spec, content)
            val originY = y + g.hatHeight
            val originX = margin + if (spec.checkboxInFlyout) checkboxShift else 0f
            val slots = g.slots.map {
                SlotRect(it.name, it.kind,
                    Rect(originX + it.x, originY + it.top,
                        originX + it.x + it.width, originY + it.top + it.height),
                    filled = false,
                    colour = it.colour != null)
            }
            val visualHeight = g.hatHeight + g.height
            val checkbox = if (spec.checkboxInFlyout) {
                val top = y + (visualHeight - checkboxSize) / 2f
                Rect(margin, top, margin + checkboxSize, top + checkboxSize)
            } else null
            out.add(LaidBlock(
                spec.opcode, spec, Offset(originX, originY), g,
                Rect(originX, originY - g.hatHeight, originX + g.width, originY + g.height),
                if (g.hasNext) Offset(originX, originY + g.height - notchH) else null,
                slots, emptyList(), Palette.primaryOf(spec.category), checkbox,
                comment = spec.comment,
                notice = spec.notice || Palette.isNonStandard(spec.opcode),
                added = spec.added))
            y += visualHeight + margin
        }
        return out
    }

    /** A free spot on the workspace for a block added from the palette. */
    fun freeSpot(store: BlockStore): Pair<Float, Float> {
        val tops = store.topLevelIds()
        if (tops.isEmpty()) return 40f to 40f
        var bottom = 0f
        for (id in tops) {
            val block = laidOf(id) ?: laidOf(collapsedId(id)) ?: laidOf(pinId(id)) ?: continue
            bottom = max(bottom, block.rect.bottom)
        }
        return 40f to (toUnits(bottom) + 24f)
    }

    private fun isLaidShadow(store: BlockStore, id: String): Boolean =
        Procedures.isLaidShadow(store.opcode(id))

    private val paletteContent = object : GeomContent {
        override fun fieldText(part: Part.Field): String =
            if (part.default.isEmpty()) part.name else part.default

        override fun inputText(part: Part.Input): String =
            if (part.kind == SlotKind.MENU) part.menu?.default ?: part.default else part.default

        override fun inputChild(name: String): Pair<Float, Float>? = null

        override fun mouthChild(name: String): MouthContent? = null
    }

    companion object {
        /** Editor-only synthetic fold opcodes (never serialized to project.json). */
        const val COLLAPSED_OPCODE = "collapsed_block"
        const val PIN_OPCODE = "editor_pin_switch"
        private const val COLLAPSED_PREFIX = "editor:collapsed:"
        private const val PIN_PREFIX = "editor:pin:"

        fun collapsedId(topId: String): String = COLLAPSED_PREFIX + topId
        fun pinId(topId: String): String = PIN_PREFIX + topId

        /** The real top-level id behind a synthetic fold id, or null for ordinary ids. */
        fun foldTopId(id: String): String? = when {
            id.startsWith(COLLAPSED_PREFIX) -> id.removePrefix(COLLAPSED_PREFIX)
            id.startsWith(PIN_PREFIX) -> id.removePrefix(PIN_PREFIX)
            else -> null
        }

        /** Blockly.SNAP_RADIUS: how near a connection has to be to grab. */
        private const val SNAP_RADIUS = 48f

        private val cjkFace: Typeface by lazy {
            val manager = FontMgr.default
            val medium = FontStyle.NORMAL.withWeight(FontWeight.MEDIUM.value)
            manager.matchFamilyStyle("Microsoft YaHei", medium)
                ?: manager.matchFamilyStyle("Microsoft YaHei UI", medium)
                ?: manager.matchFamilyStyle("Microsoft YaHei", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle("Segoe UI", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle(null, FontStyle.NORMAL)
                ?: manager.legacyMakeTypeface("", FontStyle.NORMAL)!!
        }

        private val latinFace: Typeface by lazy {
            val manager = FontMgr.default
            manager.matchFamilyStyle("Consolas", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle("Courier New", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle("Segoe UI", FontStyle.NORMAL)
                ?: manager.matchFamilyStyle(null, FontStyle.NORMAL)
                ?: manager.legacyMakeTypeface("", FontStyle.NORMAL)!!
        }

        /** The CJK block face (medium Microsoft YaHei on Windows). */
        fun typeface(): Typeface = cjkFace

        /** The Latin/digit block face (Consolas on Windows). */
        fun latinTypeface(): Typeface = latinFace

        /** Pixels per block unit: the display density times the workspace's default zoom. */
        fun scaleOf(density: Float): Float = density * Blocks.DEFAULT_SCALE

        /** `.blocklyText { font-size: 12pt }`: 16px at zoom 1, scaled by [scaleOf]. */
        fun font(scale: Float): Font = Font(typeface(), Blocks.FONT_SIZE * scale)

        /** Latin/digits run one CSS pixel larger than the CJK face. */
        fun latinFont(scale: Float): Font = Font(latinTypeface(), (Blocks.FONT_SIZE + 1f) * scale)

        fun specOf(store: BlockStore, id: String,
                   procedures: Procedures.Index? = null): BlockSpec {
            val opcode = store.opcode(id)
            // Procedure specs are dynamic: a call's Returner shape and its outlet reporter's
            // boolean/round shape follow the definition, so they win over generic templates.
            Procedures.specOf(store, id, procedures)?.let { return it }
            Palette.spec(opcode)?.let { return legacySelectorSpec(store, id, it) }
            // A block the palette does not know (loaded from a file): draw it as a plain stack
            // block carrying its opcode, so it is still visible and deletable.
            return BlockSpec(opcode, "motion", Shape.STACK,
                listOf(Part.Label(opcode), Part.Label(store.field(id, "") ?: "")),
                notice = true)
        }

        /** Old sb3 files carry variable/list selectors as fields; keep those blocks as fields. */
        private fun legacySelectorSpec(store: BlockStore, id: String, spec: BlockSpec): BlockSpec {
            val fields = store.block(id)?.get("fields") as? Map<*, *> ?: return spec
            if (spec.parts.none { it is Part.Input && it.kind == SlotKind.MENU &&
                    (it.name == "VARIABLE" || it.name == "LIST") && fields.containsKey(it.name) }) {
                return spec
            }
            val parts = spec.parts.map { part ->
                if (part is Part.Input && part.kind == SlotKind.MENU &&
                    (part.name == "VARIABLE" || part.name == "LIST") &&
                    fields.containsKey(part.name)) {
                    Part.Field(
                        part.name, store.field(id, part.name) ?: part.default,
                        if (part.name == "VARIABLE") FieldKind.VARIABLE else FieldKind.LIST,
                    )
                } else part
            }
            return spec.copy(parts = parts)
        }
    }
}

