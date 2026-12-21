package io.nekowarp.blocks

/**
 * What a block looks like and what its slots are: the catalogue the palette is built from and
 * the layout reads.
 *
 * The JSON shapes written on creation follow sb3 exactly (`[1, [4, "10"]]` for a literal slot,
 * a shadow block id for a menu slot, `[name, id]` for a variable field) -- see [BlockStore].
 */

/** The silhouette of a block, which decides how it connects and how it is drawn. */
enum class Shape {
    /** A hat: starts a script, has a bottom connector, no top. */
    HAT,
    /** A command: top and bottom connectors. */
    STACK,
    /** A command that ends a script (stop, delete this clone, if on edge bounce). */
    CAP,
    /** Round reporter: plugs into an input slot. */
    REPORTER,
    /** Hexagonal boolean reporter. */
    BOOLEAN,
    /** A command with one or two mouths. */
    C,
}

enum class SlotKind { TEXT, NUMBER, BOOLEAN, REPORT, SUBSTACK, MENU, BLOCK }

enum class FieldKind { MENU, VARIABLE, LIST, BROADCAST }

/** Where a menu shadow's value comes from when a block is created from the palette. */
enum class MenuSource { LITERAL, COSTUME, SOUND, BACKDROP, BROADCAST, VARIABLE, LIST }

/** A menu slot's shadow block: its opcode, the field it carries, and where the value comes from. */
data class MenuDef(
    val shadowOpcode: String,
    val field: String,
    val from: MenuSource,
    val default: String = "",
    val fieldKind: FieldKind = FieldKind.MENU,
    /** Chosen variable/list/broadcast id carried from a palette dropdown, when any. */
    val refId: String? = null,
    /** For extension menus: the extension's menu name (options come from its registry). */
    val extensionMenu: String? = null,
)

sealed interface Part {
    data class Label(val text: String) : Part
    data class Input(
        val name: String,
        val kind: SlotKind,
        val default: String = "",
        val menu: MenuDef? = null,
        /** A Returner's outlet: drawn off the right edge behind a dashed connector. */
        val dashed: Boolean = false,
    ) : Part

    data class Field(
        val name: String,
        val default: String = "",
        val kind: FieldKind = FieldKind.MENU,
        /** Set for the per-variable / per-list palette entries, which name one entity. */
        val id: String? = null,
        /** False for reporters: the field is a plain pill, not a clickable dropdown. */
        val dropdown: Boolean = true,
        /** For extension menus: the extension's menu name (options come from its registry). */
        val extensionMenu: String? = null,
    ) : Part

    /** An inline editable text field (the custom-block declaration dialog's editors). */
    data class TextField(val name: String, val text: String = "") : Part

    /** An inline SVG asset: the image is read from the workspace `assets` folder by [asset]. */
    data class Icon(val asset: String, val size: Float = 24f) : Part

    /** An editor-only toggle button (for example the fold Pin switch). */
    data class EditorSwitch(
        val name: String,
        val asset: String,
        val shape: EditorSwitchShape = EditorSwitchShape.ROUND,
        val size: Float = 24f,
    ) : Part
}

enum class EditorSwitchShape { SQUARE, ROUND }

/** A Returner declaration palette block: what entity it creates when it enters the editor. */
enum class DeclarationKind {
    VARIABLE_LOCAL,
    VARIABLE_GLOBAL,
    VARIABLE_INFER,
    THREAD_VARIABLE,
    LIST_LOCAL,
    LIST_GLOBAL,
}

data class DeclarationDef(val kind: DeclarationKind)

/** The inferred return kind of a custom block: what a Returner call hands back. */
enum class ReturnKind { NONE, NUMBER, BOOLEAN, STRING }

data class BlockSpec(
    val opcode: String,
    val category: String,
    val shape: Shape,
    val parts: List<Part>,
    /** Input names holding nested stacks (in mouth order: SUBSTACK, SUBSTACK2). */
    val substacks: List<String> = emptyList(),
    /** Whether the block can carry a `next` block (false for reporters and caps). */
    val connectsBelow: Boolean = shape == Shape.HAT || shape == Shape.STACK || shape == Shape.C,
    /**
     * The row a mouth is announced by, one per substack ("" for none). scratch-blocks gives
     * `control_if_else` a `message2: "否则"` between its two statement inputs, so the second
     * mouth is preceded by a row of its own.
     */
    val substackLabels: List<String> = emptyList(),
    /** Whether the flyout draws Scratch's monitor checkbox beside this block. */
    val checkboxInFlyout: Boolean = false,
    /** Extra serialized `mutation` for procedure calls created from the palette. */
    val mutation: Map<String, Any?>? = null,
    /** Non-null for Returner declaration blocks (palette-only metadata; not serialized). */
    val declaration: DeclarationDef? = null,
    /** For procedure call Returners: the procedure's inferred return kind. */
    val returnKind: ReturnKind = ReturnKind.NONE,
    /** Editor-only comment-class block (folded collapsed_block / editor_pin_switch). */
    val comment: Boolean = false,
    /** A fallback spec for an unknown loaded block; the painter adds the notice badge. */
    val notice: Boolean = false,
    /** A block this project adds beyond original Scratch; the painter draws the blue info badge. */
    val added: Boolean = false,
    /** Owning loaded extension id for extension-provided blocks; null for core blocks. */
    val extensionId: String? = null,
) {
    val hasSubstack: Boolean get() = substacks.isNotEmpty()
    val isReturner: Boolean get() = declaration != null || returnKind != ReturnKind.NONE
}

object Palette {

