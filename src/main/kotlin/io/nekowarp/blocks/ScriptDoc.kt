package io.nekowarp.blocks

import io.nekowarp.vm.Json

/**
 * The editable project: the raw project.json tree plus the block operations the editor needs.
 *
 * Editing happens on the same JSON the loader reads (`Project.loadTolerant(json)`), so what the
 * editor produces is exactly what a saved file contains -- there is no second model to keep in
 * sync, and the compiler is the only judge of whether an edit is valid.
 */

@Suppress("UNCHECKED_CAST")
fun Any?.asMap(): MutableMap<String, Any?> = this as MutableMap<String, Any?>

@Suppress("UNCHECKED_CAST")
fun Any?.asList(): MutableList<Any?> = this as MutableList<Any?>

/** One target's slice of project.json: its blocks, its variables and lists. */
class ScriptDoc(val root: MutableMap<String, Any?>) {

    val targets: MutableList<MutableMap<String, Any?>> get() = root["targets"].asList().map { it.asMap() }.toMutableList()

    fun target(index: Int): MutableMap<String, Any?> = root["targets"].asList()[index].asMap()

    fun targetCount(): Int = root["targets"].asList().size

    fun targetName(index: Int): String = target(index)["name"] as? String ?: "target"

    fun isStage(index: Int): Boolean = target(index)["isStage"] == true

    fun blocks(index: Int): MutableMap<String, Any?> = store(index).blocks

    fun store(index: Int): BlockStore {
        val t = target(index)
        val blocks = t["blocks"] ?: mutableMapOf<String, Any?>().also { t["blocks"] = it }
        return BlockStore(blocks.asMap())
    }

    /** Variables a target can see: its own first, then the stage's (global ones). */
    fun variables(index: Int): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        val own = target(index)["variables"] as? MutableMap<*, *>
        own?.forEach { (id, desc) ->
            val d = desc.asAnyList() ?: return@forEach
            out.add(Triple(d.getOrNull(0)?.toString() ?: "", id.toString(), targetName(index)))
        }
        if (!isStage(index)) {
            val stage = stageIndex()
            val shared = target(stage)["variables"] as? MutableMap<*, *>
            shared?.forEach { (id, desc) ->
                val d = desc.asAnyList() ?: return@forEach
                out.add(Triple(d.getOrNull(0)?.toString() ?: "", id.toString(), targetName(stage)))
            }
        }
        return out
    }

    /** Lists a target can see: its own first, then the stage's. */
    fun lists(index: Int): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        val own = target(index)["lists"] as? MutableMap<*, *>
        own?.forEach { (id, desc) ->
            val d = desc.asAnyList() ?: return@forEach
            out.add(Triple(d.getOrNull(0)?.toString() ?: "", id.toString(), targetName(index)))
        }
        if (!isStage(index)) {
            val stage = stageIndex()
            val shared = target(stage)["lists"] as? MutableMap<*, *>
            shared?.forEach { (id, desc) ->
                val d = desc.asAnyList() ?: return@forEach
                out.add(Triple(d.getOrNull(0)?.toString() ?: "", id.toString(), targetName(stage)))
            }
        }
        return out
    }

    fun broadcasts(): List<Pair<String, String>> {
        val stage = target(stageIndex())
        val out = mutableListOf<Pair<String, String>>()
        (stage["broadcasts"] as? MutableMap<*, *>)?.forEach { (id, name) ->
            out.add((name?.toString() ?: "") to id.toString())
        }
        return out
    }

    fun costumes(index: Int): List<String> =
        (target(index)["costumes"] as? List<*>)?.mapNotNull {
            ((it as? Map<*, *>)?.get("name"))?.toString()
        } ?: emptyList()

    fun sounds(index: Int): List<String> =
        (target(index)["sounds"] as? List<*>)?.mapNotNull {
            ((it as? Map<*, *>)?.get("name"))?.toString()
        } ?: emptyList()

    fun stageIndex(): Int = targetCount().let { n ->
        (0 until n).firstOrNull { isStage(it) } ?: 0
    }

    // ------------------------------------------------------------- auto-create

    /** Declares a variable (the target's own when [local]) and returns (name, id). */
    fun addVariable(index: Int, name: String, local: Boolean): Pair<String, String> {
        val owner = if (local) index else stageIndex()
        val t = target(owner)
        val vars = (t["variables"] ?: mutableMapOf<String, Any?>().also { t["variables"] = it }).asMap()
        val id = freshKey(vars, "v")
        vars[id] = mutableListOf<Any?>(name, 0.0)
        return name to id
    }

    fun addList(index: Int, name: String, local: Boolean): Pair<String, String> {
        val owner = if (local) index else stageIndex()
        val t = target(owner)
        val lists = (t["lists"] ?: mutableMapOf<String, Any?>().also { t["lists"] = it }).asMap()
        val id = freshKey(lists, "l")
        lists[id] = mutableListOf<Any?>(name, mutableListOf<Any?>())
        return name to id
    }

    fun addBroadcast(name: String = "消息1"): Pair<String, String> {
        val stage = target(stageIndex())
        val map = (stage["broadcasts"] ?: mutableMapOf<String, Any?>().also {
            stage["broadcasts"] = it
        }).asMap()
        val id = freshKey(map, "b")
        map[id] = name
        return name to id
    }

    /** Appends a sprite that reuses [costume]; no new asset bytes are involved. */
    fun addSprite(costume: MutableMap<String, Any?>): Int {
        val targets = root["targets"].asList()
        val names = targets.map { (it.asMap()["name"] as? String) ?: "" }.toSet()
        var n = targets.size
        while (names.contains("角色$n")) n++
        val sprite = mutableMapOf<String, Any?>(
            "isStage" to false,
            "name" to "角色$n",
            "variables" to mutableMapOf<String, Any?>(),
            "lists" to mutableMapOf<String, Any?>(),
            "broadcasts" to mutableMapOf<String, Any?>(),
            "blocks" to mutableMapOf<String, Any?>(),
            "comments" to mutableMapOf<String, Any?>(),
            "currentCostume" to 0.0,
            "costumes" to mutableListOf<Any?>(costume),
            "sounds" to mutableListOf<Any?>(),
            "x" to 0.0,
            "y" to 0.0,
            "direction" to 90.0,
            "size" to 100.0,
            "visible" to true,
            "layerOrder" to targets.size.toDouble(),
        )
        targets.add(sprite)
        return targets.size - 1
    }

    /** Drops a sprite; the stage cannot be removed. Returns true when something was. */
    fun removeTarget(index: Int): Boolean {
        val targets = root["targets"].asList()
        if (index < 0 || index >= targets.size || isStage(index)) return false
        targets.removeAt(index)
        return true
    }

    private fun freshKey(map: Map<*, *>, prefix: String): String {
        var n = 1
        while (map.containsKey("$prefix-$n")) n++
        return "$prefix-$n"
    }

    private fun Any?.asAnyList(): List<Any?>? = this as? List<Any?>
}

