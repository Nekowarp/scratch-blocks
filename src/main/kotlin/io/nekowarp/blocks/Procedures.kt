package io.nekowarp.blocks

import io.nekowarp.vm.Json

/** The two argument kinds Scratch's custom block dialog offers (`%s` and `%b`). */
enum class ProcedureArgKind(val token: String, val reporterOpcode: String, val shape: Shape) {
    STRING_NUMBER("%s", "argument_reporter_string_number", Shape.REPORTER),
    BOOLEAN("%b", "argument_reporter_boolean", Shape.BOOLEAN);

    val slotKind: SlotKind
        get() = if (this == BOOLEAN) SlotKind.BOOLEAN else SlotKind.TEXT

    val defaultDisplayName: String
        get() = if (this == BOOLEAN) DEFAULT_BOOLEAN_ARG else DEFAULT_STRING_ARG

    companion object {
        const val DEFAULT_BOOLEAN_ARG = "boolean"
        const val DEFAULT_STRING_ARG = "number or text"
    }
}

/** One editable piece of a custom block declaration, in the dialog's order. */
sealed interface ProcedureComponent {
    data class Label(val text: String) : ProcedureComponent
    data class Arg(val kind: ProcedureArgKind, val name: String) : ProcedureComponent
}

/** Legacy draft shape retained for callers that build a name plus appended arguments. */
data class ProcedureDraftArg(val name: String, val boolean: Boolean = false)

/** One formal parameter of a defined custom block. */
data class ProcedureArg(
    val id: String,
    val name: String,
    val kind: ProcedureArgKind,
    val default: String = "",
)

/** A custom block definition as the palette and block layout read it. */
data class Procedure(
    val proccode: String,
    val definitionId: String,
    val args: List<ProcedureArg>,
    val warp: Boolean,
    /** Inferred from the typed return blocks inside its definition body. */
    val returnKind: ReturnKind = ReturnKind.NONE,
)

/**
 * Custom blocks (Scratch's "My Blocks") on the editing side.
 *
 * The runtime already compiles `procedures_definition` / `procedures_prototype` /
 * `procedures_call` and argument reporters; this file owns the project.json shapes those
 * blocks need and the dynamic [BlockSpec]s the editor draws them with.
 *
 * The shapes follow scratch-blocks: the definition hat contains the prototype shadow, the
 * prototype holds one argument-reporter shadow per input, and dragging one of those reporters
 * produces an ordinary (non-shadow) copy while the shadow stays in the hat.
 */
object Procedures {

    const val DEFAULT_NAME = "积木名称"
    const val DEFAULT_LABEL = "label text"

    /** Every custom block defined on the target, in block-map order. */
    fun all(doc: ScriptDoc, targetIndex: Int): List<Procedure> {
        val store = doc.store(targetIndex)
        val out = mutableListOf<Procedure>()
        for ((id, raw) in store.blocks) {
            val block = raw as? Map<*, *> ?: continue
            if (block["opcode"] == "procedures_definition") {
                procedureOf(store, id)?.let { out.add(it) }
            }
        }
        return out.distinctBy { it.proccode }
    }

    /**
     * One-pass lookup of every procedure definition in a store. Building this costs one scan
     * of the block map; resolving each `procedures_call` or outlet reporter through it is O(1)
     * instead of scanning the whole target per call.
     */
    class Index(private val store: BlockStore) {
        private data class Table(
            val byProccode: Map<String, Procedure>,
            val byDefinition: Map<String, Procedure>,
        )

        private val table: Table by lazy(LazyThreadSafetyMode.NONE) {
            val byProccode = LinkedHashMap<String, Procedure>()
            val byDefinition = HashMap<String, Procedure>()
            for ((id, raw) in store.blocks) {
                val block = raw as? Map<*, *> ?: continue
                if (block["opcode"] != "procedures_definition") continue
                val procedure = procedureOf(store, id) ?: continue
                byDefinition[id] = procedure
                if (!byProccode.containsKey(procedure.proccode)) {
                    byProccode[procedure.proccode] = procedure
                }
            }
            Table(byProccode, byDefinition)
        }

