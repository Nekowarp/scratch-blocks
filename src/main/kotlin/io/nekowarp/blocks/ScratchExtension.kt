package io.nekowarp.blocks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.nekowarp.vm.ExtensionArgs
import io.nekowarp.vm.ExtensionField
import io.nekowarp.vm.ExtensionResolver
import io.nekowarp.vm.JavaScratch
import io.nekowarp.vm.ScratchSprite
import io.nekowarp.vm.ScratchVM
import io.nekowarp.vm.VmExtension
import java.util.function.Supplier
import java.util.function.UnaryOperator

/** One option of an extension menu; [value] is stored and passed to the handler. */
data class ExtensionMenuOption @JvmOverloads constructor(
    val value: String,
    val text: String = value,
)

/** Dynamic menu provider; receives the editing target id ("target-0", ...). */
fun interface ExtensionMenuProvider {
    fun items(targetId: String): List<ExtensionMenuOption>
}

/** One list visible from the editing target, supplied to context-aware extension menus. */
data class ExtensionListChoice(val name: String, val id: String)

/**
 * Editor-side context for a dynamic menu. [lists] are the project's own and global lists
 * in the order Scratch shows them, letting extensions such as JSON populate a list picker.
 */
data class ExtensionMenuContext(
    val targetId: String,
    val lists: List<ExtensionListChoice> = emptyList(),
    /** Scalar variables local to the editing target (id is the Scratch variable id). */
    val localVariables: List<ExtensionListChoice> = emptyList(),
    /** Project broadcasts as (name, id); menu values are normally the name. */
    val broadcasts: List<ExtensionListChoice> = emptyList(),
    /** Original sprite target names in project order (stage excluded). */
    val sprites: List<ExtensionListChoice> = emptyList(),
    /** Editing target's display name. */
    val targetName: String = "",
)

/** Dynamic menu provider that also sees editor state (project list names and ids). */
fun interface ExtensionContextMenuProvider {
    fun items(context: ExtensionMenuContext): List<ExtensionMenuOption>
}

/** Handler of one extension block: receives evaluated arguments, returns Value-compatible raw value. */
fun interface ExtensionHandler {
    fun call(args: ExtensionArgs): Any?
}

/** Fluent menu declaration owned by a [ScratchExtension]. */
class ExtensionMenuBuilder internal constructor(private val menu: ExtensionMenu) {
    fun acceptReporters(): ExtensionMenuBuilder {
        menu.acceptReporters = true
        return this
    }

    fun items(vararg values: String): ExtensionMenuBuilder {
        menu.staticItems = values.map { ExtensionMenuOption(it, it) }
        menu.provider = null
        return this
    }

    fun items(options: List<ExtensionMenuOption>): ExtensionMenuBuilder {
        menu.staticItems = options.toList()
        menu.provider = null
        return this
    }

    fun provider(provider: ExtensionMenuProvider): ExtensionMenuBuilder {
        menu.provider = provider
        menu.contextProvider = null
        menu.staticItems = null
        return this
    }

    /** Context-aware dynamic menu supplied by the editor (project lists, variables, ...). */
    fun contextProvider(provider: ExtensionContextMenuProvider): ExtensionMenuBuilder {
        menu.contextProvider = provider
        menu.provider = null
        menu.staticItems = null
        return this
    }
}

internal class ExtensionMenu(val name: String) {
    var acceptReporters = false
    var staticItems: List<ExtensionMenuOption>? = null
    var provider: ExtensionMenuProvider? = null
    var contextProvider: ExtensionContextMenuProvider? = null

    fun firstValue(): String =
        staticItems?.firstOrNull()?.value
            ?: provider?.items("target-0")?.firstOrNull()?.value
            ?: contextProvider?.items(ExtensionMenuContext("target-0"))?.firstOrNull()?.value
            ?: ""

    fun items(context: ExtensionMenuContext): List<ExtensionMenuOption> =
        staticItems ?: provider?.items(context.targetId)
            ?: contextProvider?.items(context) ?: emptyList()
}

internal enum class ExtensionArgKind { NUMBER, STRING, BOOLEAN, MENU, ICON, COLOR, ANY }

internal data class ExtensionArgDef(
    val name: String,
    val kind: ExtensionArgKind,
    val default: String = "",
    val menuName: String? = null,
)

