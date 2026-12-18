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

enum class SlotKind { TEXT, NUMBER, BOOLEAN, REPORT, SUBSTACK, MENU }

enum class FieldKind { MENU, VARIABLE, LIST, BROADCAST }

/** Where a menu shadow's value comes from when a block is created from the palette. */
enum class MenuSource { LITERAL, COSTUME, SOUND, BACKDROP, BROADCAST }

/** A menu slot's shadow block: its opcode, the field it carries, and where the value comes from. */
data class MenuDef(
    val shadowOpcode: String,
    val field: String,
    val from: MenuSource,
    val default: String = "",
    val fieldKind: FieldKind = FieldKind.MENU,
)

sealed interface Part {
    data class Label(val text: String) : Part
    data class Input(
        val name: String,
        val kind: SlotKind,
        val default: String = "",
        val menu: MenuDef? = null,
    ) : Part

    data class Field(
        val name: String,
        val default: String = "",
        val kind: FieldKind = FieldKind.MENU,
        /** Set for the per-variable / per-list palette entries, which name one entity. */
        val id: String? = null,
    ) : Part
}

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
) {
    val hasSubstack: Boolean get() = substacks.isNotEmpty()
}

object Palette {

    /** Category id -> label and Scratch colour. */
    val categories: List<Triple<String, String, Int>> = listOf(
        Triple("motion", "运动", 0xFF4C97FF.toInt()),
        Triple("looks", "外观", 0xFF9966FF.toInt()),
        Triple("sound", "声音", 0xFFCF63CF.toInt()),
        Triple("events", "事件", 0xFFFFBF00.toInt()),
        Triple("control", "控制", 0xFFFFAB19.toInt()),
        Triple("sensing", "侦测", 0xFF5CB1D6.toInt()),
        Triple("operators", "运算", 0xFF59C059.toInt()),
        Triple("variables", "变量", 0xFFFF8C1A.toInt()),
        Triple("lists", "列表", 0xFFFF661A.toInt()),
        Triple("pen", "画笔", 0xFF0FBD8C.toInt()),
    )

    /** primary, secondary, tertiary -- scratch-blocks `core/colours.js`. */
    private val shades: Map<String, Triple<Int, Int, Int>> = mapOf(
        "motion" to Triple(0xFF4C97FF.toInt(), 0xFF4280D7.toInt(), 0xFF3373CC.toInt()),
        "looks" to Triple(0xFF9966FF.toInt(), 0xFF855CD6.toInt(), 0xFF774DCB.toInt()),
        "sound" to Triple(0xFFCF63CF.toInt(), 0xFFC94FC9.toInt(), 0xFFBD42BD.toInt()),
        "events" to Triple(0xFFFFBF00.toInt(), 0xFFE6AC00.toInt(), 0xFFCC9900.toInt()),
        "control" to Triple(0xFFFFAB19.toInt(), 0xFFEC9C13.toInt(), 0xFFCF8B17.toInt()),
        "sensing" to Triple(0xFF5CB1D6.toInt(), 0xFF47A8D1.toInt(), 0xFF2E8EB8.toInt()),
        "operators" to Triple(0xFF59C059.toInt(), 0xFF46B946.toInt(), 0xFF389438.toInt()),
        "variables" to Triple(0xFFFF8C1A.toInt(), 0xFFFF8000.toInt(), 0xFFDB6E00.toInt()),
        "lists" to Triple(0xFFFF661A.toInt(), 0xFFFF5500.toInt(), 0xFFE64D00.toInt()),
        "pen" to Triple(0xFF0FBD8C.toInt(), 0xFF0DA57A.toInt(), 0xFF0B8E69.toInt()),
    )

    fun colorOf(category: String): Int = primaryOf(category)

    fun primaryOf(category: String): Int = shades[category]?.first ?: 0xFF888888.toInt()

    fun secondaryOf(category: String): Int = shades[category]?.second ?: 0xFF888888.toInt()

    fun tertiaryOf(category: String): Int = shades[category]?.third ?: 0xFF888888.toInt()

    /** `Colours.textField`: the shadow blocks that hold a text or number field are white. */
    const val TEXT_FIELD = 0xFFFFFFFF.toInt()

    /** `Colours.textFieldText`: ...and their text is the grey the toolbox uses. */
    const val TEXT_FIELD_TEXT = 0xFF575E75.toInt()

    fun labelOf(category: String): String =
        categories.firstOrNull { it.first == category }?.second ?: category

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

    private fun boolBlock(cat: String, op: String, vararg parts: Part) =
        BlockSpec(op, cat, Shape.BOOLEAN, parts.toList(), connectsBelow = false)

    // ------------------------------------------------------------------ static palette