        fun byProccode(proccode: String): Procedure? = table.byProccode[proccode]

        fun byDefinition(definitionId: String): Procedure? = table.byDefinition[definitionId]

        fun returnKindOfCall(callId: String): ReturnKind {
            if (store.opcode(callId) != "procedures_call") return ReturnKind.NONE
            val mutation = store.block(callId)?.get("mutation") as? Map<*, *>
            val proccode = mutation?.get("proccode")?.toString() ?: ""
            return byProccode(proccode)?.returnKind ?: ReturnKind.NONE
        }
    }

    fun index(store: BlockStore): Index = Index(store)

    fun isArgumentReporterOpcode(opcode: String): Boolean =
        opcode == ProcedureArgKind.STRING_NUMBER.reporterOpcode ||
            opcode == ProcedureArgKind.BOOLEAN.reporterOpcode

    fun isArgumentReporter(store: BlockStore, id: String): Boolean =
        isArgumentReporterOpcode(store.opcode(id))

    /** Shadow blocks that scratch-blocks lays out as nested blocks rather than slot pills. */
    fun isLaidShadow(opcode: String): Boolean =
        isArgumentReporterOpcode(opcode) || opcode == "procedures_prototype"

    /** Joins declaration components the way updateDeclarationProcCode_ does. */
    fun proccodeFor(components: List<ProcedureComponent>): String {
        val sb = StringBuilder()
        for ((i, component) in components.withIndex()) {
            if (i > 0) sb.append(' ')
            sb.append(when (component) {
                is ProcedureComponent.Label -> component.text
                is ProcedureComponent.Arg -> component.kind.token
            })
        }
        return sb.toString()
    }

    /** Legacy `name %s %b` form. */
    fun proccodeFor(name: String, args: List<ProcedureDraftArg>): String =
        proccodeFor(
            listOf(ProcedureComponent.Label(name.trim())) + args.map {
                ProcedureComponent.Arg(
                    if (it.boolean) ProcedureArgKind.BOOLEAN else ProcedureArgKind.STRING_NUMBER,
                    it.name,
                )
            }
        )

    /** Creates the definition hat, its prototype shadow and argument reporter shadows. */
    fun add(doc: ScriptDoc, targetIndex: Int, components: List<ProcedureComponent>,
            warp: Boolean, x: Double, y: Double): Procedure? {
        val proccode = proccodeFor(components)
        if (proccode.isBlank()) return null
        val store = doc.store(targetIndex)
        val taken = store.blocks.keys.toMutableSet()
        var serial = taken.size + 1
        fun fresh(prefix: String): String {
            var id: String
            do {
                id = "$prefix$serial"
                serial++
            } while (id in taken)
            taken.add(id)
            return id
        }

        val definitionId = fresh("b")
        val prototypeId = fresh("b")
        var argNumber = 0
        val procArgs = mutableListOf<ProcedureArg>()
        for (component in components) {
            if (component is ProcedureComponent.Arg) {
                argNumber++
                procArgs.add(ProcedureArg(
                    fresh("arg-"),
                    component.name.trim().ifEmpty { "参数$argNumber" },
                    component.kind,
                    if (component.kind == ProcedureArgKind.BOOLEAN) "false" else "",
                ))
            }
        }

        val prototypeInputs = mutableMapOf<String, Any?>()
        for (arg in procArgs) {
            val shadowId = fresh("b")
            store.blocks[shadowId] = mutableMapOf<String, Any?>(
                "opcode" to arg.kind.reporterOpcode,
                "next" to null,
                "parent" to prototypeId,
                "inputs" to mutableMapOf<String, Any?>(),
                "fields" to mutableMapOf<String, Any?>(
                    "VALUE" to mutableListOf<Any?>(arg.name, null),
                ),
                "shadow" to true,
                "topLevel" to false,
            )
            prototypeInputs[arg.id] = mutableListOf<Any?>(1, shadowId)
        }

        val mutation = linkedMapOf<String, Any?>(
            "tagName" to "mutation",
            "children" to emptyList<Any?>(),
            "proccode" to proccode,
            "argumentids" to Json.stringify(procArgs.map { it.id }),
            "argumentnames" to Json.stringify(procArgs.map { it.name }),
            "argumentdefaults" to Json.stringify(procArgs.map { it.default }),
            "warp" to warp.toString(),
        )
        store.blocks[prototypeId] = mutableMapOf<String, Any?>(
            "opcode" to "procedures_prototype",
            "next" to null,
            "parent" to definitionId,
            "inputs" to prototypeInputs,
            "fields" to mutableMapOf<String, Any?>(),
            "shadow" to true,
            "topLevel" to false,
            "mutation" to mutation,
        )
        store.blocks[definitionId] = mutableMapOf<String, Any?>(
            "opcode" to "procedures_definition",
            "next" to null,
            "parent" to null,
            "inputs" to mutableMapOf<String, Any?>(
                "custom_block" to mutableListOf<Any?>(1, prototypeId),
            ),
            "fields" to mutableMapOf<String, Any?>(),
            "shadow" to false,
            "topLevel" to true,
            "x" to x,
            "y" to y,
        )
        return Procedure(proccode, definitionId, procArgs, warp)
    }