    /** Palette blocks outside Scratch's standard toolbox, legacy or TurboWarp-only. */
    private val NON_STANDARD_OPCODES: Set<String> = setOf(
        "control_all_at_once",
        "control_clear_counter",
        "control_for_each",
        "control_get_counter",
        "control_incr_counter",
        "data_listindexall",
        "data_listindexrandom",
        "event_whentouchingobject",
        "looks_changestretchby",
        "looks_hideallsprites",
        "looks_setstretchto",
        "motion_align_scene",
        "motion_scroll_right",
        "motion_scroll_up",
        "motion_xscroll",
        "motion_yscroll",
        "sensing_loud",
        "sensing_userid",
    )

    fun isNonStandard(opcode: String): Boolean = opcode in NON_STANDARD_OPCODES

    private val CATEGORY_LABELS: List<Pair<String, String>> = listOf(
        "motion" to "运动",
        "looks" to "外观",
        "sound" to "声音",
        "events" to "事件",
        "control" to "控制",
        "sensing" to "侦测",
        "operators" to "运算",
        "variables" to "变量",
        "lists" to "列表",
        "myblocks" to "自制积木",
        "pen" to "画笔",
    )

    /** Active block-colour scheme; the editor's theme bar changes this. */
    var theme: BlockTheme = DarkBlocksTheme

    /** Category id -> label and the active theme's category colour. */
    val categories: List<Triple<String, String, Int>>
        get() {
            Extensions.version
            val ordered = CATEGORY_LABELS.map { (id, label) ->
                Triple(id, label, theme.primaryOf(id))
            }.toMutableList()
            val placedAfter = HashMap<String, String>()
            for (extension in Extensions.all().filter { Extensions.hasOwnSection(it.id) }) {
                val section = extension.paletteLayout().sections
                    .firstOrNull { it.category == extension.id }
                val triple = Triple(extension.id,
                    section?.label ?: extension.displayName, primaryOf(extension.id))
                val after = extension.paletteCategoryAfter()
                val at = if (after != null) ordered.indexOfLast {
                    it.first == after || placedAfter[it.first] == after
                } + 1 else 0
                if (at > 0) ordered.add(at, triple) else ordered.add(triple)
                if (after != null) placedAfter[extension.id] = after
            }
            return ordered
        }

    // ------------------------------------------------------------------ palette layout

    private var customLayout: PaletteLayout? = null

    /** The palette's configured layout; the default follows [CATEGORY_LABELS]. */
    fun paletteLayout(): PaletteLayout = customLayout ?: defaultPaletteLayout()

    /** Registers a layout object (for example loaded from a file). */
    fun setPaletteLayout(layout: PaletteLayout) {
        customLayout = layout
    }

    /** Loads a layout JSON object; returns false when it cannot be parsed. */
    fun setPaletteLayout(json: String): Boolean {
        val parsed = PaletteLayout.fromJson(json) ?: return false
        customLayout = parsed
        return true
    }

    fun resetPaletteLayout() {
        customLayout = null
    }

    fun defaultPaletteLayout(): PaletteLayout = PaletteLayout(CATEGORY_LABELS.map { (id, label) ->
        val buttons = if (id == "myblocks") listOf(
            PaletteElement.Instance.Button(label, "myblocks", PaletteAction.MAKE_BLOCK),
        ) else emptyList()
        PaletteLayout.Section(
            category = id,
            label = label,
            buttons = buttons,
        )
    })

    fun colorOf(category: String): Int = primaryOf(category)

    /**
     * Extension colours go through the active theme's extension converter, unless the
     * extension borrows a built-in category's colours via `useThemeCategory`. That is what
     * makes extension blocks follow Dark (Beta)'s dark fill + coloured border skin.
     */
    private fun extensionShades(category: String): Triple<Int, Int, Int>? {
        val extension = Extensions.get(category) ?: return null
        extension.themeCategory()?.let { host ->
            return Triple(theme.primaryOf(host), theme.secondaryOf(host), theme.tertiaryOf(host))
        }
        return theme.extensionShades(extension.color1, extension.color2, extension.color3)
    }

    fun primaryOf(category: String): Int =
        extensionShades(category)?.first ?: theme.primaryOf(category)

    fun secondaryOf(category: String): Int =
        extensionShades(category)?.second ?: theme.secondaryOf(category)

    fun tertiaryOf(category: String): Int =
        extensionShades(category)?.third ?: theme.tertiaryOf(category)

    /** `Colours.text`: block labels and dropdown text. */
    val TEXT: Int get() = theme.text

    /** `Colours.textField`: editable literal fields. */
    val TEXT_FIELD: Int get() = theme.textField

    /** `Colours.textFieldText`: text inside editable literal fields. */
    val TEXT_FIELD_TEXT: Int get() = theme.textFieldText

    /** The dropdown arrow SVG colour (`dropdown-arrow.svg`, black in high contrast). */
    val ARROW: Int get() = theme.arrow

    /** `Colours.insertionMarker` at `insertionMarkerOpacity`. */
    val INSERTION_MARKER: Int get() = theme.insertionMarker

    // Flyout monitor checkbox (`blocklyFlyoutCheckbox` / `.blocklyFlyoutCheckboxPath`).
    val CHECKBOX_INACTIVE_BACKGROUND: Int get() = theme.checkboxInactiveBackground
    val CHECKBOX_INACTIVE_BORDER: Int get() = theme.checkboxInactiveBorder
    val CHECKBOX_ACTIVE_BACKGROUND: Int get() = theme.checkboxActiveBackground
    val CHECKBOX_ACTIVE_BORDER: Int get() = theme.checkboxActiveBorder
    val CHECKBOX_CHECK: Int get() = theme.checkboxCheck

    fun labelOf(category: String): String =
        CATEGORY_LABELS.firstOrNull { it.first == category }?.second
            ?: Extensions.nameOf(category)
            ?: category

    // ------------------------------------------------------------------ DSL

