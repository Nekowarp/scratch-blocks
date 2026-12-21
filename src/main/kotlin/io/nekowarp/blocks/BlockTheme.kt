package io.nekowarp.blocks

/**
 * One block-colour scheme. Each instance carries the category shades and the text / field /
 * insertion-marker colours a theme's `blockColors` supplies; [Palette] points at the active one.
 *
 * Values are TurboWarp's three block-colour presets (`themes/blocks/three.js` merged over the
 * GUI defaults, `dark.js`, and `high-contrast.js`).
 */
open class BlockTheme(
    val id: String,
    val label: String,
    private val shades: Map<String, Triple<Int, Int, Int>>,
    val text: Int,
    val textField: Int,
    val textFieldText: Int,
    val arrow: Int,
    val insertionMarker: Int,
    val checkboxInactiveBackground: Int,
    val checkboxInactiveBorder: Int,
    val checkboxActiveBackground: Int,
    val checkboxActiveBorder: Int,
    val checkboxCheck: Int,
) {
    fun primaryOf(category: String): Int = shades[category]?.first ?: 0xFF888888.toInt()

    fun secondaryOf(category: String): Int = shades[category]?.second ?: 0xFF888888.toInt()

    fun tertiaryOf(category: String): Int = shades[category]?.third ?: 0xFF888888.toInt()

    /**
     * Maps an extension's declared colours onto this theme. The original theme keeps them as
     * declared (upstream only rewrites extension colours for non-default block themes).
     */
    open fun extensionShades(primary: Int, secondary: Int, tertiary: Int):
            Triple<Int, Int, Int> = Triple(primary, secondary, tertiary)
}

private fun clamp(value: Float, lower: Float, upper: Float): Float =
    maxOf(lower, minOf(upper, value))

/** [hex2hsv] from scratch-gui's tw-color-utils: h in 0..360, s/v in 0..100. */
private fun rgbToHsv(color: Int): Triple<Float, Float, Float> {
    val r = ((color shr 16) and 0xFF) / 255f
    val g = ((color shr 8) and 0xFF) / 255f
    val b = (color and 0xFF) / 255f
    val v = maxOf(r, g, b)
    val diff = v - minOf(r, g, b)
    if (diff == 0f) return Triple(0f, 0f, v * 100f)
    val s = diff / v
    fun diffc(c: Float) = ((v - c) / 6f) / diff + 0.5f
    var h = when (v) {
        r -> diffc(b) - diffc(g)
        g -> 1f / 3f + diffc(r) - diffc(b)
        else -> 2f / 3f + diffc(g) - diffc(r)
    }
    if (h < 0f) h += 1f else if (h > 1f) h -= 1f
    return Triple(h * 360f, s * 100f, v * 100f)
}