    /** Legacy name + appended arguments entry point. */
    fun add(doc: ScriptDoc, targetIndex: Int, name: String, args: List<ProcedureDraftArg>,
            warp: Boolean, x: Double, y: Double): Procedure? {
        val components = listOf(ProcedureComponent.Label(name.trim())) + args.map {
            ProcedureComponent.Arg(
                if (it.boolean) ProcedureArgKind.BOOLEAN else ProcedureArgKind.STRING_NUMBER,
                it.name,
            )
        }
        return add(doc, targetIndex, components, warp, x, y)
    }

    /**
     * The three return-value blocks offered in the custom-block palette. They are
     * terminators (CAP shape) and each carries its own result type; a procedure's return
     * type is inferred from whichever of them its body contains.
     */
    fun returnBlockSpecs(): List<BlockSpec> = listOf(
        BlockSpec("procedures_return_number", "myblocks", Shape.CAP,
            listOf(Part.Label("return"), Part.Input("VALUE", SlotKind.NUMBER, "0")),
            connectsBelow = false, returnKind = ReturnKind.NUMBER, added = true),
        BlockSpec("procedures_return_boolean", "myblocks", Shape.CAP,
            listOf(Part.Label("return"), Part.Input("VALUE", SlotKind.BOOLEAN)),
            connectsBelow = false, returnKind = ReturnKind.BOOLEAN, added = true),
        BlockSpec("procedures_return_string", "myblocks", Shape.CAP,
            listOf(Part.Label("return"), Part.Input("VALUE", SlotKind.TEXT, "")),
            connectsBelow = false, returnKind = ReturnKind.STRING, added = true),
    )

    private val returnBlockByOpcode: Map<String, BlockSpec> by lazy {
        returnBlockSpecs().associateBy { it.opcode }
    }

    private fun outletSlot(kind: ReturnKind): SlotKind =
        if (kind == ReturnKind.BOOLEAN) SlotKind.BOOLEAN else SlotKind.REPORT

    /**
     * Palette entry for a call of [procedure], carrying the mutation the runtime reads.
     * A procedure with a return kind becomes a Returner: its stack block gains a dashed
     * right-side outlet, and a reporter is bound there when the block is created.
     */
    fun callSpec(procedure: Procedure, includeMutation: Boolean = true): BlockSpec {
        val parts = callParts(procedure).toMutableList()
        if (procedure.returnKind != ReturnKind.NONE) {
            parts.add(Part.Input("OUTLET", outletSlot(procedure.returnKind), dashed = true))
        }
        val mutation = if (!includeMutation) null else linkedMapOf<String, Any?>(
            "tagName" to "mutation",
            "children" to emptyList<Any?>(),
            "proccode" to procedure.proccode,
            "argumentids" to Json.stringify(procedure.args.map { it.id }),
            "warp" to procedure.warp.toString(),
        )
        return BlockSpec("procedures_call", "myblocks", Shape.STACK, parts,
            mutation = mutation, returnKind = procedure.returnKind,
            added = procedure.returnKind != ReturnKind.NONE)
    }