/**
 * The block map of one target, edited in place.
 *
 * Every mutation keeps the sb3 invariants the compiler relies on: `next`/`parent` agree in both
 * directions, a detached block is `topLevel` with x/y, an input that loses its block falls back
 * to its shadow (`[1, shadow]`) instead of pointing at nothing.
 */
class BlockStore(val blocks: MutableMap<String, Any?>) {

    fun block(id: String): MutableMap<String, Any?>? = blocks[id] as? MutableMap<String, Any?>

    fun opcode(id: String): String = block(id)?.get("opcode") as? String ?: ""

    fun next(id: String): String? = block(id)?.get("next") as? String

    fun parent(id: String): String? = block(id)?.get("parent") as? String

    fun isTopLevel(id: String): Boolean = block(id)?.get("topLevel") == true

    fun isShadow(id: String): Boolean = block(id)?.get("shadow") == true

    fun x(id: String): Double = (block(id)?.get("x") as? Number)?.toDouble() ?: 0.0

    fun y(id: String): Double = (block(id)?.get("y") as? Number)?.toDouble() ?: 0.0

    fun topLevelIds(): List<String> {
        val out = blocks.keys.filter { isTopLevel(it) && !isShadow(it) }
        return out.sortedWith(compareBy({ y(it) }, { x(it) }))
    }

    /** The blocks of a stack starting at [start], following `next`. */
    fun chain(start: String): List<String> {
        val out = mutableListOf<String>()
        var cur: String? = start
        while (cur != null && !out.contains(cur)) {
            out.add(cur)
            cur = next(cur)
        }
        return out
    }

    fun newId(prefix: String = "b"): String {
        var n = blocks.size + 1
        while (blocks.containsKey("$prefix$n")) n++
        return "$prefix$n"
    }