    private fun l(text: String) = Part.Label(text)
    private fun t(name: String, default: String = "") = Part.Input(name, SlotKind.TEXT, default)
    private fun n(name: String, default: String = "0") = Part.Input(name, SlotKind.NUMBER, default)
    private fun bool(name: String) = Part.Input(name, SlotKind.BOOLEAN)
    private fun f(name: String, default: String = "") = Part.Field(name, default)
    private fun menu(name: String, menu: MenuDef) = Part.Input(name, SlotKind.MENU, menu = menu)

    private fun costume() = MenuDef("looks_costume", "COSTUME", MenuSource.COSTUME)
    private fun sound() = MenuDef("sound_sounds_menu", "SOUND_MENU", MenuSource.SOUND)
    private fun backdrop() = MenuDef("looks_backdrops", "BACKDROP", MenuSource.BACKDROP)
    private fun broadcast() = MenuDef(
        "event_broadcast_menu", "BROADCAST_OPTION", MenuSource.BROADCAST,
        fieldKind = FieldKind.BROADCAST)
    private fun broadcastField() = Part.Field(
        "BROADCAST_OPTION", "message1", FieldKind.BROADCAST)

    private fun hat(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.HAT, parts.toList())

    private fun stack(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.STACK, parts.toList())

    private fun cap(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.CAP, parts.toList(), connectsBelow = false)

    private fun c(cat: String, op: String, substacks: List<String>, vararg parts: Part,
                  labels: List<String> = emptyList(), connectsBelow: Boolean = true) =
        BlockSpec(op, cat, Shape.C, parts.toList(), substacks = substacks,
            connectsBelow = connectsBelow, substackLabels = labels)

    private fun rep(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.REPORTER, parts.toList(), connectsBelow = false)

    /** A reporter that can own a stage monitor, so its flyout row gets a checkbox. */
    private fun checkedRep(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.REPORTER, parts.toList(), connectsBelow = false,
            checkboxInFlyout = true)

    private fun boolBlock(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.BOOLEAN, parts.toList(), connectsBelow = false)

    private fun checkedBool(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.BOOLEAN, parts.toList(), connectsBelow = false,
            checkboxInFlyout = true)

    // ------------------------------------------------------------------ static palette