    /** Reporter block for one parameter; its label is the parameter's display name. */
    fun argumentSpec(arg: ProcedureArg): BlockSpec =
        BlockSpec(
            arg.kind.reporterOpcode,
            "myblocks",
            arg.kind.shape,
            listOf(Part.Label(arg.name)),
            connectsBelow = false,
        )

    /** The hat's visual: `定义` followed by the prototype shadow's inline block slot. */
    fun definitionSpec(procedure: Procedure): BlockSpec =
        BlockSpec(
            "procedures_definition",
            "myblocks",
            Shape.HAT,
            listOf(
                Part.Label("定义"),
                Part.Input("custom_block", SlotKind.BLOCK),
            ),
        )

    /** The hidden prototype block sitting inside the definition hat. */
    fun prototypeSpec(procedure: Procedure): BlockSpec =
        BlockSpec(
            "procedures_prototype",
            "myblocks",
            Shape.STACK,
            tokenParts(procedure.proccode, procedure.args),
        )

    /**
     * Dynamic spec for a procedure block already in the target's JSON, or null when the
     * opcode is not one of the custom-block family.
     */
    fun specOf(store: BlockStore, id: String, index: Index? = null): BlockSpec? {
        return when (store.opcode(id)) {
            "procedures_definition" -> {
                val procedure = if (index != null) index.byDefinition(id) else procedureOf(store, id)
                if (procedure != null) definitionSpec(procedure)
                else BlockSpec("procedures_definition", "myblocks", Shape.HAT,
                    listOf(
                        Part.Label("定义"),
                        Part.Input("custom_block", SlotKind.BLOCK),
                    ))
            }
            "procedures_prototype" -> prototypeSpecOf(store, id)
            "procedures_call" -> callSpecOf(store, id, index)
            "procedures_return" -> BlockSpec("procedures_return", "myblocks", Shape.CAP,
                listOf(Part.Label("return"), Part.Input("VALUE", SlotKind.REPORT)),
                connectsBelow = false, added = true)
            "procedures_return_number", "procedures_return_boolean",
            "procedures_return_string" -> returnBlockByOpcode[store.opcode(id)]
            "argument_reporter_string_number", "argument_reporter_boolean" -> {
                val boolean = store.opcode(id) == "argument_reporter_boolean"
                val kind = if (boolean) ProcedureArgKind.BOOLEAN else ProcedureArgKind.STRING_NUMBER
                argumentSpec(ProcedureArg("", store.field(id, "VALUE") ?: "", kind))
            }
            "data_variable" -> returnReporterSpec(store, id, index) ?: return null
            else -> null
        }
    }

    /** The reporter a Returner call fills into its outlet, bound to that call's local. */
    private fun returnReporterSpec(store: BlockStore, id: String,
                                   index: Index? = null): BlockSpec? {
        val descriptor = store.fields(id)?.get("VARIABLE") as? List<*> ?: return null
        val fieldId = descriptor.getOrNull(1)?.toString() ?: return null
        if (!fieldId.startsWith("return:")) return null
        val callId = fieldId.substring("return:".length)
        val kind = if (index != null) index.returnKindOfCall(callId)
            else callReturnKind(store, callId)
        val shape = if (kind == ReturnKind.BOOLEAN) Shape.BOOLEAN else Shape.REPORTER
        val name = descriptor.getOrNull(0)?.toString() ?: ""
        // A Returner reporter belongs to the custom-block family, so its fill follows
        // the myblocks pink rather than the orange variable category.
        return BlockSpec("data_variable", "myblocks", shape,
            listOf(Part.Field("VARIABLE", name, FieldKind.VARIABLE, fieldId, dropdown = false)),
            connectsBelow = false, added = true)
    }