    fun inputs(id: String): MutableMap<String, Any?>? {
        val b = block(id) ?: return null
        val existing = b["inputs"] as? MutableMap<*, *>
        if (existing != null) return existing.asMap()
        val fresh = mutableMapOf<String, Any?>()
        b["inputs"] = fresh
        return fresh
    }

    fun fields(id: String): MutableMap<String, Any?>? {
        val b = block(id) ?: return null
        val existing = b["fields"] as? MutableMap<*, *>
        if (existing != null) return existing.asMap()
        val fresh = mutableMapOf<String, Any?>()
        b["fields"] = fresh
        return fresh
    }

    fun setNext(id: String, next: String?) {
        val b = block(id) ?: return
        b["next"] = next
        if (next != null) block(next)?.put("parent", id)
    }

    /** A literal value sitting inline in an input slot, or null when a block fills it. */
    fun literal(id: String, input: String): String? {
        val desc = inputs(id)?.get(input) as? List<*> ?: return null
        if ((desc.getOrNull(0) as? Number)?.toInt() != 1) return null
        val value = desc.getOrNull(1) as? List<*> ?: return null
        return value.getOrNull(1)?.toString() ?: ""
    }

    fun setLiteral(id: String, input: String, text: String) {
        val inputs = inputs(id) ?: return
        val desc = inputs[input] as? List<*>
        if (desc != null && (desc.getOrNull(0) as? Number)?.toInt() == 1) {
            val slot = desc.getOrNull(1) as? MutableList<Any?>
            if (slot != null) {
                slot[1] = text
                return
            }
        }
        inputs[input] = mutableListOf<Any?>(1, mutableListOf<Any?>(10.0, text))
    }

    /** The block filling an input slot (a reporter or a menu shadow), or null. */
    fun inputBlock(id: String, input: String): String? {
        val desc = inputs(id)?.get(input) as? List<*> ?: return null
        val candidate = desc.getOrNull(1)
        return if (candidate is String) candidate else null
    }

    /** The block a menu field refers to, for the editor to read its value. */
    fun field(id: String, name: String): String? {
        val descriptor = fields(id)?.get(name) as? List<*> ?: return null
        return descriptor.getOrNull(0)?.toString()
    }

    fun setField(id: String, name: String, value: String) {
        val fields = fields(id) ?: return
        val descriptor = fields[name] as? List<*>
        if (descriptor != null) {
            (descriptor as MutableList<Any?>)[0] = value
        } else {
            fields[name] = mutableListOf<Any?>(value, null)
        }
    }

    // ------------------------------------------------------------ structure

    /** Every block reachable from [id]: itself, its `next` chain, and every input block. */
    fun subtree(id: String): List<String> {
        val out = linkedSetOf<String>()
        fun walk(cur: String?) {
            if (cur == null || out.contains(cur) || block(cur) == null) return
            out.add(cur)
            walk(next(cur))
            val inputs = inputs(cur) ?: return
            for (value in inputs.values) {
                val desc = value as? List<*> ?: continue
                val candidate = desc.getOrNull(1)
                if (candidate is String) walk(candidate)
                val shadow = desc.getOrNull(2)
                if (shadow is String) walk(shadow)
            }
        }
        walk(id)
        return out.toList()
    }

    fun isDescendant(candidate: String, ancestor: String): Boolean = subtree(ancestor).contains(candidate)

    /**
     * Removes [id]'s subtree and unlinks it from its parent. The parent's input falls back to
     * its shadow; its `next` becomes null.
     */
    fun delete(id: String) {
        val doomed = subtree(id)
        unlink(id)
        for (victim in doomed) blocks.remove(victim)
    }

    /** Detaches [id] from its parent without deleting it: it becomes a loose top-level block. */
    fun detach(id: String, x: Double = 0.0, y: Double = 0.0) {
        unlink(id)
        val b = block(id) ?: return
        b["topLevel"] = true
        b["x"] = x
        b["y"] = y
    }

    private fun unlink(id: String) {
        val b = block(id) ?: return
        val p = parent(id)
        if (p != null) {
            val parentBlock = block(p)
            if (parentBlock != null) {
                if (parentBlock["next"] == id) parentBlock["next"] = null
                val inputs = inputs(p)
                if (inputs != null) {
                    for ((name, value) in inputs.entries.toList()) {
                        if (removeFromInput(inputs, name, value, id)) break
                    }
                }
            }
        }
        b["parent"] = null
    }

