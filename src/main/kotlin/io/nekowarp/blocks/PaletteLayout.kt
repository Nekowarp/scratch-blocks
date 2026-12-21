package io.nekowarp.blocks

import io.nekowarp.vm.Json

/** A button in the palette. The GUI maps each action to the editor operation. */
enum class PaletteAction { MAKE_BLOCK, ADD_VARIABLE, ADD_LIST, EXTENSION }

/** Which target kinds show an extension palette control; ANY follows both. */
enum class PaletteTargetFilter { ANY, STAGE, SPRITE }

/**
 * One entry of an extension's own block list, in declaration order. Unlike [PaletteElement]
 * these are declarations: [PaletteLayout.materialize] later resolves opcodes to specs and
 * drops entries that do not match the selected target.
 */
sealed class PaletteEntry {
    /**
     * Optional placement into a built-in section, set by [ExtensionBlockBuilder.insertAfter]
     * and friends. An entry with [targetCategory] leaves its declaring section and is emitted
     * after [afterOpcode] (or at the target section's end when null). A declared block placed
     * this way also takes the target section's category colour.
     */
    var targetCategory: String? = null
    var afterOpcode: String? = null

    internal fun placeAfter(category: String, opcode: String) {
        targetCategory = category
        afterOpcode = opcode
    }

    internal fun placeAtEnd(category: String) {
        targetCategory = category
        afterOpcode = null
    }

    data class Block @JvmOverloads constructor(
        val opcode: String,
        var filter: PaletteTargetFilter = PaletteTargetFilter.ANY,
        var paletteHidden: Boolean = false,
        /** True when an extension claims a built-in core block into its own palette section. */
        var adopted: Boolean = false,
    ) : PaletteEntry()

    data class Separator(
        var filter: PaletteTargetFilter = PaletteTargetFilter.ANY,
    ) : PaletteEntry()

    data class Label(
        val text: String,
        var filter: PaletteTargetFilter = PaletteTargetFilter.ANY,
    ) : PaletteEntry()

    data class Button @JvmOverloads constructor(
        val id: String,
        val label: String,
        var filter: PaletteTargetFilter = PaletteTargetFilter.ANY,
        /** Built-in actions use [PaletteAction.MAKE_BLOCK]/ADD_*; extensions use EXTENSION. */
        var action: PaletteAction = PaletteAction.EXTENSION,
    ) : PaletteEntry()
}

/**
 * One control in the palette's continuous list.
 *
 * Structural controls ([Structure]) position the list and mark a category's scroll landing;
 * instance controls ([Instance]) are the concrete blocks and buttons the user can act on.
 */
sealed class PaletteElement {
    abstract val category: String?

    sealed class Structure : PaletteElement() {
        /** Blank vertical space, in dp. */
        data class Spacer(val heightDp: Float, override val category: String? = null) : Structure()

        /** The category title row: it is also the exact scroll anchor for the category tab. */
        data class Title(
            override val category: String,
            val label: String,
            val color: Int,
        ) : Structure()

        /** An extension's `"---"` separator row. */
        data class Separator(override val category: String) : Structure()
    }

    sealed class Instance : PaletteElement() {
        data class Block(
            val spec: BlockSpec,
            override val category: String = spec.category,
        ) : Instance()

        /** An extension's `LABEL` row: static text, not draggable. */
        data class Label(
            val text: String,
            override val category: String,
        ) : Instance()

        data class Button(
            val label: String,
            override val category: String,
            val action: PaletteAction,
            val extensionId: String? = null,
            val actionId: String? = null,
        ) : Instance()
    }
}

/**
 * The palette's layout description: an ordered list of category sections. Each section expands
 * into structural and instance [PaletteElement]s; [materialize] fills the blocks from the
 * editor's category provider, so variable/list/procedure blocks stay dynamic.
 */