    /** The call block a Returner reporter is bound to, or null for an ordinary reporter. */
    fun returnCallId(store: BlockStore, id: String): String? {
        if (store.opcode(id) != "data_variable") return null
        val descriptor = store.fields(id)?.get("VARIABLE") as? List<*> ?: return null
        val fieldId = descriptor.getOrNull(1)?.toString() ?: return null
        if (!fieldId.startsWith("return:")) return null
        return fieldId.substring("return:".length)
    }

    /** True when [id] is a data_variable reporter attached to a Returner call. */
    fun isReturnReporter(store: BlockStore, id: String): Boolean =
        returnCallId(store, id) != null

    /** Return kind of the procedure a call block invokes, or NONE when it is not a call. */
    private fun callReturnKind(store: BlockStore, callId: String): ReturnKind {
        val call = store.block(callId) ?: return ReturnKind.NONE
        if (call["opcode"] != "procedures_call") return ReturnKind.NONE
        val mutation = call["mutation"] as? Map<*, *>
        val proccode = mutation?.get("proccode")?.toString() ?: ""
        return findByProccode(store, proccode)?.returnKind ?: ReturnKind.NONE
    }

    /**
     * Keeps every Returner call block in [store] in sync with its procedure's inferred
     * return kind: a typed procedure gets an outlet reporter; a procedure with no typed
     * return loses the synthetic reporter again. Returns true when the tree changed.
     */
    fun ensureReturnOutlets(store: BlockStore): Boolean {
        var changed = false
        val index = Index(store)
        for (id in store.blocks.keys.toList()) {
            if (store.opcode(id) != "procedures_call") continue
            val kind = index.returnKindOfCall(id)
            val outlet = store.inputBlock(id, "OUTLET")
            if (kind != ReturnKind.NONE && outlet == null) {
                attachReturnReporter(store, id, kind)
                changed = true
            } else if (kind == ReturnKind.NONE && outlet != null &&
                isReturnReporter(store, outlet)) {
                store.inputs(id)?.remove("OUTLET")
                store.blocks.remove(outlet)
                changed = true
            } else if (kind != ReturnKind.NONE && outlet != null &&
                returnCallId(store, outlet) != null && returnCallId(store, outlet) != id) {
                // Reassembled under a different call: infer the binding from this call's
                // context and give it a context-derived, non-colliding display name.
                val bound = returnCallId(store, outlet)
                if (bound != null) rebindReturnReporter(store, outlet, id, kind)
                changed = true
            } else if (kind != ReturnKind.NONE && outlet != null &&
                returnCallId(store, outlet) == id &&
                store.field(outlet, "VARIABLE").isNullOrBlank()) {
                renameReturnReporter(store, outlet, nextReturnName(store, outlet, id, kind))
                changed = true
            }
        }
        return changed
    }

    /** Rewrites the reporter's binding to [callId] and names it from the method context. */
    private fun rebindReturnReporter(store: BlockStore, reporterId: String, callId: String,
                                     kind: ReturnKind) {
        val display = nextReturnName(store, reporterId, callId, kind)
        val fields = store.fields(reporterId) ?: return
        val current = fields["VARIABLE"]
        if (current is MutableList<*>) {
            @Suppress("UNCHECKED_CAST")
            val descriptor = current as MutableList<Any?>
            descriptor[0] = display
            descriptor[1] = "return:$callId"
        } else {
            fields["VARIABLE"] = mutableListOf<Any?>(display, "return:$callId")
        }
    }

    /** Changes only the visible name of a Returner reporter, keeping its bound local id. */
    fun renameReturnReporter(store: BlockStore, reporterId: String, displayName: String) {
        if (!isReturnReporter(store, reporterId)) return
        val fields = store.fields(reporterId) ?: return
        val current = fields["VARIABLE"]
        if (current is MutableList<*>) {
            @Suppress("UNCHECKED_CAST")
            (current as MutableList<Any?>)[0] = displayName
        }
    }