    private fun removeFromInput(inputs: MutableMap<String, Any?>, name: String,
                                value: Any?, childId: String): Boolean {
        val desc = value as? MutableList<Any?> ?: return false
        if (desc.getOrNull(1) != childId) return false
        return when ((desc.getOrNull(0) as? Number)?.toInt()) {
            1 -> {
                // A menu shadow sat in the slot: it becomes an empty literal slot.
                inputs[name] = mutableListOf<Any?>(1, mutableListOf<Any?>(10.0, ""))
                true
            }
            3 -> {
                val shadow = desc.getOrNull(2)
                if (shadow != null) {
                    inputs[name] = mutableListOf<Any?>(1, shadow)
                } else {
                    inputs.remove(name)
                }
                true
            }
            else -> {
                inputs.remove(name)
                true
            }
        }
    }

    /** Appends [child] (with its subtree) under the last block of the stack starting at [top]. */
    fun appendToStack(top: String, child: String) {
        var cur = top
        while (true) {
            val n = next(cur) ?: break
            cur = n
        }
        insertAfter(cur, child)
    }

    /** Inserts [child], and the whole stack hanging off its `next`, right after [anchor]. */
    fun insertAfter(anchor: String, child: String) {
        val anchorBlock = block(anchor) ?: return
        val oldNext = anchorBlock["next"] as? String
        anchorBlock["next"] = child
        val childBlock = block(child) ?: return
        childBlock["parent"] = anchor
        childBlock.remove("x")
        childBlock.remove("y")
        childBlock["topLevel"] = false
        // What is being dropped may be the head of a stack: its own `next` chain stays with it
        // and the end of that chain takes over the anchor's old successor. Overwriting the
        // child's `next` here (as this used to) threw the rest of the dragged stack away.
        val tail = chain(child).last()
        val tailBlock = block(tail) ?: return
        tailBlock["next"] = oldNext
        if (oldNext != null) block(oldNext)?.put("parent", tail)
    }

    /**
     * Puts [child] into [owner]'s input [name]. The slot keeps its shadow when it had one, so
     * pulling the block back out restores the literal that was there.
     */
    fun attachToInput(owner: String, name: String, kind: SlotKind, child: String) {
        val inputs = inputs(owner) ?: return
        val existing = inputs[name] as? List<*>
        // A statement input holds the block on its own -- sb3 writes `[2, id]`, with no shadow
        // to obscure; a boolean input is the other shadowless one.
        val desc = if (kind == SlotKind.SUBSTACK) mutableListOf<Any?>(2, child) else when {
            existing == null -> when (kind) {
                SlotKind.BOOLEAN -> mutableListOf<Any?>(2, child)
                else -> mutableListOf<Any?>(3, child, mutableListOf<Any?>(10.0, ""))
            }
            (existing.getOrNull(0) as? Number)?.toInt() == 2 -> mutableListOf<Any?>(2, child)
            (existing.getOrNull(0) as? Number)?.toInt() == 3 ->
                mutableListOf<Any?>(3, child, (existing.getOrNull(2) as Any?))
            else -> mutableListOf<Any?>(3, child, existing.getOrNull(1))
        }
        inputs[name] = desc
        val childBlock = block(child) ?: return
        childBlock["parent"] = owner
        childBlock["topLevel"] = false
        childBlock.remove("x")
        childBlock.remove("y")
    }

    // ------------------------------------------------------------ placement

    /** What a block is attached to, for the snap previews. */
    sealed interface Anchor {
        data object Loose : Anchor
        data class After(val blockId: String) : Anchor
        data class Slot(val ownerId: String, val inputName: String, val kind: SlotKind) : Anchor
    }

    /** Attaches [child] at [anchor], detaching it from wherever it was first. */
    fun place(child: String, anchor: Anchor, x: Double = 0.0, y: Double = 0.0) {
        detach(child, x, y)
        when (anchor) {
            is Anchor.Loose -> Unit
            is Anchor.After -> insertAfter(anchor.blockId, child)
            is Anchor.Slot -> attachToInput(anchor.ownerId, anchor.inputName, anchor.kind, child)
        }
    }
}

/** Creates a fresh block (and its shadow slots) from a palette spec. */
object BlockFactory {