    /** The palette, category by category. Variable and list entries are added per project. */
    val specs: List<BlockSpec> = listOf(
        // ---- motion
        stack("motion", "motion_movesteps", l("移动"), n("STEPS", "10"), l("步")),
        stack("motion", "motion_turnright", l("右转"), Part.Icon("rotate-right.svg"),
            n("DEGREES", "15"), l("度")),
        stack("motion", "motion_turnleft", l("左转"), Part.Icon("rotate-left.svg"),
            n("DEGREES", "15"), l("度")),
        stack("motion", "motion_gotoxy", l("移到 x:"), n("X", "0"), l(" y:"), n("Y", "0")),
        stack("motion", "motion_goto", l("移到"),
            menu("GO_TO", MenuDef("motion_goto_menu", "TO", MenuSource.LITERAL, "_random_"))),
        stack("motion", "motion_changexby", l("将x坐标增加"), n("DX", "10")),
        stack("motion", "motion_changeyby", l("将y坐标增加"), n("DY", "10")),
        stack("motion", "motion_setx", l("将x坐标设为"), n("X", "0")),
        stack("motion", "motion_sety", l("将y坐标设为"), n("Y", "0")),
        stack("motion", "motion_pointindirection", l("面向"), n("DIRECTION", "90"), l("方向")),
        stack("motion", "motion_pointtowards", l("面向"),
            menu("TOWARDS", MenuDef("motion_pointtowards_menu", "TOWARDS",
                MenuSource.LITERAL, "_mouse_"))),
        stack("motion", "motion_glidesecstoxy", l("在"), n("SECS", "1"), l("秒内滑行到 x:"),
            n("X", "0"), l(" y:"), n("Y", "0")),
        stack("motion", "motion_glideto", l("在"), n("SECS", "1"), l("秒内滑行到"),
            menu("TO", MenuDef("motion_glideto_menu", "TO", MenuSource.LITERAL, "_random_"))),
        stack("motion", "motion_setrotationstyle", l("将旋转方式设为"), f("STYLE", "left-right")),
        cap("motion", "motion_ifonedgebounce", l("碰到边缘就反弹")),
        checkedRep("motion", "motion_xposition", l("x 坐标")),
        checkedRep("motion", "motion_yposition", l("y 坐标")),
        checkedRep("motion", "motion_direction", l("方向")),
        stack("motion", "motion_scroll_right", l("向右滚动"), n("DISTANCE", "10")),
        stack("motion", "motion_scroll_up", l("向上滚动"), n("DISTANCE", "10")),
        stack("motion", "motion_align_scene", l("和场景"), f("ALIGNMENT", "middle"), l("对齐")),
        rep("motion", "motion_xscroll", l("x 滚动")),
        rep("motion", "motion_yscroll", l("y 滚动")),

        // ---- looks
        stack("looks", "looks_say", l("说"), t("MESSAGE", "Hello!")),
        stack("looks", "looks_sayforsecs", l("说"), t("MESSAGE", "Hello!"), l("持续"), n("SECS", "2"),
            l("秒")),
        stack("looks", "looks_think", l("思考"), t("MESSAGE", "嗯...")),
        stack("looks", "looks_thinkforsecs", l("思考"), t("MESSAGE", "嗯..."), l("持续"),
            n("SECS", "2"), l("秒")),
        stack("looks", "looks_show", l("显示")),
        stack("looks", "looks_hide", l("隐藏")),
        stack("looks", "looks_setsizeto", l("将大小设为"), n("SIZE", "100")),
        stack("looks", "looks_changesizeby", l("将大小增加"), n("CHANGE", "10")),
        stack("looks", "looks_changestretchby", l("将拉伸增加"), n("CHANGE", "10")),
        stack("looks", "looks_setstretchto", l("将拉伸设为"), n("STRETCH", "100"), l("%")),
        stack("looks", "looks_seteffectto", l("将"), f("EFFECT", "COLOR"), l("特效设定为"),
            n("VALUE", "25")),
        stack("looks", "looks_changeeffectby", l("将"), f("EFFECT", "COLOR"), l("特效增加"),
            n("CHANGE", "25")),
        stack("looks", "looks_cleargraphiceffects", l("清除图形特效")),
        stack("looks", "looks_switchcostumeto", l("换成"), menu("COSTUME", costume())),
        stack("looks", "looks_nextcostume", l("下一个造型")),
        stack("looks", "looks_switchbackdropto", l("换成背景"), menu("BACKDROP", backdrop())),
        stack("looks", "looks_switchbackdroptoandwait", l("换成背景"), menu("BACKDROP", backdrop()),
            l("并等待")),
        stack("looks", "looks_hideallsprites", l("隐藏所有角色")),
        stack("looks", "looks_nextbackdrop", l("下一个背景")),
        stack("looks", "looks_gotofrontback", l("移到最"), f("FRONT_BACK", "front")),
        stack("looks", "looks_goforwardbackwardlayers", l("将图层"), f("FORWARD_BACKWARD", "forward"),
            l("移动"), n("NUM", "1"), l("层")),
        checkedRep("looks", "looks_size", l("大小")),
        checkedRep("looks", "looks_costumenumbername", l("造型"), f("NUMBER_NAME", "number")),
        checkedRep("looks", "looks_backdropnumbername", l("背景"), f("NUMBER_NAME", "number")),

        // ---- sound
        stack("sound", "sound_play", l("播放声音"), menu("SOUND_MENU", sound())),
        stack("sound", "sound_playuntildone", l("播放声音"), menu("SOUND_MENU", sound()),
            l("等待播完")),
        stack("sound", "sound_stopallsounds", l("停止所有声音")),
        stack("sound", "sound_changevolumeby", l("将音量增加"), n("VOLUME", "-10")),
        stack("sound", "sound_setvolumeto", l("将音量设为"), n("VOLUME", "100")),
        stack("sound", "sound_seteffectto", l("将"), f("EFFECT", "PITCH"), l("音效设定为"),
            n("VALUE", "10")),
        stack("sound", "sound_changeeffectby", l("将"), f("EFFECT", "PITCH"), l("音效增加"),
            n("CHANGE", "10")),
        stack("sound", "sound_cleareffects", l("清除音效")),
        checkedRep("sound", "sound_volume", l("音量")),

        // ---- events
        hat("events", "event_whenflagclicked",
            l("当"), Part.Icon("greenflag.svg"), l("被点击")),
        hat("events", "event_whenkeypressed", l("当按下"), f("KEY_OPTION", "space"), l("键")),
        hat("events", "event_whenthisspriteclicked", l("当角色被点击")),
        hat("events", "event_whenstageclicked", l("当舞台被点击")),
        hat("events", "event_whentouchingobject", l("当该角色碰到"),
            menu("TOUCHINGOBJECTMENU", MenuDef("event_touchingobjectmenu",
                "TOUCHINGOBJECTMENU", MenuSource.LITERAL, "_mouse_"))),
        hat("events", "event_whenbroadcastreceived", l("当接收到"), broadcastField()),
        hat("events", "event_whenbackdropswitchesto", l("当背景换成"), f("BACKDROP", "backdrop1")),
        hat("events", "event_whengreaterthan", l("当"), f("WHENGREATERTHANMENU", "TIMER"), l(">"),
            n("VALUE", "10")),
        stack("events", "event_broadcast", l("广播"), menu("BROADCAST_INPUT", broadcast())),
        stack("events", "event_broadcastandwait", l("广播"), menu("BROADCAST_INPUT", broadcast()),
            l("并等待")),

        // ---- control
        stack("control", "control_wait", l("等待"), n("DURATION", "1"), l("秒")),
        stack("control", "control_create_clone_of", l("克隆"),
            menu("CLONE_OPTION", MenuDef("control_create_clone_of_menu", "CLONE_OPTION",
                MenuSource.LITERAL, "_myself_"))),
        hat("control", "control_start_as_clone", l("当作为克隆体启动时")),
        cap("control", "control_delete_this_clone", l("删除此克隆体")),
        // `extensions: [colours_control, shape_end]`: nothing hangs under a forever block.
        c("control", "control_forever", listOf("SUBSTACK"), l("重复执行"), connectsBelow = false),
        c("control", "control_repeat", listOf("SUBSTACK"), l("重复执行"), n("TIMES", "10"), l("次")),
        c("control", "control_if", listOf("SUBSTACK"), l("如果"), bool("CONDITION"), l("那么")),
        c("control", "control_if_else", listOf("SUBSTACK", "SUBSTACK2"), l("如果"),
            bool("CONDITION"), l("那么"), labels = listOf("", "否则")),
        c("control", "control_repeat_until", listOf("SUBSTACK"), l("重复执行直到"),
            bool("CONDITION")),
        stack("control", "control_wait_until", l("等待直到"), bool("CONDITION")),
        c("control", "control_while", listOf("SUBSTACK"), l("当"), bool("CONDITION"),
            l("重复执行")),
        c("control", "control_for_each", listOf("SUBSTACK"), l("对于"), n("VALUE", "10"),
            l("中的每个"), Part.Field("VARIABLE", "我的变量", FieldKind.VARIABLE)),
        c("control", "control_all_at_once", listOf("SUBSTACK"), l("同时")),
        rep("control", "control_get_counter", l("计数器")),
        stack("control", "control_incr_counter", l("计数器加一")),
        stack("control", "control_clear_counter", l("计数器归零")),
        stack("control", "control_stop", l("停止"), f("STOP_OPTION", "all")),

        // ---- sensing
        boolBlock("sensing", "sensing_touchingobject", l("碰到"),
            menu("TOUCHINGOBJECTMENU", MenuDef("sensing_touchingobjectmenu",
                "TOUCHINGOBJECTMENU", MenuSource.LITERAL, "_mouse_"))),
        boolBlock("sensing", "sensing_keypressed", l("按下"), f("KEY_OPTION", "space"), l("键?")),
        checkedBool("sensing", "sensing_mousedown", l("按下鼠标?")),
        checkedRep("sensing", "sensing_mousex", l("鼠标的x坐标")),
        checkedRep("sensing", "sensing_mousey", l("鼠标的y坐标")),
        checkedRep("sensing", "sensing_timer", l("计时器")),
        stack("sensing", "sensing_resettimer", l("计时器归零")),
        stack("sensing", "sensing_askandwait", l("询问"), t("QUESTION", "What's your name?"),
            l("并等待")),
        checkedRep("sensing", "sensing_answer", l("回答")),
        checkedRep("sensing", "sensing_current", l("当前时间的"), f("CURRENTMENU", "YEAR")),
        checkedRep("sensing", "sensing_dayssince2000", l("2000年以来的天数")),
        rep("sensing", "sensing_distanceto", l("到"),
            menu("DISTANCETOMENU", MenuDef("sensing_distancetomenu", "DISTANCETOMENU",
                MenuSource.LITERAL, "_mouse_")), l("的距离")),
        checkedRep("sensing", "sensing_loudness", l("响度")),
        boolBlock("sensing", "sensing_loud", l("响度大?")),
        rep("sensing", "sensing_userid", l("用户 ID")),
        rep("sensing", "sensing_of",
            menu("OBJECT", MenuDef("sensing_of_object_menu", "OBJECT",
                MenuSource.LITERAL, "_stage_")),
            l("的"), f("PROPERTY", "x position")),
        checkedBool("sensing", "sensing_online", l("在线?")),
        stack("sensing", "sensing_setdragmode", l("将拖动模式设为"), f("DRAG_MODE", "draggable")),
        checkedRep("sensing", "sensing_username", l("用户名")),
        boolBlock("sensing", "sensing_touchingcolor", l("碰到颜色"),
            menu("COLOR", MenuDef("colour_picker", "COLOUR", MenuSource.LITERAL, "#ff0000")),
            l("?")),
        boolBlock("sensing", "sensing_coloristouchingcolor", l("颜色"),
            menu("COLOR", MenuDef("colour_picker", "COLOUR", MenuSource.LITERAL, "#ff0000")),
            l("碰到颜色"),
            menu("COLOR2", MenuDef("colour_picker", "COLOUR", MenuSource.LITERAL, "#0000ff")),
            l("?")),

        // ---- operators
        rep("operators", "operator_add", n("NUM1", ""), l("+"), n("NUM2", "")),
        rep("operators", "operator_subtract", n("NUM1", ""), l("-"), n("NUM2", "")),
        rep("operators", "operator_multiply", n("NUM1", ""), l("*"), n("NUM2", "")),
        rep("operators", "operator_divide", n("NUM1", ""), l("/"), n("NUM2", "")),
        rep("operators", "operator_random", l("在"), n("FROM", "1"), l("和"), n("TO", "10"),
            l("之间取随机数")),
        boolBlock("operators", "operator_gt", t("OPERAND1", ""), l(">"), t("OPERAND2", "")),
        boolBlock("operators", "operator_lt", t("OPERAND1", ""), l("<"), t("OPERAND2", "")),
        boolBlock("operators", "operator_equals", t("OPERAND1", ""), l("="), t("OPERAND2", "")),
        boolBlock("operators", "operator_and", bool("OPERAND1"), l("与"), bool("OPERAND2")),
        boolBlock("operators", "operator_or", bool("OPERAND1"), l("或"), bool("OPERAND2")),
        boolBlock("operators", "operator_not", l("不成立"), bool("OPERAND")),
        rep("operators", "operator_join", l("连接"), t("STRING1", "apple"), t("STRING2", "banana")),
        rep("operators", "operator_letter_of", l("第"), n("LETTER", "1"), l("个字符"),
            t("STRING", "apple")),
        rep("operators", "operator_length", t("STRING", "apple"), l("的长度")),
        boolBlock("operators", "operator_contains", t("STRING1", "apple"), l("包含"),
            t("STRING2", "a"), l("?")),
        rep("operators", "operator_mod", n("NUM1", ""), l("除以"), n("NUM2", ""), l("的余数")),
        rep("operators", "operator_round", l("四舍五入"), n("NUM", "")),
        rep("operators", "operator_mathop", l("数学"), f("OPERATOR", "abs"), n("NUM", "")),

        // ---- pen
        stack("pen", "pen_clear", l("全部擦除")),
        stack("pen", "pen_stamp", l("图章")),
        stack("pen", "pen_penDown", l("落笔")),
        stack("pen", "pen_penUp", l("抬笔")),
        stack("pen", "pen_setPenColorToColor", l("将笔的颜色设为"),
            menu("COLOR", MenuDef("colour_picker", "COLOUR", MenuSource.LITERAL, "#ff0000"))),
        stack("pen", "pen_changePenColorParamBy", l("将笔的"), f("COLOR_PARAM", "color"),
            l("增加"), n("VALUE", "10")),
        stack("pen", "pen_setPenColorParamTo", l("将笔的"), f("COLOR_PARAM", "color"), l("设为"),
            n("VALUE", "50")),
        stack("pen", "pen_changePenSizeBy", l("将笔的粗细增加"), n("SIZE", "1")),
        stack("pen", "pen_setPenSizeTo", l("将笔的粗细设为"), n("SIZE", "1")),
    )