/**
 * Fluent description of one extension block. Java extensions call the `arg*` methods,
 * then [handler] and optional flags, in any order before registration finalizes them.
 */
class ExtensionBlockBuilder internal constructor(
    private val extensionId: String,
    private val localOpcode: String,
    private val shape: Shape,
    private val text: String,
    private val paletteEntry: PaletteEntry.Block,
) {
    internal val args = ArrayList<ExtensionArgDef>()
    internal var handler: ExtensionHandler? = null
    internal var terminal = false
    internal var disableMonitor = false
    internal var allowDropAnywhere = false
    internal var edgeActivated = true

    @JvmOverloads
    fun argNumber(name: String, defaultValue: String = "0"): ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.NUMBER, defaultValue))
        return this
    }

    fun argNumber(name: String, defaultValue: Double): ExtensionBlockBuilder =
        argNumber(name, formatNumber(defaultValue))

    @JvmOverloads
    fun argString(name: String, defaultValue: String = ""): ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.STRING, defaultValue))
        return this
    }

    /**
     * Upstream {@code type: null}: a shadowless square input that accepts any reporter.
     * No literal text field is offered, matching Scratch's empty value slot.
     */
    fun argAny(name: String): ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.ANY))
        return this
    }

    fun argBoolean(name: String): ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.BOOLEAN))
        return this
    }

    @JvmOverloads
    fun argMenu(name: String, menuName: String, defaultValue: String? = null):
            ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.MENU, defaultValue ?: "", menuName))
        return this
    }

    /** A fixed inline icon argument (upstream {@code Scratch.ArgumentType.IMAGE}). */
    fun argIcon(name: String, asset: String): ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.ICON, asset))
        return this
    }

    /** A Scratch colour picker input (upstream {@code Scratch.ArgumentType.COLOR}). */
    @JvmOverloads
    fun argColor(name: String, defaultValue: String = "#ff0000"): ExtensionBlockBuilder {
        args.add(ExtensionArgDef(name, ExtensionArgKind.COLOR, defaultValue))
        return this
    }

    fun handler(handler: ExtensionHandler): ExtensionBlockBuilder {
        this.handler = handler
        return this
    }

    fun terminal(): ExtensionBlockBuilder {
        terminal = true
        return this
    }

    fun disableMonitor(): ExtensionBlockBuilder {
        disableMonitor = true
        return this
    }

    fun allowDropAnywhere(): ExtensionBlockBuilder {
        allowDropAnywhere = true
        return this
    }

    /** Upstream {@code isEdgeActivated}: a HAT without this defaults to edge-triggered. */
    fun edgeActivated(enabled: Boolean): ExtensionBlockBuilder {
        edgeActivated = enabled
        return this
    }

    /** Upstream {@code filter: [TargetType.STAGE]}: palette entry only on the stage. */
    fun stageOnly(): ExtensionBlockBuilder {
        paletteEntry.filter = PaletteTargetFilter.STAGE
        return this
    }

    /** Upstream {@code filter: [TargetType.SPRITE]}: palette entry only on sprites. */
    fun spriteOnly(): ExtensionBlockBuilder {
        paletteEntry.filter = PaletteTargetFilter.SPRITE
        return this
    }

    /** Upstream {@code hideFromPalette: true}: block remains callable but is not listed. */
    fun hideFromPalette(): ExtensionBlockBuilder {
        paletteEntry.paletteHidden = true
        return this
    }

    /**
     * Moves this block after [opcode] in the built-in palette section [category]. The block
     * also paints with that section's colours, so it sits in the built-in group as one of
     * its own; [BlockSpec.extensionId] still carries the extension badge and tooltip.
     */
    fun insertAfter(category: String, opcode: String): ExtensionBlockBuilder {
        paletteEntry.placeAfter(category, opcode)
        return this
    }

    /** Appends this block after [category]'s existing entries, adopting their colours too. */
    fun appendTo(category: String): ExtensionBlockBuilder {
        paletteEntry.placeAtEnd(category)
        return this
    }

    internal fun build(menus: Map<String, ExtensionMenu>): BlockSpec {
        val opcode = "${extensionId}_$localOpcode"
        val parts = buildParts(menus)
        val builtShape = if (shape == Shape.STACK && terminal) Shape.CAP else shape
        return BlockSpec(
            opcode = opcode,
            // A block placed in a built-in section wears that section's colours; without a
            // placement it keeps the extension's own category colour.
            category = paletteEntry.targetCategory ?: extensionId,
            shape = builtShape,
            parts = parts,
            extensionId = extensionId,
        )
    }

    fun argumentNames(): List<String> = args.map { it.name }

    fun blockType(): String = when (shape) {
        Shape.REPORTER -> "reporter"
        Shape.BOOLEAN -> "Boolean"
        Shape.HAT -> "hat"
        else -> "command"
    }

    private fun buildParts(menus: Map<String, ExtensionMenu>): List<Part> {
        val byName = args.associateBy { it.name }
        val parts = ArrayList<Part>()
        val pattern = Regex("\\[([^\\]]+)]")
        var cursor = 0
        for (match in pattern.findAll(text)) {
            if (match.range.first > cursor) {
                parts.add(Part.Label(text.substring(cursor, match.range.first)))
            }
            val name = match.groupValues[1]
            val arg = byName[name]
            if (arg == null) {
                parts.add(Part.Label(match.value))
            } else {
                parts.add(partFor(arg, menus))
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            parts.add(Part.Label(text.substring(cursor)))
        }
        if (parts.isEmpty()) {
            parts.add(Part.Label(text))
        }
        return parts
    }

    private fun partFor(arg: ExtensionArgDef, menus: Map<String, ExtensionMenu>): Part =
        when (arg.kind) {
            ExtensionArgKind.NUMBER ->
                Part.Input(arg.name, SlotKind.NUMBER, default = arg.default)
            ExtensionArgKind.STRING ->
                Part.Input(arg.name, SlotKind.TEXT, default = arg.default)
            ExtensionArgKind.ANY ->
                Part.Input(arg.name, SlotKind.REPORT, default = arg.default)
            ExtensionArgKind.BOOLEAN ->
                Part.Input(arg.name, SlotKind.BOOLEAN)
            ExtensionArgKind.ICON -> Part.Icon(arg.default)
            ExtensionArgKind.COLOR -> Part.Input(
                arg.name,
                SlotKind.MENU,
                default = arg.default,
                menu = MenuDef(
                    shadowOpcode = "colour_picker",
                    field = "COLOUR",
                    from = MenuSource.LITERAL,
                    default = arg.default,
                    fieldKind = FieldKind.MENU,
                ),
            )
            ExtensionArgKind.MENU -> {
                val menuName = arg.menuName
                    ?: throw IllegalArgumentException(
                        "extension $extensionId: menu argument ${arg.name} has no menu")
                val menu = menus[menuName]
                    ?: throw IllegalArgumentException(
                        "extension $extensionId: menu '$menuName' is not declared")
                val default = arg.default.ifEmpty { menu.firstValue() }
                if (menu.acceptReporters) {
                    Part.Input(
                        arg.name,
                        SlotKind.MENU,
                        default = default,
                        menu = MenuDef(
                            shadowOpcode = "${extensionId}_menu_$menuName",
                            field = menuName,
                            from = MenuSource.LITERAL,
                            default = default,
                            fieldKind = FieldKind.MENU,
                            extensionMenu = menuName,
                        ),
                    )
                } else {
                    Part.Field(
                        arg.name,
                        default = default,
                        kind = FieldKind.MENU,
                        extensionMenu = menuName,
                    )
                }
            }
        }

    private fun formatNumber(value: Double): String {
        if (value.isFinite() && value == Math.rint(value)
            && Math.abs(value) < 1e15) {
            return value.toLong().toString()
        }
        return value.toString()
    }
}

