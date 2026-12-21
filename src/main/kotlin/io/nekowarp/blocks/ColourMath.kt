package io.nekowarp.blocks

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Scratch colour-field conversions: `#rrggbb` strings and HSV (`h` in 0..360, `s` / `v` in 0..1).
 *
 * The field stores hex strings while the picker works in hue/saturation/brightness, so both the
 * block painter and the GUI picker share one conversion instead of each rounding its own way.
 */
object ColourMath {

    data class Hsv(val hue: Float, val saturation: Float, val value: Float)

    /** Parses `#rgb` or `#rrggbb` (case-insensitive) into opaque ARGB, or null when malformed. */
    fun parse(hex: String): Int? {
        val raw = hex.trim().removePrefix("#")
        val digits = when (raw.length) {
            3 -> buildString { for (ch in raw) append(ch).append(ch) }
            6 -> raw
            else -> return null
        }
        if (digits.any { it.digitToIntOrNull(16) == null }) return null
        return (0xFF shl 24) or digits.toInt(16)
    }

    /** Canonical lowercase `#rrggbb`, or null when [hex] is not a colour. */
    fun normalize(hex: String): String? = parse(hex)?.let(::toHex)

    fun toHex(argb: Int): String =
        "#%06x".format(argb and 0xFFFFFF)

    fun toHsv(argb: Int): Hsv {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        if (delta == 0f) return Hsv(0f, 0f, max)
        val hue = when (max) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        val wrapped = ((hue % 360f) + 360f) % 360f
        return Hsv(wrapped, delta / max, max)
    }

    fun hexToHsv(hex: String): Hsv? = parse(hex)?.let(::toHsv)

    fun hsvToArgb(hsv: Hsv): Int {
        val hue = ((hsv.hue % 360f) + 360f) % 360f
        val s = hsv.saturation.coerceIn(0f, 1f)
        val v = hsv.value.coerceIn(0f, 1f)
        val c = v * s
        val hp = hue / 60f
        val x = c * (1f - abs((hp % 2f) - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            hp < 1f -> Triple(c, x, 0f)
            hp < 2f -> Triple(x, c, 0f)
            hp < 3f -> Triple(0f, c, x)
            hp < 4f -> Triple(0f, x, c)
            hp < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun byte(channel: Float): Int = ((channel + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (byte(r1) shl 16) or (byte(g1) shl 8) or byte(b1)
    }

    fun hsvToHex(hsv: Hsv): String = toHex(hsvToArgb(hsv))
}