class PaletteLayout(
    val sections: List<Section>,
    /** Blocks added into existing sections after the named block (or at the end). */
    val insertions: List<Insertion> = emptyList(),
) {
    data class Section(
        val category: String,
        val label: String = Palette.labelOf(category),
        val showTitle: Boolean = true,
        val leadingGapDp: Float = 8f,
        val trailingGapDp: Float = 8f,
        val showBlocks: Boolean = true,
        val buttons: List<PaletteElement.Instance.Button> = emptyList(),
        /** When non-null, these ordered entries replace the category block provider. */
        val entries: List<PaletteEntry>? = null,
    )

    data class Insertion(
        val category: String,
        /** Full opcode to insert after; null appends after the section's own blocks. */
        val afterOpcode: String? = null,
        val opcodes: List<String> = emptyList(),
        /** Ordered palette entries (blocks and structural controls) inserted at the same spot. */
        val entries: List<PaletteEntry> = emptyList(),
    )

    /** Java-friendly builder used by extensions to declare their palette placement. */
    class Builder {
        private val sections = ArrayList<Section>()
        private val insertions = ArrayList<Insertion>()

        fun section(category: String): Builder = section(category, Palette.labelOf(category))

        fun section(category: String, label: String): Builder = section(
            Section(category, label))

        fun section(section: Section): Builder {
            sections.add(section)
            return this
        }

        fun insertAfter(category: String, afterOpcode: String, vararg opcodes: String): Builder {
            if (opcodes.isNotEmpty()) {
                insertions.add(Insertion(category, afterOpcode, opcodes.toList()))
            }
            return this
        }

        fun append(category: String, vararg opcodes: String): Builder {
            if (opcodes.isNotEmpty()) {
                insertions.add(Insertion(category, null, opcodes.toList()))
            }
            return this
        }

        /** Inserts palette entries (including separator/label/button controls) after [afterOpcode]. */
        fun insertEntriesAfter(category: String, afterOpcode: String,
                               vararg entries: PaletteEntry): Builder {
            if (entries.isNotEmpty()) {
                insertions.add(Insertion(category, afterOpcode, entries = entries.toList()))
            }
            return this
        }

        fun appendEntries(category: String, vararg entries: PaletteEntry): Builder {
            if (entries.isNotEmpty()) {
                insertions.add(Insertion(category, null, entries = entries.toList()))
            }
            return this
        }

        fun build(): PaletteLayout = PaletteLayout(sections.toList(), insertions.toList())
    }

    fun materialize(blocks: (String) -> List<BlockSpec>): List<PaletteElement> {
        val out = ArrayList<PaletteElement>()
        for (section in sections) {
            val category = section.category
            if (section.leadingGapDp > 0f) {
                out.add(PaletteElement.Structure.Spacer(section.leadingGapDp, category))
            }
            if (section.showTitle) {
                out.add(PaletteElement.Structure.Title(
                    category, section.label, Palette.primaryOf(category)))
            }
            out.addAll(section.buttons)
            if (section.showBlocks) {
                for (spec in blocks(category)) {
                    out.add(PaletteElement.Instance.Block(spec, category))
                }
            }
            if (section.trailingGapDp > 0f) {
                out.add(PaletteElement.Structure.Spacer(section.trailingGapDp, category))
            }
        }
        return out
    }

    companion object {
        @JvmStatic
        fun builder(): Builder = Builder()

        /**
         * Loads a layout object from JSON:
         * `{"sections":[{"category":"motion","label":"运动","showTitle":true,
         * "leadingGapDp":8,"trailingGapDp":8,"showBlocks":true,
         * "buttons":[{"label":"制作一个积木","category":"myblocks","action":"MAKE_BLOCK"}]}]}`.
         */
        fun fromJson(text: String): PaletteLayout? {
            return try {
                val root = Json.parseObject(text)
                val raw = root["sections"] as? List<*> ?: return null
                val sections = raw.mapNotNull { item ->
                    val map = item as? Map<*, *> ?: return@mapNotNull null
                    val category = map["category"]?.toString() ?: return@mapNotNull null
                    val buttons = (map["buttons"] as? List<*>)?.mapNotNull { rawButton ->
                        val b = rawButton as? Map<*, *> ?: return@mapNotNull null
                        val label = b["label"]?.toString() ?: return@mapNotNull null
                        val actionName = b["action"]?.toString() ?: return@mapNotNull null
                        val action = PaletteAction.entries.firstOrNull {
                            it.name.equals(actionName, ignoreCase = true)
                        } ?: return@mapNotNull null
                        PaletteElement.Instance.Button(
                            label,
                            b["category"]?.toString() ?: category,
                            action,
                        )
                    } ?: emptyList()
                    Section(
                        category = category,
                        label = map["label"]?.toString() ?: Palette.labelOf(category),
                        showTitle = map["showTitle"] as? Boolean ?: true,
                        leadingGapDp = (map["leadingGapDp"] as? Number)?.toFloat() ?: 8f,
                        trailingGapDp = (map["trailingGapDp"] as? Number)?.toFloat() ?: 8f,
                        showBlocks = map["showBlocks"] as? Boolean ?: true,
                        buttons = buttons,
                    )
                }
                PaletteLayout(sections)
            } catch (e: Exception) {
                null
            }
        }
    }
}