/**
 * Handle of a built-in block adopted into an extension's palette section. It offers the same
 * palette placement/filter methods as a block the extension declares itself, without replacing
 * the block's compiler spec or handler.
 */
class ExtensionAdoptedBlockBuilder internal constructor(
    private val entry: PaletteEntry.Block,
) {
    fun stageOnly(): ExtensionAdoptedBlockBuilder {
        entry.filter = PaletteTargetFilter.STAGE
        return this
    }

    fun spriteOnly(): ExtensionAdoptedBlockBuilder {
        entry.filter = PaletteTargetFilter.SPRITE
        return this
    }

    fun hideFromPalette(): ExtensionAdoptedBlockBuilder {
        entry.paletteHidden = true
        return this
    }

    fun insertAfter(category: String, opcode: String): ExtensionAdoptedBlockBuilder {
        entry.placeAfter(category, opcode)
        return this
    }

    fun appendTo(category: String): ExtensionAdoptedBlockBuilder {
        entry.placeAtEnd(category)
        return this
    }
}

/** Filter methods shared by separator / label controls. */
class ExtensionPaletteControlBuilder internal constructor(
    private val entry: PaletteEntry,
) {
    fun stageOnly(): ExtensionPaletteControlBuilder {
        setFilter(PaletteTargetFilter.STAGE)
        return this
    }

    fun spriteOnly(): ExtensionPaletteControlBuilder {
        setFilter(PaletteTargetFilter.SPRITE)
        return this
    }

    /** Inserts this separator/label/button after [opcode] in built-in section [category]. */
    fun insertAfter(category: String, opcode: String): ExtensionPaletteControlBuilder {
        entry.placeAfter(category, opcode)
        return this
    }

    fun appendTo(category: String): ExtensionPaletteControlBuilder {
        entry.placeAtEnd(category)
        return this
    }

    private fun setFilter(filter: PaletteTargetFilter) {
        when (entry) {
            is PaletteEntry.Separator -> entry.filter = filter
            is PaletteEntry.Label -> entry.filter = filter
            is PaletteEntry.Button -> entry.filter = filter
            is PaletteEntry.Block -> entry.filter = filter
        }
    }
}