    private val byOpcode: Map<String, BlockSpec> = specs.associateBy { it.opcode }

    // ------------------------------------------------------------------ declarations (Returners)

    private fun outSlot() = Part.Input("OUTLET", SlotKind.REPORT, dashed = true)
    private fun typeField(default: String = "Number") =
        Part.Field("TYPE", default, FieldKind.MENU)
    // Declaration names are editable parameter inputs, not variable/list dropdowns.
    private fun variableNameInput() = Part.Input("VARIABLE", SlotKind.TEXT, "变量")
    private fun listNameInput() = Part.Input("LIST", SlotKind.TEXT, "列表")

    private fun returner(
        opcode: String,
        category: String,
        kind: DeclarationKind,
        vararg parts: Part,
    ) = BlockSpec(opcode, category, Shape.STACK, parts.toList(),
        declaration = DeclarationDef(kind), added = true)

    /** Returner blocks that create typed local/global/inferred/thread variables. */
    val variableDeclarationSpecs: List<BlockSpec> = listOf(
        returner("nc_assign_as", "variables", DeclarationKind.VARIABLE_LOCAL,
            l("创建"), typeField(), l("类型的变量"), variableNameInput(), outSlot()),
        returner("nc_assign_global_as", "variables", DeclarationKind.VARIABLE_GLOBAL,
            l("创建"), typeField(), l("类型的全局变量"), variableNameInput(), outSlot()),
        returner("nc_assign_to", "variables", DeclarationKind.VARIABLE_INFER,
            l("以自动推断初始化"), variableNameInput(), l("为"),
            Part.Input("VALUE", SlotKind.NUMBER, "0"), outSlot()),
        returner("data_declarethread", "variables", DeclarationKind.THREAD_VARIABLE,
            l("创建"), typeField("Any"), l("类型的线程变量"),
            Part.Input("NAME", SlotKind.TEXT, "线程变量"), outSlot()),
    )