    /** Short default name: R1 for Number, B1 for Boolean, S1 for String; next index if taken. */
    private fun nextReturnName(store: BlockStore, reportedId: String?, callId: String,
                               kind: ReturnKind = callReturnKind(store, callId)): String {
        val prefix = when (kind) {
            ReturnKind.NUMBER -> "R"
            ReturnKind.BOOLEAN -> "B"
            ReturnKind.STRING -> "S"
            ReturnKind.NONE -> "R"
        }
        val taken = HashSet<String>()
        for ((id, raw) in store.blocks) {
            if (id == reportedId) continue
            val block = raw as? Map<*, *> ?: continue
            if (block["opcode"] != "data_variable") continue
            val descriptor = block["fields"].let { fields ->
                (fields as? Map<*, *>)?.get("VARIABLE") as? List<*>
            } ?: continue
            val fieldId = descriptor.getOrNull(1)?.toString() ?: continue
            if (!fieldId.startsWith("return:")) continue
            if (fieldId.substring("return:".length) == callId) continue
            descriptor.getOrNull(0)?.toString()?.let(taken::add)
        }
        var n = 1
        while (taken.contains("$prefix$n")) n++
        return "$prefix$n"
    }

    /**
     * Inserts the reporter bound to [callId] into its dashed OUTLET. Its field id carries
     * the call block id; the compiler resolves it as that method's return local.
     */
    fun attachReturnReporter(store: BlockStore, callId: String, kind: ReturnKind): String? {
        if (kind == ReturnKind.NONE) return null
        val display = nextReturnName(store, null, callId, kind)
        val reporterId = store.newId("b")
        store.blocks[reporterId] = mutableMapOf<String, Any?>(
            "opcode" to "data_variable",
            "next" to null,
            "parent" to null,
            "inputs" to mutableMapOf<String, Any?>(),
            "fields" to mutableMapOf<String, Any?>(
                "VARIABLE" to mutableListOf<Any?>(display, "return:$callId"),
            ),
            "shadow" to false,
            "topLevel" to false,
        )
        store.attachToInput(callId, "OUTLET", outletSlot(kind), reporterId)
        return reporterId
    }

    /** Copies a shadow argument reporter out as an ordinary top-level reporter block. */
    fun copyArgumentReporter(store: BlockStore, doc: ScriptDoc, targetIndex: Int,
                             shadowId: String, x: Double, y: Double): String? {
        if (!isArgumentReporter(store, shadowId)) return null
        val kind = if (store.opcode(shadowId) == ProcedureArgKind.BOOLEAN.reporterOpcode)
            ProcedureArgKind.BOOLEAN else ProcedureArgKind.STRING_NUMBER
        val name = store.field(shadowId, "VALUE") ?: ""
        return BlockFactory.create(
            store, argumentSpec(ProcedureArg("", name, kind)),
            doc, targetIndex, x, y,
        )
    }

    private fun callSpecOf(store: BlockStore, id: String,
                           index: Index? = null): BlockSpec {
        val block = store.block(id) ?: return BlockSpec(
            "procedures_call", "myblocks", Shape.STACK, emptyList())
        val mutation = block["mutation"] as? Map<*, *>
        val proccode = mutation?.get("proccode")?.toString() ?: ""
        val definition = if (index != null) index.byProccode(proccode)
            else findByProccode(store, proccode)
        val callIds = stringList(mutation?.get("argumentids"))
        val tokens = tokens(proccode)
        val args = if (definition != null && callIds == definition.args.map { it.id }) {
            definition.args
        } else {
            val count = maxOf(tokens.size, callIds.size, definition?.args?.size ?: 0)
            (0 until count).map { i ->
                val known = definition?.args?.getOrNull(i)
                val kind = when (tokens.getOrNull(i)) {
                    ProcedureArgKind.BOOLEAN.token -> ProcedureArgKind.BOOLEAN
                    ProcedureArgKind.STRING_NUMBER.token -> ProcedureArgKind.STRING_NUMBER
                    else -> known?.kind ?: ProcedureArgKind.STRING_NUMBER
                }
                ProcedureArg(
                    id = callIds.getOrNull(i) ?: known?.id ?: "arg-${i + 1}",
                    name = known?.name ?: "参数${i + 1}",
                    kind = kind,
                    default = known?.default ?: "",
                )
            }
        }
        val procedure = Procedure(proccode, definition?.definitionId ?: "", args,
            parseWarp(mutation?.get("warp")), definition?.returnKind ?: ReturnKind.NONE)
        return callSpec(procedure, includeMutation = false)
    }