/** An extension-defined button; the UI invokes [handler] when the row is clicked. */
class ExtensionButtonBuilder internal constructor(
    private val entry: PaletteEntry.Button,
    private val handlers: MutableMap<String, Runnable>,
) {
    fun handler(handler: Runnable): ExtensionButtonBuilder {
        handlers[entry.id] = handler
        return this
    }

    fun stageOnly(): ExtensionButtonBuilder {
        entry.filter = PaletteTargetFilter.STAGE
        return this
    }

    fun spriteOnly(): ExtensionButtonBuilder {
        entry.filter = PaletteTargetFilter.SPRITE
        return this
    }

    /** Inserts this button after [opcode] in built-in section [category]. */
    fun insertAfter(category: String, opcode: String): ExtensionButtonBuilder {
        entry.placeAfter(category, opcode)
        return this
    }

    fun appendTo(category: String): ExtensionButtonBuilder {
        entry.placeAtEnd(category)
        return this
    }
}

/**
 * Base class of one dynamically loadable extension.
 *
 * <p>A Java extension subclasses this, declares menus and blocks through the protected fluent
 * methods, optionally chooses a [PaletteLayout] (default: its own category), and is registered
 * in [Extensions]. Blocks compile into direct JVM calls, so extension execution does not leave
 * the compiled script method or fall back to an interpreter.
 */
