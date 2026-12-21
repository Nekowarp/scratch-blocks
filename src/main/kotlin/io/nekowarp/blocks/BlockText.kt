package io.nekowarp.blocks

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Font
import org.jetbrains.skia.Paint

/**
 * Mixed-script block text: CJK run with the block's Chinese face, everything else with the
 * Latin face (Consolas). Layout measures the same runs the painter draws, so block widths and
 * the glyphs inside them stay in step.
 */
internal object BlockText {

    private fun isCjk(cp: Int): Boolean =
        cp in 0x2E80..0x2FFF ||        // radicals / Kangxi
        cp in 0x3000..0x303F ||        // CJK punctuation
        cp in 0x3040..0x30FF ||        // kana
        cp in 0x3100..0x312F ||
        cp in 0x31A0..0x31BF ||
        cp in 0x31F0..0x31FF ||
        cp in 0x3400..0x4DBF ||        // extension A
        cp in 0x4E00..0x9FFF ||        // unified ideographs
        cp in 0xAC00..0xD7AF ||        // Hangul
        cp in 0xF900..0xFAFF ||        // compatibility ideographs
        cp in 0xFE30..0xFE4F ||
        cp in 0xFF00..0xFFEF ||        // full-width forms
        cp in 0x20000..0x3FFFF

    private inline fun forEachRun(text: String, action: (String, Boolean) -> Unit) {
        if (text.isEmpty()) return
        var start = 0
        var currentCjk = isCjk(text.codePointAt(0))
        var i = Character.charCount(text.codePointAt(0))
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val nextCjk = isCjk(cp)
            if (nextCjk != currentCjk) {
                action(text.substring(start, i), currentCjk)
                start = i
                currentCjk = nextCjk
            }
            i += Character.charCount(cp)
        }
        action(text.substring(start), currentCjk)
    }

    fun width(text: String, cjk: Font, latin: Font): Float {
        if (text.isEmpty()) return 0f
        var total = 0f
        forEachRun(text) { run, cjkRun ->
            total += (if (cjkRun) cjk else latin).measureTextWidth(run)
        }
        return total
    }

    fun draw(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        cjk: Font,
        latin: Font,
        paint: Paint,
    ): Float {
        var at = x
        forEachRun(text) { run, cjkRun ->
            val font = if (cjkRun) cjk else latin
            canvas.drawString(run, at, y, font, paint)
            at += font.measureTextWidth(run)
        }
        return at
    }
}