    private fun prototypeSpecOf(store: BlockStore, prototypeId: String): BlockSpec {
        val block = store.block(prototypeId)
        val mutation = block?.get("mutation") as? Map<*, *>
        val procedure = mutation?.let {
            procedureFromMutation(prototypeId, it, store.parent(prototypeId) ?: "")
        } ?: Procedure("", "", emptyList(), false)
        return prototypeSpec(procedure)
    }

    private fun procedureOf(store: BlockStore, definitionId: String): Procedure? {
        val prototypeId = store.inputBlock(definitionId, "custom_block") ?: return null
        val prototype = store.block(prototypeId) ?: return null
        val mutation = prototype["mutation"] as? Map<*, *> ?: return null
        val base = procedureFromMutation(prototypeId, mutation, definitionId) ?: return null
        return base.copy(returnKind = scanReturnKind(store, definitionId))
    }

    /**
     * Infers a procedure's return kind from the typed return blocks reachable through its
     * definition body. The compiler has the same rule in {@code Blocks.getProcedureReturnInfo};
     * a body mixing kinds is rejected there.
     */
    private fun scanReturnKind(store: BlockStore, definitionId: String): ReturnKind {
        val definition = store.block(definitionId) ?: return ReturnKind.NONE
        var kind = ReturnKind.NONE
        val seen = HashSet<String>()
        fun visit(id: String?) {
            if (id == null || !seen.add(id)) return
            val block = store.block(id) ?: return
            val found = when (block["opcode"]) {
                "procedures_return_number" -> ReturnKind.NUMBER
                "procedures_return_boolean" -> ReturnKind.BOOLEAN
                "procedures_return_string" -> ReturnKind.STRING
                else -> ReturnKind.NONE
            }
            if (kind == ReturnKind.NONE && found != ReturnKind.NONE) kind = found
            (block["next"] as? String)?.let(::visit)
            val inputs = block["inputs"] as? Map<*, *> ?: return
            fun scanDescriptor(raw: Any?) {
                val descriptor = raw as? List<*> ?: return
                when ((descriptor.getOrNull(0) as? Number)?.toInt()) {
                    1, 2 -> (descriptor.getOrNull(1) as? String)?.let(::visit)
                    3 -> {
                        (descriptor.getOrNull(1) as? String)?.let(::visit)
                        (descriptor.getOrNull(2) as? String)?.let(::visit)
                    }
                }
            }
            for (raw in inputs.values) scanDescriptor(raw)
        }
        visit(definition["next"] as? String)
        return kind
    }

    private fun procedureFromMutation(prototypeId: String, mutation: Map<*, *>,
                                      definitionId: String): Procedure? {
        val proccode = mutation["proccode"]?.toString() ?: return null
        if (proccode.isEmpty()) return null
        val ids = stringList(mutation["argumentids"])
        val names = stringList(mutation["argumentnames"])
        val defaults = stringList(mutation["argumentdefaults"])
        val tokens = tokens(proccode)
        val count = maxOf(tokens.size, ids.size, names.size)
        val args = (0 until count).map { i ->
            val kind = when (tokens.getOrNull(i)) {
                ProcedureArgKind.BOOLEAN.token -> ProcedureArgKind.BOOLEAN
                ProcedureArgKind.STRING_NUMBER.token -> ProcedureArgKind.STRING_NUMBER
                else -> ProcedureArgKind.STRING_NUMBER
            }
            ProcedureArg(
                id = ids.getOrNull(i) ?: "arg-${i + 1}",
                name = names.getOrNull(i)?.takeIf { it.isNotEmpty() }
                    ?: kind.defaultDisplayName,
                kind = kind,
                default = defaults.getOrNull(i) ?: if (kind == ProcedureArgKind.BOOLEAN) "false" else "",
            )
        }
        return Procedure(proccode, definitionId, args, parseWarp(mutation["warp"]))
    }