abstract class ScratchExtension @JvmOverloads constructor(
    val id: String,
    val displayName: String,
    val color1: Int,
    val color2: Int,
    val color3: Int = color1,
) : VmExtension {
    private val builders = ArrayList<ExtensionBlockBuilder>()
    private val menus = LinkedHashMap<String, ExtensionMenu>()
    private val paletteEntries = ArrayList<PaletteEntry>()
    private val buttonHandlers = LinkedHashMap<String, Runnable>()
    private val fields = LinkedHashMap<String, ExtensionField<*>>()
    private var customLayout: PaletteLayout? = null
    private var themeCategory: String? = null
    private var paletteInsertAfter: String? = null
    private var paletteCategoryAfter: String? = null

    /** Optional extension metadata shown in the extension picker. */
    open fun description(): String = ""

    open fun author(): String = ""

    /** Classpath / jar resource path of the 16:9 preview poster, or null for a generated tile. */
    open fun posterResource(): String? = null

    /** Classpath / jar resource path of the palette-category SVG icon, or null for a bubble. */
    open fun iconResource(): String? = null

    /** Reads a resource packaged inside this extension's jar (or its classpath). */
    fun resourceBytes(path: String): ByteArray? {
        val absolute = if (path.startsWith("/")) path else "/$path"
        return javaClass.getResourceAsStream(absolute)?.use { it.readBytes() }
    }

    /**
     * Makes this extension borrow a built-in palette category's colours (for example
     * "operators"), so its blocks follow that category in every theme. Without this call an
     * extension uses its declared [color1]/[color2]/[color3] mapped by the active block theme.
     */
    protected fun useThemeCategory(category: String) {
        themeCategory = category
    }

    fun themeCategory(): String? = themeCategory

    /**
     * Appends this extension's declared palette entries after the existing blocks of
     * [category] instead of exposing its own palette category. Separators, labels, buttons
     * and target filters move with the blocks, in declaration order.
     */
    protected fun insertPaletteAfter(category: String) {
        require(category.isNotEmpty()) { "palette category must not be empty" }
        paletteInsertAfter = category
    }

    fun paletteInsertAfter(): String? = paletteInsertAfter

    /**
     * Keeps this extension's own palette category/label and places that section directly
     * after [category] in the palette's category order (its tab moves with it).
     */
    protected fun insertPaletteCategoryAfter(category: String) {
        require(category.isNotEmpty()) { "palette category must not be empty" }
        paletteCategoryAfter = category
    }

    fun paletteCategoryAfter(): String? = paletteCategoryAfter

    fun declaredPaletteEntries(): List<PaletteEntry> = paletteEntries.toList()

    /**
     * Registers a typed per-instance field on [owner] objects. The field value is stored on
     * each instance; clones copy it through [copy].
     */
    protected fun <T> registerField(
        owner: Class<out JavaScratch>,
        name: String,
        initial: Supplier<T>,
        copy: UnaryOperator<T>,
    ): ExtensionField<T> {
        require(name.isNotEmpty()) { "extension field name must not be empty" }
        check(!fields.containsKey(name)) { "extension $id declares field twice: $name" }
        val field = ExtensionField.registerLazy(id, name, owner, initial, copy)
        fields[name] = field
        return field
    }

    /** Registers an immutable per-instance field with a fixed initial value. */
    protected fun <T> registerField(
        owner: Class<out JavaScratch>,
        name: String,
        initialValue: T,
    ): ExtensionField<T> = registerField(owner, name, Supplier { initialValue }, UnaryOperator { it })

    /** Registers a typed field on every sprite instance (and its clones). */
    protected fun <T> registerSpriteField(
        name: String,
        initial: Supplier<T>,
        copy: UnaryOperator<T>,
    ): ExtensionField<T> = registerField(ScratchSprite::class.java, name, initial, copy)

    /** Registers an immutable sprite field with a fixed initial value. */
    protected fun <T> registerSpriteField(
        name: String,
        initialValue: T,
    ): ExtensionField<T> = registerField(ScratchSprite::class.java, name, initialValue)

    private var completed = false
    private var builtSpecs: List<BlockSpec> = emptyList()
    private var specsByOpcode: Map<String, BlockSpec> = emptyMap()
    private var typesByOpcode: Map<String, String> = emptyMap()
    private var edgeByOpcode: Map<String, Boolean> = emptyMap()
    private var predicateByOpcode: Map<String, Boolean> = emptyMap()
    private var argsByOpcode: Map<String, Array<String>> = emptyMap()
    private var handlersByOpcode: Map<String, ExtensionHandler> = emptyMap()

    init {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() }) {
            "extension id must be alphanumeric: $id"
        }
        require(id.none { it == '_' }) { "extension id cannot contain underscore: $id" }
    }

    /** Replaces the default own-category layout with explicit sections/insertions. */
    protected fun setPaletteLayout(layout: PaletteLayout) {
        this.customLayout = layout
    }

    fun paletteLayout(): PaletteLayout = customLayout ?: PaletteLayout(listOf(
        PaletteLayout.Section(id, displayName, entries = paletteEntries.toList())))

    fun showsOwnSection(): Boolean =
        paletteInsertAfter == null && paletteLayout().sections.any { it.category == id }

    protected fun menu(name: String): ExtensionMenuBuilder {
        val menu = ExtensionMenu(name)
        menus[name] = menu
        return ExtensionMenuBuilder(menu)
    }

    protected fun reporter(localOpcode: String, text: String): ExtensionBlockBuilder =
        addBlock(localOpcode, Shape.REPORTER, text)

    protected fun booleanBlock(localOpcode: String, text: String): ExtensionBlockBuilder =
        addBlock(localOpcode, Shape.BOOLEAN, text)

    protected fun command(localOpcode: String, text: String): ExtensionBlockBuilder =
        addBlock(localOpcode, Shape.STACK, text)

    /** Declares an extension HAT. Edge-activated by default; use [edgeActivated] to flip. */
    protected fun hat(localOpcode: String, text: String): ExtensionBlockBuilder =
        addBlock(localOpcode, Shape.HAT, text)

    /**
     * Claims a built-in core block into this extension's own palette section. The block keeps
     * its original spec/colour/compiler lowering, is removed from its original category while
     * this extension is loaded, and participates in palette order like a declared block.
     */
    protected fun adoptBlock(opcode: String): ExtensionAdoptedBlockBuilder {
        require(Palette.specs.any { it.opcode == opcode }) {
            "cannot adopt non-core palette block: $opcode"
        }
        require(paletteEntries.none {
            it is PaletteEntry.Block && it.adopted && it.opcode == opcode
        }) { "extension $id adopts block twice: $opcode" }
        val entry = PaletteEntry.Block(opcode, adopted = true)
        paletteEntries.add(entry)
        return ExtensionAdoptedBlockBuilder(entry)
    }

    protected fun adoptBlocks(vararg opcodes: String): List<ExtensionAdoptedBlockBuilder> =
        opcodes.map { adoptBlock(it) }

    /** Upstream block-list entry {@code "---"}: a horizontal gap between palette groups. */
    protected fun separator(): ExtensionPaletteControlBuilder {
        val entry = PaletteEntry.Separator()
        paletteEntries.add(entry)
        return ExtensionPaletteControlBuilder(entry)
    }

    /** Upstream block-list entry {@code blockType: LABEL}: static palette text. */
    protected fun label(text: String): ExtensionPaletteControlBuilder {
        val entry = PaletteEntry.Label(text)
        paletteEntries.add(entry)
        return ExtensionPaletteControlBuilder(entry)
    }

    /** Upstream block-list entry {@code blockType: BUTTON}: an interactive palette button. */
    protected fun button(localName: String, text: String): ExtensionButtonBuilder {
        val entry = PaletteEntry.Button(localName, text)
        paletteEntries.add(entry)
        return ExtensionButtonBuilder(entry, buttonHandlers)
    }

    private fun addBlock(localOpcode: String, shape: Shape, text: String):
            ExtensionBlockBuilder {
        val entry = PaletteEntry.Block("${id}_$localOpcode")
        val builder = ExtensionBlockBuilder(id, localOpcode, shape, text, entry)
        builders.add(builder)
        paletteEntries.add(entry)
        return builder
    }

    fun complete() {
        if (completed) return
        val specs = ArrayList<BlockSpec>()
        val byOpcode = LinkedHashMap<String, BlockSpec>()
        val types = LinkedHashMap<String, String>()
        val edges = LinkedHashMap<String, Boolean>()
        val predicates = LinkedHashMap<String, Boolean>()
        val args = LinkedHashMap<String, Array<String>>()
        val handlers = LinkedHashMap<String, ExtensionHandler>()
        for (builder in builders) {
            val spec = builder.build(menus)
            check(spec.opcode !in byOpcode) {
                "extension $id declares block twice: ${spec.opcode}"
            }
            specs.add(spec)
            byOpcode[spec.opcode] = spec
            types[spec.opcode] = builder.blockType()
            edges[spec.opcode] = builder.edgeActivated
            predicates[spec.opcode] = builder.blockType() == "hat"
                && !builder.edgeActivated && builder.handler != null
            args[spec.opcode] = builder.argumentNames().toTypedArray()
            handlers[spec.opcode] = builder.handler ?: ExtensionHandler { null }
        }
        builtSpecs = specs
        specsByOpcode = byOpcode
        typesByOpcode = types
        edgeByOpcode = edges
        predicateByOpcode = predicates
        argsByOpcode = args
        handlersByOpcode = handlers
        completed = true
    }

    fun specs(): List<BlockSpec> {
        complete()
        return builtSpecs
    }

    fun spec(fullOpcode: String): BlockSpec? {
        complete()
        return specsByOpcode[fullOpcode]
    }

    fun menuItems(menuName: String, targetId: String): List<ExtensionMenuOption> =
        menuItems(menuName, ExtensionMenuContext(targetId))

    fun menuItems(menuName: String, context: ExtensionMenuContext): List<ExtensionMenuOption> {
        val menu = menus[menuName] ?: return emptyList()
        return try {
            menu.items(context)
        } catch (e: Exception) {
            System.err.println("nekowarp warning: extension $id menu $menuName failed: ${e.message}")
            emptyList()
        }
    }

    override fun id(): String = id

    override fun blockTypeOf(fullOpcode: String): String? {
        complete()
        return typesByOpcode[fullOpcode]
    }

    override fun isHat(fullOpcode: String): Boolean {
        complete()
        return typesByOpcode[fullOpcode] == "hat"
    }

    override fun isEdgeActivatedHat(fullOpcode: String): Boolean {
        complete()
        return typesByOpcode[fullOpcode] == "hat" && edgeByOpcode[fullOpcode] != false
    }

    override fun isPredicateHat(fullOpcode: String): Boolean {
        complete()
        return predicateByOpcode[fullOpcode] == true
    }

    override fun argumentNamesOf(fullOpcode: String): Array<String> {
        complete()
        return argsByOpcode[fullOpcode] ?: emptyArray()
    }

    override fun invoke(fullOpcode: String, arguments: ExtensionArgs): Any? {
        complete()
        val handler = handlersByOpcode[fullOpcode]
            ?: throw IllegalStateException("extension $id has no block $fullOpcode")
        return handler.call(arguments)
    }

    /** Runs a palette button's handler; false when the extension has no such button. */
    fun pressButton(actionId: String): Boolean {
        complete()
        val handler = buttonHandlers[actionId] ?: return false
        try {
            handler.run()
        } catch (e: RuntimeException) {
            System.err.println("nekowarp warning: extension $id button $actionId failed: ${e.message}")
        }
        return true
    }
}