/** [hsv2hex] from tw-color-utils, rounded to the nearest byte. */
private fun hsvToRgb(h: Float, s: Float, v: Float): Int {
    val hh = h / 60f
    val ss = s / 100f
    val vv = v / 100f
    val hi = Math.floor(hh.toDouble()).toInt().let { ((it % 6) + 6) % 6 }
    val f = hh - Math.floor(hh.toDouble()).toFloat()
    val p = 255f * vv * (1f - ss)
    val q = 255f * vv * (1f - ss * f)
    val t = 255f * vv * (1f - ss * (1f - f))
    val top = 255f * vv
    val (r, g, b) = when (hi) {
        0 -> Triple(top, t, p)
        1 -> Triple(q, top, p)
        2 -> Triple(p, top, t)
        3 -> Triple(p, q, top)
        4 -> Triple(t, p, top)
        else -> Triple(top, p, q)
    }
    fun byte(x: Float): Int = Math.round(x).coerceIn(0, 255)
    return (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
}

private fun tuneColor(color: Int, convert: (Float, Float, Float) -> Triple<Float, Float, Float>): Int {
    val (h, s, v) = rgbToHsv(color)
    val (nh, ns, nv) = convert(h, s, v)
    return hsvToRgb(nh, ns, nv)
}

private fun shade(primary: Long, secondary: Long, tertiary: Long) =
    Triple(primary.toInt(), secondary.toInt(), tertiary.toInt())

/** scratch-gui `themes/blocks/three.js`: Scratch's original palette. */
object OriginalBlocksTheme : BlockTheme(
    id = "original",
    label = "原版",
    shades = mapOf(
        "motion" to shade(0xFF4C97FF, 0xFF4280D7, 0xFF3373CC),
        "looks" to shade(0xFF9966FF, 0xFF855CD6, 0xFF774DCB),
        "sound" to shade(0xFFCF63CF, 0xFFC94FC9, 0xFFBD42BD),
        "events" to shade(0xFFFFBF00, 0xFFE6AC00, 0xFFCC9900),
        "control" to shade(0xFFFFAB19, 0xFFEC9C13, 0xFFCF8B17),
        "sensing" to shade(0xFF5CB1D6, 0xFF47A8D1, 0xFF2E8EB8),
        "operators" to shade(0xFF59C059, 0xFF46B946, 0xFF389438),
        "variables" to shade(0xFFFF8C1A, 0xFFFF8000, 0xFFDB6E00),
        "lists" to shade(0xFFFF661A, 0xFFFF5500, 0xFFE64D00),
        "myblocks" to shade(0xFFFF6680, 0xFFFF4D6A, 0xFFE64D66),
        "pen" to shade(0xFF0FBD8C, 0xFF0DA57A, 0xFF0B8E69),
    ),
    text = 0xFFFFFFFF.toInt(),
    textField = 0xFFFFFFFF.toInt(),
    textFieldText = 0xFF575E75.toInt(),
    arrow = 0xFFFFFFFF.toInt(),
    insertionMarker = 0x33000000,
    checkboxInactiveBackground = 0xFFFFFFFF.toInt(),
    checkboxInactiveBorder = 0xFFC8C8C8.toInt(),
    checkboxActiveBackground = 0xFF4C97FF.toInt(),
    checkboxActiveBorder = 0xFF3373CC.toInt(),
    checkboxCheck = 0xFFFFFFFF.toInt(),
)

/** scratch-gui `themes/blocks/dark.js`: Dark (Beta). */
object DarkBlocksTheme : BlockTheme(
    id = "dark",
    label = "Dark (Beta)",
    shades = mapOf(
        "motion" to shade(0xFF0F1E33, 0xFF4C4C4C, 0xFF4C97FF),
        "looks" to shade(0xFF1E1433, 0xFF4C4C4C, 0xFF9966FF),
        "sound" to shade(0xFF291329, 0xFF4C4C4C, 0xFFCF63CF),
        "events" to shade(0xFF332600, 0xFF4C4C4C, 0xFFFFBF00),
        "control" to shade(0xFF332205, 0xFF4C4C4C, 0xFFFFAB19),
        "sensing" to shade(0xFF12232A, 0xFF4C4C4C, 0xFF5CB1D6),
        "operators" to shade(0xFF112611, 0xFF4C4C4C, 0xFF59C059),
        "variables" to shade(0xFF331C05, 0xFF4C4C4C, 0xFFFF8C1A),
        "lists" to shade(0xFF331405, 0xFF4C4C4C, 0xFFFF661A),
        "myblocks" to shade(0xFF33141A, 0xFF4C4C4C, 0xFFFF6680),
        "pen" to shade(0xFF03251C, 0xFF4C4C4C, 0xFF0FBD8C),
    ),
    text = 0xB3FFFFFF.toInt(),
    textField = 0xFF4C4C4C.toInt(),
    textFieldText = 0xFFE5E5E5.toInt(),
    arrow = 0xFFFFFFFF.toInt(),
    insertionMarker = 0x33CCCCCC,
    // themes/gui/dark.js blockColors overrides the inactive checkbox surface; the active
    // blue/white pair keeps the original defaults.
    checkboxInactiveBackground = 0xFF222222.toInt(),
    checkboxInactiveBorder = 0xFFC8C8C8.toInt(),
    checkboxActiveBackground = 0xFF4C97FF.toInt(),
    checkboxActiveBorder = 0xFF3373CC.toInt(),
    checkboxCheck = 0xFFFFFFFF.toInt(),
) {
    // themes/blocks/dark.js customExtensionColors: dark fill, fixed frame, declared primary
    // as the border colour -- so extension blocks join the dark "outlined" block skin.
    override fun extensionShades(primary: Int, secondary: Int, tertiary: Int):
            Triple<Int, Int, Int> {
        val fill = tuneColor(primary) { h, s, v -> Triple(h, s, maxOf(v - 70f, 20f)) }
        return Triple(fill, 0xFF4C4C4C.toInt(), primary)
    }
}

/** scratch-gui `themes/blocks/high-contrast.js` merged over the defaults. */
object HighContrastBlocksTheme : BlockTheme(
    id = "high-contrast",
    label = "高对比度",
    shades = mapOf(
        "motion" to shade(0xFF80B5FF, 0xFFB3D2FF, 0xFF3373CC),
        "looks" to shade(0xFFCCB3FF, 0xFFDDCCFF, 0xFF774DCB),
        "sound" to shade(0xFFE19DE1, 0xFFFFB3FF, 0xFFBD42BD),
        "events" to shade(0xFFFFD966, 0xFFFFECB3, 0xFFCC9900),
        "control" to shade(0xFFFFBE4C, 0xFFFFDA99, 0xFFCF8B17),
        "sensing" to shade(0xFF85C4E0, 0xFFAED8EA, 0xFF2E8EB8),
        "operators" to shade(0xFF7ECE7E, 0xFFB5E3B5, 0xFF389438),
        "variables" to shade(0xFFFFA54C, 0xFFFFCC99, 0xFFDB6E00),
        "lists" to shade(0xFFFF9966, 0xFFFFCAB0, 0xFFE64D00),
        "myblocks" to shade(0xFFFFB3BF, 0xFFFFCCCC, 0xFFE64D66),
        "pen" to shade(0xFF13ECAF, 0xFF75F0CD, 0xFF0B8E69),
    ),
    text = 0xFF000000.toInt(),
    textField = 0xFFFFFFFF.toInt(),
    textFieldText = 0xFF000000.toInt(),
    arrow = 0xFF000000.toInt(),
    insertionMarker = 0x33000000,
    checkboxInactiveBackground = 0xFFFFFFFF.toInt(),
    checkboxInactiveBorder = 0xFFC8C8C8.toInt(),
    checkboxActiveBackground = 0xFF4C97FF.toInt(),
    checkboxActiveBorder = 0xFF3373CC.toInt(),
    checkboxCheck = 0xFFFFFFFF.toInt(),
) {
    // themes/blocks/high-contrast.js customExtensionColors.
    override fun extensionShades(primary: Int, secondary: Int, tertiary: Int):
            Triple<Int, Int, Int> {
        val outPrimary = tuneColor(primary) { h, s, v ->
            Triple(h, clamp(s - 20f, 0f, 50f), clamp(v + 20f, 80f, 100f))
        }
        val outSecondary = tuneColor(primary) { h, s, v ->
            Triple(h, clamp(s - 40f, 0f, 50f), clamp(v + 20f, 80f, 100f))
        }
        val outTertiary = tuneColor(primary) { h, s, v ->
            Triple(h, s, clamp(v - 20f, 0f, 100f))
        }
        return Triple(outPrimary, outSecondary, outTertiary)
    }
}