    /** The palette, category by category. Variable and list entries are added per project. */
    val specs: List<BlockSpec> = listOf(
        // ---- motion
        stack("motion", "motion_movesteps", l("移动"), n("STEPS", "10"), l("步")),
        stack("motion", "motion_turnright", l("右转"), n("DEGREES", "15"), l("度")),
        stack("motion", "motion_turnleft", l("左转"), n("DEGREES", "15"), l("度")),
        stack("motion", "motion_gotoxy", l("移到 x:"), n("X", "0"), l(" y:"), n("Y", "0")),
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
        stack("motion", "motion_setrotationstyle", l("将旋转方式设为"), f("STYLE", "left-right")),
        cap("motion", "motion_ifonedgebounce", l("碰到边缘就反弹")),
        rep("motion", "motion_xposition", l("x 坐标")),
        rep("motion", "motion_yposition", l("y 坐标")),
        rep("motion", "motion_direction", l("方向")),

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
        stack("looks", "looks_seteffectto", l("将"), f("EFFECT", "COLOR"), l("特效设定为"),
            n("VALUE", "25")),
        stack("looks", "looks_changeeffectby", l("将"), f("EFFECT", "COLOR"), l("特效增加"),
            n("CHANGE", "25")),
        stack("looks", "looks_cleargraphiceffects", l("清除图形特效")),
        stack("looks", "looks_switchcostumeto", l("换成"), menu("COSTUME", costume())),
        stack("looks", "looks_nextcostume", l("下一个造型")),
        stack("looks", "looks_switchbackdropto", l("换成背景"), menu("BACKDROP", backdrop())),
        stack("looks", "looks_nextbackdrop", l("下一个背景")),
        stack("looks", "looks_gotofrontback", l("移到最"), f("FRONT_BACK", "front")),
        stack("looks", "looks_goforwardbackwardlayers", l("将图层"), f("FORWARD_BACKWARD", "forward"),
            l("移动"), n("NUM", "1"), l("层")),
        rep("looks", "looks_size", l("大小")),
        rep("looks", "looks_costumenumbername", l("造型"), f("NUMBER_NAME", "number")),
        rep("looks", "looks_backdropnumbername", l("背景"), f("NUMBER_NAME", "number")),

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
        rep("sound", "sound_volume", l("音量")),

        // ---- events
        hat("events", "event_whenflagclicked", l("当绿旗被点击")),
        hat("events", "event_whenkeypressed", l("当按下"), f("KEY_OPTION", "space"), l("键")),
        hat("events", "event_whenthisspriteclicked", l("当角色被点击")),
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
        stack("control", "control_stop", l("停止"), f("STOP_OPTION", "all")),

        // ---- sensing
        boolBlock("sensing", "sensing_touchingobject", l("碰到"),
            menu("TOUCHINGOBJECTMENU", MenuDef("sensing_touchingobjectmenu",
                "TOUCHINGOBJECTMENU", MenuSource.LITERAL, "_mouse_"))),
        boolBlock("sensing", "sensing_keypressed", l("按下"), f("KEY_OPTION", "space"), l("键?")),
        boolBlock("sensing", "sensing_mousedown", l("按下鼠标?")),
        rep("sensing", "sensing_mousex", l("鼠标的x坐标")),
        rep("sensing", "sensing_mousey", l("鼠标的y坐标")),
        rep("sensing", "sensing_timer", l("计时器")),
        stack("sensing", "sensing_resettimer", l("计时器归零")),
        // sensing_askandwait is not in the palette: the compiler refuses it (no promise UI yet).
        rep("sensing", "sensing_answer", l("回答")),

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

    fun spec(opcode: String): BlockSpec? = byOpcode[opcode]

    /**
     * Palette entries for one variable: `set`, `change`, `show`, `hide` and the reporter.
     * The field is bound to [id] so dragging one out never asks which variable it meant.
     */
    fun variableSpecs(name: String, id: String): List<BlockSpec> {
        val field = Part.Field("VARIABLE", name, FieldKind.VARIABLE, id)
        return listOf(
            BlockSpec("data_setvariableto", "variables", Shape.STACK,
                listOf(l("将"), field, l("设为"), t("VALUE", "0"))),
            BlockSpec("data_changevariableby", "variables", Shape.STACK,
                listOf(l("将"), field, l("增加"), n("VALUE", "1"))),
            BlockSpec("data_showvariable", "variables", Shape.STACK,
                listOf(l("显示变量"), field)),
            BlockSpec("data_hidevariable", "variables", Shape.STACK,
                listOf(l("隐藏变量"), field)),
            BlockSpec("data_variable", "variables", Shape.REPORTER, listOf(field),
                connectsBelow = false),
        )
    }

    /** Palette entries for one list. */
    fun listSpecs(name: String, id: String): List<BlockSpec> {
        val field = Part.Field("LIST", name, FieldKind.LIST, id)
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
            BlockSpec("data_listcontents", "lists", Shape.REPORTER, listOf(field),
                connectsBelow = false),
        )
    }
}