/**
 * The mutable extension registry. Loaded extensions contribute palette categories, blocks,
 * dropdown menus and VM handlers; project compilation captures a snapshot resolver.
 */
object Extensions {
    private data class Snapshot(
        val byId: Map<String, ScratchExtension>,
        val revision: Long,
    ) : ExtensionResolver {
        override fun find(id: String): VmExtension? = byId[id]

        override fun all(): List<VmExtension> = byId.values.toList()

        override fun revision(): Long = revision
    }

    @Volatile
    private var current = Snapshot(emptyMap(), 0)
    private var revisionCounter = 0L

    /** Every discovered extension, enabled or not; the extension picker lists all of these. */
    private val catalog = LinkedHashMap<String, ScratchExtension>()

    /** Observable version so Compose palettes recompose when an extension is loaded/unloaded. */
    var version: Long by mutableStateOf(0)
        private set

    private fun publish(next: Map<String, ScratchExtension>) {
        revisionCounter++
        current = Snapshot(next, revisionCounter)
        version++
    }

    /**
     * Registers (or replaces) an extension and turns it on. Hosts that want the editor's
     * default "nothing enabled" state call [discover] instead and enable explicitly.
     */
    @Synchronized
    fun register(extension: ScratchExtension) {
        extension.complete()
        catalog[extension.id] = extension
        val next = LinkedHashMap(current.byId)
        next[extension.id] = extension
        publish(next)
    }