    /** List declarations: the same local/global pair, with their own list reporter. */
    val listDeclarationSpecs: List<BlockSpec> = listOf(
        returner("nc_assign_list_as", "lists", DeclarationKind.LIST_LOCAL,
            l("创建"), typeField(), l("类型的列表"), listNameInput(), outSlot()),
        returner("nc_assign_global_list_as", "lists", DeclarationKind.LIST_GLOBAL,
            l("创建"), typeField(), l("类型的全局列表"), listNameInput(), outSlot()),
    )

    /**
     * The reporter the palette shows for a thread declaration. Its field id is a sentinel;
     * the compiler resolves thread variables by name (and ignores the id once the name is
     * declared in this container), so dragging this producer uses the right storage.
     */
    fun threadReporterSpec(name: String): BlockSpec = BlockSpec(
        "data_variable", "variables", Shape.REPORTER,
        listOf(Part.Field("VARIABLE", name, FieldKind.VARIABLE, "thread:$name", dropdown = false)),
        connectsBelow = false, added = true,
    )

    private val declarationByOpcode: Map<String, BlockSpec> =
        (variableDeclarationSpecs + listDeclarationSpecs).associateBy { it.opcode }

    private val returnByOpcode: Map<String, BlockSpec> by lazy {
        Procedures.returnBlockSpecs().associateBy { it.opcode }
    }

    /**
     * Variable and list blocks are built per entity by [variableSpecs] / [listSpecs], so they
     * are not in [specs]. Keep a field-less template for each opcode so layout still knows the
     * block's shape: a loose `data_variable` reporter has `connectsBelow = false` and must not
     * become the top of a stack. The real name and id come from the block's own fields.
     */
    private val dynamicByOpcode: Map<String, BlockSpec> =
        (variableSpecs("", "") + listSpecs("", "")).associateBy { it.opcode }

    fun spec(opcode: String): BlockSpec? =
        byOpcode[opcode] ?: declarationByOpcode[opcode] ?: dynamicByOpcode[opcode]
            ?: returnByOpcode[opcode] ?: Extensions.spec(opcode)

    /**
     * Materializes the palette including loaded extensions: their layouts may add sections
     * and insert blocks after an existing block in an existing section. A block declared
     * with `insertAfter`/`appendTo` adopts the target section's category colour; blocks
     * added through a [PaletteLayout.Insertion] opcode list keep their own colour.
     */
    fun materializePalette(blocks: (String) -> List<BlockSpec>): List<PaletteElement> =
        materializePalette(blocks, null)