    private fun findByProccode(store: BlockStore, proccode: String): Procedure? {
        if (proccode.isEmpty()) return null
        for ((id, raw) in store.blocks) {
            val block = raw as? Map<*, *> ?: continue
            if (block["opcode"] != "procedures_definition") continue
            val procedure = procedureOf(store, id)
            if (procedure?.proccode == proccode) return procedure
        }
        return null
    }

    private fun callParts(procedure: Procedure): List<Part> =
        tokenParts(procedure.proccode, procedure.args)

    /**
     * Splits a proccode into labels and value inputs the way createAllInputs_ does: every
     * unescaped `%s` / `%n` / `%b` becomes an argument input, labels are trimmed, `\%` is a
     * literal percent.
     */
    private fun tokenParts(proccode: String, args: List<ProcedureArg>): List<Part> {
        val parts = mutableListOf<Part>()
        val text = StringBuilder()
        var argIndex = 0
        fun flush() {
            val label = text.toString().trim()
            if (label.isNotEmpty()) parts.add(Part.Label(label))
            text.setLength(0)
        }
        var i = 0
        while (i < proccode.length) {
            if (proccode[i] == '\\' && i + 1 < proccode.length) {
                text.append(proccode[i + 1])
                i += 2
                continue
            }
            val token = if (i + 1 < proccode.length) proccode.substring(i, i + 2) else ""
            val kind = when (token) {
                ProcedureArgKind.BOOLEAN.token -> ProcedureArgKind.BOOLEAN
                ProcedureArgKind.STRING_NUMBER.token -> ProcedureArgKind.STRING_NUMBER
                "%n" -> ProcedureArgKind.STRING_NUMBER
                else -> null
            }
            if (kind != null) {
                flush()
                val arg = args.getOrNull(argIndex++)
                if (arg != null) {
                    if (arg.kind == ProcedureArgKind.BOOLEAN) {
                        parts.add(Part.Input(arg.id, SlotKind.BOOLEAN))
                    } else {
                        parts.add(Part.Input(arg.id, SlotKind.TEXT, arg.default))
                    }
                }
                i += 2
            } else {
                text.append(proccode[i])
                i++
            }
        }
        flush()
        return parts
    }

    private fun tokens(proccode: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i + 1 < proccode.length) {
            if (proccode[i] == '\\' && i + 1 < proccode.length) {
                i += 2
                continue
            }
            val token = proccode.substring(i, i + 2)
            if (token == ProcedureArgKind.STRING_NUMBER.token ||
                token == ProcedureArgKind.BOOLEAN.token || token == "%n") {
                out.add(token)
                i += 2
            } else {
                i++
            }
        }
        return out
    }

    private fun stringList(raw: Any?): List<String> = when (raw) {
        is List<*> -> raw.map { it?.toString() ?: "" }
        is String -> {
            val text = raw.trim()
            if (text.isEmpty()) emptyList()
            else try {
                val wrapped = Json.parseObject("{\"value\":$text}")["value"]
                (wrapped as? List<*>)?.map { it?.toString() ?: "" } ?: emptyList()
            } catch (_: IllegalArgumentException) {
                emptyList()
            }
        }
        else -> emptyList()
    }

    private fun parseWarp(raw: Any?): Boolean = when (raw) {
        is Boolean -> raw
        is String -> raw.trim().equals("true", ignoreCase = true)
        else -> false
    }
}