    /**
     * Adds (or replaces) an extension in the picker catalog without turning it on. An
     * already-enabled extension is replaced in place so the live snapshot sees the new jar.
     */
    @Synchronized
    fun discover(extension: ScratchExtension) {
        extension.complete()
        catalog[extension.id] = extension
        if (current.byId.containsKey(extension.id)) {
            val next = LinkedHashMap(current.byId)
            next[extension.id] = extension
            publish(next)
        } else {
            version++
        }
    }

    /** Removes an extension entirely: neither loaded nor offered by the picker. */
    @Synchronized
    fun unregister(id: String): ScratchExtension? {
        val wasDiscovered = catalog.remove(id) != null
        val removed = current.byId[id]
        if (removed == null) {
            if (wasDiscovered) version++
            return null
        }
        val next = LinkedHashMap(current.byId)
        next.remove(id)
        publish(next)
        return removed
    }

    /** Turns a loaded extension off but keeps it in the picker so it can be turned on again. */
    @Synchronized
    fun disable(id: String): ScratchExtension? {
        val removed = current.byId[id] ?: return null
        val next = LinkedHashMap(current.byId)
        next.remove(id)
        publish(next)
        return removed
    }

    @Synchronized
    fun enable(id: String): ScratchExtension? {
        if (id in current.byId) return current.byId[id]
        val extension = catalog[id] ?: return null
        extension.complete()
        val next = LinkedHashMap(current.byId)
        next[id] = extension
        publish(next)
        return extension
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean): ScratchExtension? =
        if (enabled) enable(id) else disable(id)