    fun create(store: BlockStore, spec: BlockSpec, doc: ScriptDoc, targetIndex: Int,
               x: Double, y: Double): String {
        val id = store.newId("b")
        val block = mutableMapOf<String, Any?>(
            "opcode" to spec.opcode,
            "next" to null,
            "parent" to null,
            "inputs" to mutableMapOf<String, Any?>(),
            "fields" to mutableMapOf<String, Any?>(),
            "shadow" to false,
            "topLevel" to true,
            "x" to x,
            "y" to y,
        )
        store.blocks[id] = block

        for (part in spec.parts) {
            when (part) {
                is Part.Label -> Unit
                is Part.Field -> {
                    val fields = store.fields(id) ?: continue
                    fields[part.name] = when (part.kind) {
                        FieldKind.MENU -> mutableListOf<Any?>(part.default, null)
                        FieldKind.VARIABLE -> {
                            if (part.id != null) {
                                mutableListOf<Any?>(part.default, part.id)
                            } else {
                                val first = doc.variables(targetIndex).firstOrNull()
                                    ?.let { it.first to it.second }
                                    ?: doc.addVariable(targetIndex, "我的变量", local = true)
                                mutableListOf<Any?>(first.first, first.second)
                            }
                        }
                        FieldKind.LIST -> {
                            if (part.id != null) {
                                mutableListOf<Any?>(part.default, part.id)
                            } else {
                                val first = doc.lists(targetIndex).firstOrNull()
                                    ?.let { it.first to it.second }
                                    ?: doc.addList(targetIndex, "我的列表", local = true)
                                mutableListOf<Any?>(first.first, first.second)
                            }
                        }
                        FieldKind.BROADCAST -> {
                            val first = doc.broadcasts().firstOrNull() ?: doc.addBroadcast()
                            mutableListOf<Any?>(first.first, first.second)
                        }
                    }
                }
                is Part.Input -> {
                    val inputs = store.inputs(id) ?: continue
                    when (part.kind) {
                        SlotKind.TEXT -> inputs[part.name] =
                            mutableListOf<Any?>(1, mutableListOf<Any?>(10.0, part.default))
                        SlotKind.NUMBER -> inputs[part.name] =
                            mutableListOf<Any?>(1, mutableListOf<Any?>(4.0, part.default))
                        SlotKind.BOOLEAN, SlotKind.REPORT, SlotKind.SUBSTACK -> Unit
                        SlotKind.MENU -> {
                            val menu = part.menu ?: continue
                            val shadowId = store.newId("m")
                            val (value, refId) = menuValue(doc, targetIndex, menu)
                            val shadow = mutableMapOf<String, Any?>(
                                "opcode" to menu.shadowOpcode,
                                "next" to null,
                                "parent" to id,
                                "inputs" to mutableMapOf<String, Any?>(),
                                "fields" to mutableMapOf<String, Any?>(
                                    menu.field to mutableListOf<Any?>(value, refId)),
                                "shadow" to true,
                                "topLevel" to false,
                            )
                            store.blocks[shadowId] = shadow
                            inputs[part.name] = mutableListOf<Any?>(1, shadowId)
                        }
                    }
                }
            }
        }
        return id
    }

    /** The menu shadow's field value and id: from the project when the menu names an entity. */
    private fun menuValue(doc: ScriptDoc, targetIndex: Int, menu: MenuDef): Pair<String, String?> {
        return when (menu.from) {
            MenuSource.LITERAL -> menu.default to null
            MenuSource.COSTUME -> (doc.costumes(targetIndex).firstOrNull() ?: "") to null
            MenuSource.SOUND -> (doc.sounds(targetIndex).firstOrNull() ?: "") to null
            MenuSource.BACKDROP -> (doc.costumes(doc.stageIndex()).firstOrNull() ?: "") to null
            MenuSource.BROADCAST -> {
                val first = doc.broadcasts().firstOrNull() ?: doc.addBroadcast()
                first.first to first.second
            }
        }
    }
}

/** Snapshot/restore of the whole project.json, for undo. */
class History(private val root: MutableMap<String, Any?>) {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()

    fun snapshot() {
        undoStack.addLast(Json.stringify(root))
        redoStack.clear()
    }

    /** Drops the newest snapshot: a gesture that turned out to change nothing. */
    fun abandonLast() {
        if (undoStack.isNotEmpty()) undoStack.removeLast()
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(Json.stringify(root))
        replaceWith(undoStack.removeLast())
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(Json.stringify(root))
        replaceWith(redoStack.removeLast())
        return true
    }

    private fun replaceWith(text: String) {
        val parsed = Json.parseObject(text)
        root.clear()
        root.putAll(parsed)
    }
}