    fun materializePalette(blocks: (String) -> List<BlockSpec>,
                           targetIsStage: Boolean?): List<PaletteElement> {
        Extensions.version
        val base = paletteLayout()
        val sections = base.sections.toMutableList()
        val sectionOwners = HashMap<String, String>()
        val placedAfter = HashMap<String, String>()
        val seenCategories = sections.map { it.category }.toMutableSet()

        data class Placed(val entry: PaletteEntry, val ownerId: String)
        val byAnchor = LinkedHashMap<String, LinkedHashMap<String, MutableList<Placed>>>()
        val atEnd = LinkedHashMap<String, MutableList<Placed>>()
        val placedOpcodes = HashSet<String>()
        val adoptedHost = HashMap<String, String>()
        for (extension in Extensions.all()) {
            for (entry in extension.declaredPaletteEntries()) {
                if (entry is PaletteEntry.Block && entry.adopted) {
                    placedOpcodes.add(entry.opcode)
                    adoptedHost[entry.opcode] = entry.targetCategory
                        ?: extension.paletteInsertAfter()
                        ?: extension.id
                }
            }
        }

        fun resolveTarget(category: String, afterOpcode: String?): String =
            if (afterOpcode != null) adoptedHost[afterOpcode] ?: category else category

        fun place(category: String, afterOpcode: String?, entry: PaletteEntry,
                  ownerId: String) {
            val placed = Placed(entry, ownerId)
            if (afterOpcode == null) {
                atEnd.getOrPut(category) { ArrayList() }.add(placed)
            } else {
                byAnchor.getOrPut(category) { LinkedHashMap() }
                    .getOrPut(afterOpcode) { ArrayList() }.add(placed)
            }
        }

        fun registerInsertion(insertion: PaletteLayout.Insertion, ownerId: String) {
            val category = resolveTarget(insertion.category, insertion.afterOpcode)
            for (opcode in insertion.opcodes) {
                placedOpcodes.add(opcode)
                if (spec(opcode) == null) {
                    System.err.println(
                        "nekowarp warning: palette insertion references unknown block $opcode")
                    continue
                }
                place(category, insertion.afterOpcode,
                    PaletteEntry.Block(opcode), ownerId)
            }
            for (entry in insertion.entries) {
                if (entry is PaletteEntry.Block) placedOpcodes.add(entry.opcode)
                place(category, insertion.afterOpcode, entry, ownerId)
            }
        }

        fun insertSectionAfter(section: PaletteLayout.Section, after: String?) {
            val at = if (after != null) sections.indexOfLast {
                it.category == after || placedAfter[it.category] == after
            } + 1 else 0
            if (at > 0) sections.add(at, section) else sections.add(section)
            if (after != null) placedAfter[section.category] = after
        }

        for (insertion in base.insertions) registerInsertion(insertion, insertion.category)

        for (extension in Extensions.all()) {
            val layout = extension.paletteLayout()
            for (insertion in layout.insertions) registerInsertion(insertion, extension.id)
            val declared = extension.declaredPaletteEntries()
            val after = extension.paletteInsertAfter()
            if (after != null) {
                for (entry in declared) {
                    val target = entry.targetCategory
                    if (target != null) {
                        place(resolveTarget(target, entry.afterOpcode),
                            entry.afterOpcode, entry, extension.id)
                    } else {
                        place(after, null, entry, extension.id)
                    }
                }
                continue
            }
            for (entry in declared) {
                val target = entry.targetCategory ?: continue
                place(resolveTarget(target, entry.afterOpcode),
                    entry.afterOpcode, entry, extension.id)
            }
            for (raw in layout.sections) {
                val section = if (raw.category == extension.id && raw.entries != null) {
                    raw.copy(entries = raw.entries.filter { it.targetCategory == null })
                } else raw
                if (!seenCategories.add(section.category)) continue
                sectionOwners[section.category] = extension.id
                val afterCategory = if (section.category == extension.id)
                    extension.paletteCategoryAfter() else null
                insertSectionAfter(section, afterCategory)
            }
        }

        val out = ArrayList<PaletteElement>()
        for (section in sections) {
            val category = section.category
            val sectionOwner = sectionOwners[category] ?: category
            val anchors = byAnchor.remove(category)

            fun emit(pending: List<Placed>) {
                for (placed in pending) {
                    if (showsTarget(placed.entry, targetIsStage)) {
                        appendPaletteEntry(placed.entry, category, placed.ownerId, out)
                    }
                }
            }

            if (section.leadingGapDp > 0f) {
                out.add(PaletteElement.Structure.Spacer(section.leadingGapDp, category))
            }
            if (section.showTitle) {
                out.add(PaletteElement.Structure.Title(
                    category, section.label, primaryOf(category)))
            }
            out.addAll(section.buttons)
            val entries = section.entries
            if (section.showBlocks && entries != null) {
                for (entry in entries) {
                    if (showsTarget(entry, targetIsStage)) {
                        appendPaletteEntry(entry, category, sectionOwner, out)
                    }
                    if (entry is PaletteEntry.Block) {
                        anchors?.remove(entry.opcode)?.let(::emit)
                    }
                }
                if (anchors != null) {
                    for ((_, leftover) in anchors) {
                        System.err.println(
                            "nekowarp warning: palette insertion anchor not found: category $category")
                        emit(leftover)
                    }
                }
                atEnd.remove(category)?.let(::emit)
            } else if (section.showBlocks) {
                val baseBlocks = blocks(category).filter { it.opcode !in placedOpcodes }
                for (block in baseBlocks) {
                    out.add(PaletteElement.Instance.Block(block, category))
                    anchors?.remove(block.opcode)?.let(::emit)
                }
                if (anchors != null) {
                    for ((_, leftover) in anchors) {
                        System.err.println(
                            "nekowarp warning: palette insertion anchor not found: category $category")
                        emit(leftover)
                    }
                }
                atEnd.remove(category)?.let(::emit)
            }
            if (section.trailingGapDp > 0f) {
                out.add(PaletteElement.Structure.Spacer(section.trailingGapDp, category))
            }
        }
        val missing = LinkedHashSet<String>()
        missing.addAll(byAnchor.keys)
        missing.addAll(atEnd.keys)
        for (category in missing) {
            System.err.println(
                "nekowarp warning: palette insertion category not found: $category")
        }
        return out
    }

    private fun appendPaletteEntry(entry: PaletteEntry, category: String,
                                   ownerId: String, out: MutableList<PaletteElement>) {
        when (entry) {
            is PaletteEntry.Block -> {
                if (entry.paletteHidden) return
                val spec = spec(entry.opcode) ?: return
                out.add(PaletteElement.Instance.Block(spec, category))
            }
            is PaletteEntry.Separator ->
                out.add(PaletteElement.Structure.Separator(category))
            is PaletteEntry.Label ->
                out.add(PaletteElement.Instance.Label(entry.text, category))
            is PaletteEntry.Button -> {
                val extensionAction = entry.action == PaletteAction.EXTENSION
                out.add(PaletteElement.Instance.Button(
                    entry.label,
                    category,
                    entry.action,
                    if (extensionAction) ownerId else null,
                    if (extensionAction) entry.id else null,
                ))
            }
        }
    }