    /**
     * Enables every discovered extension named by a project's {@code extensions} field.
     * Unknown ids stay unresolved; their blocks keep the tolerant unknown-extension path.
     */
    @Synchronized
    fun enableDeclared(ids: Collection<String>) {
        val next = LinkedHashMap(current.byId)
        var changed = false
        for (id in ids) {
            if (id in next) continue
            val extension = catalog[id] ?: continue
            extension.complete()
            next[id] = extension
            changed = true
        }
        if (changed) publish(next)
    }

    fun isEnabled(id: String): Boolean = id in current.byId

    @Synchronized
    fun clear() {
        catalog.clear()
        publish(emptyMap())
    }

    /** Loaded extensions: these contribute palette entries, colours and handlers. */
    fun all(): List<ScratchExtension> = current.byId.values.toList()

    /** All discovered extensions, whether enabled or not. */
    @Synchronized
    fun available(): List<ScratchExtension> = catalog.values.toList()

    fun get(id: String): ScratchExtension? = current.byId[id]

    /** Loaded extension, falling back to a disabled-but-discovered one (tooltips/metadata). */
    @Synchronized
    fun lookup(id: String): ScratchExtension? = current.byId[id] ?: catalog[id]

    fun extensionForOpcode(opcode: String): ScratchExtension? {
        val underscore = opcode.indexOf('_')
        if (underscore <= 0) return null
        return current.byId[opcode.substring(0, underscore)]
    }

    fun spec(opcode: String): BlockSpec? = extensionForOpcode(opcode)?.spec(opcode)

    fun specsForCategory(category: String): List<BlockSpec> =
        current.byId[category]?.specs() ?: emptyList()

    fun colorsOf(category: String): Triple<Int, Int, Int>? =
        current.byId[category]?.let { Triple(it.color1, it.color2, it.color3) }

    fun nameOf(category: String): String? = current.byId[category]?.displayName

    fun hasOwnSection(category: String): Boolean =
        current.byId[category]?.showsOwnSection() == true

    fun menuItems(extensionId: String, menuName: String, targetId: String):
            List<ExtensionMenuOption> =
        current.byId[extensionId]?.menuItems(menuName, targetId) ?: emptyList()

    fun menuItems(extensionId: String, menuName: String,
                  context: ExtensionMenuContext): List<ExtensionMenuOption> =
        current.byId[extensionId]?.menuItems(menuName, context) ?: emptyList()

    /** Clicks a palette BUTTON declared by a loaded extension. */
    fun pressButton(extensionId: String, actionId: String): Boolean =
        pressButton(extensionId, actionId, null)

    /** GUI entry point: exposes the active project VM while the button handler runs. */
    fun pressButton(extensionId: String, actionId: String, vm: ScratchVM?): Boolean {
        val previous = activeVm
        activeVm = vm
        return try {
            current.byId[extensionId]?.pressButton(actionId) == true
        } finally {
            activeVm = previous
        }
    }

    @Volatile
    private var activeVm: ScratchVM? = null

    /** Project VM for the palette button currently being clicked, if the host supplied it. */
    @JvmStatic
    fun activeVm(): ScratchVM? = activeVm

    /** One extension button prompt; the host renders a text modal and calls [submitPrompt]. */
    data class ExtensionPrompt(
        val title: String,
        val submitLabel: String,
        val onSubmit: (String) -> Unit,
    )

    /** Pending prompt observed by the Compose host. */
    var pendingPrompt by mutableStateOf<ExtensionPrompt?>(null)
        private set

    fun requestPrompt(title: String, submitLabel: String, onSubmit: (String) -> Unit) {
        pendingPrompt = ExtensionPrompt(title, submitLabel, onSubmit)
    }

    /** Java-friendly prompt entry point for extension button handlers. */
    @JvmStatic
    fun requestPrompt(title: String, submitLabel: String,
                      onSubmit: java.util.function.Consumer<String>) {
        pendingPrompt = ExtensionPrompt(title, submitLabel) { onSubmit.accept(it) }
    }

    fun submitPrompt(value: String) {
        val prompt = pendingPrompt ?: return
        pendingPrompt = null
        prompt.onSubmit(value)
    }

    fun cancelPrompt() {
        pendingPrompt = null
    }

    /** A stable resolver snapshot for a project load/compile. */
    fun resolver(): ExtensionResolver = current
}