    private fun showsTarget(entry: PaletteEntry, targetIsStage: Boolean?): Boolean {
        if (targetIsStage == null) return true
        val filter = when (entry) {
            is PaletteEntry.Block -> entry.filter
            is PaletteEntry.Separator -> entry.filter
            is PaletteEntry.Label -> entry.filter
            is PaletteEntry.Button -> entry.filter
        }
        return when (filter) {
            PaletteTargetFilter.ANY -> true
            PaletteTargetFilter.STAGE -> targetIsStage
            PaletteTargetFilter.SPRITE -> !targetIsStage
        }
    }

    /**
     * The four reusable variable command blocks (set / change / show / hide), created once
     * per palette. Their variable field is an ordinary dropdown bound to [defaultName] only
     * as the initial display value; changing it in the dropdown selects any variable.
     */
    fun variableCommandSpecs(defaultName: String = "变量"): List<BlockSpec> {
        val selector = variableSelector(defaultName)
        return listOf(
            BlockSpec("data_setvariableto", "variables", Shape.STACK,
                listOf(l("将"), selector, l("设为"), t("VALUE", "0"))),
            BlockSpec("data_changevariableby", "variables", Shape.STACK,
                listOf(l("将"), selector, l("增加"), n("VALUE", "1"))),
            BlockSpec("data_showvariable", "variables", Shape.STACK,
                listOf(l("显示变量"), selector)),
            BlockSpec("data_hidevariable", "variables", Shape.STACK,
                listOf(l("隐藏变量"), selector)),
        )
    }

    /** A round menu input holding a variable reporter; a reporter can replace the menu. */
    private fun variableSelector(defaultName: String) = Part.Input(
        "VARIABLE", SlotKind.MENU, defaultName,
        menu = MenuDef("data_variable", "VARIABLE", MenuSource.VARIABLE, defaultName,
            FieldKind.VARIABLE),
    )

    /** One variable reporter: a plain pill with its name, never a dropdown. */
    fun variableReporterSpec(name: String, id: String): BlockSpec =
        BlockSpec("data_variable", "variables", Shape.REPORTER,
            listOf(Part.Field("VARIABLE", name, FieldKind.VARIABLE, id, dropdown = false)),
            connectsBelow = false, checkboxInFlyout = true)

    /**
     * Convenience for callers that used the old one-variable bundle: the shared commands
     * plus that variable's reporter.
     */
    fun variableSpecs(name: String, id: String): List<BlockSpec> =
        variableCommandSpecs(name) + variableReporterSpec(name, id)

    /**
     * The reusable list command / value blocks, created once in the palette. Their LIST field
     * is an ordinary dropdown showing [defaultName] initially; changing it picks any list.
     */
    fun listCommandSpecs(defaultName: String = "列表"): List<BlockSpec> {
        val field = listSelector(defaultName)
        return listOf(
            BlockSpec("data_addtolist", "lists", Shape.STACK,
                listOf(l("将"), t("ITEM", "thing"), l("加入"), field)),
            BlockSpec("data_deletealloflist", "lists", Shape.STACK,
                listOf(l("删除"), field, l("的全部项目"))),
            BlockSpec("data_insertatlist", "lists", Shape.STACK,
                listOf(l("在"), field, l("的第"), n("INDEX", "1"), l("项前插入"),
                    t("ITEM", "thing"))),
            BlockSpec("data_deleteoflist", "lists", Shape.STACK,
                listOf(l("删除"), field, l("的第"), n("INDEX", "1"), l("项"))),
            BlockSpec("data_replaceitemoflist", "lists", Shape.STACK,
                listOf(l("将"), field, l("的第"), n("INDEX", "1"), l("项替换为"),
                    t("ITEM", "thing"))),
            BlockSpec("data_itemoflist", "lists", Shape.REPORTER,
                listOf(field, l("的第"), n("INDEX", "1"), l("项")), connectsBelow = false),
            BlockSpec("data_itemnumoflist", "lists", Shape.REPORTER,
                listOf(field, l("中第一个"), t("ITEM", "thing"), l("的编号")),
                connectsBelow = false),
            BlockSpec("data_lengthoflist", "lists", Shape.REPORTER,
                listOf(field, l("的项目数")), connectsBelow = false),
            BlockSpec("data_listcontainsitem", "lists", Shape.BOOLEAN,
                listOf(field, l("包含"), t("ITEM", "thing"), l("?")), connectsBelow = false),
            BlockSpec("data_showlist", "lists", Shape.STACK,
                listOf(l("显示列表"), field)),
            BlockSpec("data_hidelist", "lists", Shape.STACK,
                listOf(l("隐藏列表"), field)),
            BlockSpec("data_listindexall", "lists", Shape.REPORTER,
                listOf(f("INDEX", "1")), connectsBelow = false),
            BlockSpec("data_listindexrandom", "lists", Shape.REPORTER,
                listOf(f("INDEX", "1")), connectsBelow = false),
        )
    }

    /** A round menu input holding a list reporter; a reporter can replace the menu. */
    private fun listSelector(defaultName: String) = Part.Input(
        "LIST", SlotKind.MENU, defaultName,
        menu = MenuDef("data_listcontents", "LIST", MenuSource.LIST, defaultName,
            FieldKind.LIST),
    )

    /** One list reporter: a plain pill with its name, never a dropdown. */
    fun listReporterSpec(name: String, id: String): BlockSpec =
        BlockSpec("data_listcontents", "lists", Shape.REPORTER,
            listOf(Part.Field("LIST", name, FieldKind.LIST, id, dropdown = false)),
            connectsBelow = false, checkboxInFlyout = true)

    /** Convenience for callers using the old one-list bundle. */
    fun listSpecs(name: String, id: String): List<BlockSpec> =
        listCommandSpecs(name) + listReporterSpec(name, id)
}
