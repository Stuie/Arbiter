package ie.stu.arbiter.text

import java.text.Normalizer
import java.util.Locale

/**
 * The full offset-preserving normalizer used to match quotes against chapter text and to hash text for the cache
 * (decision 0007, plan finding F23; mapping table in decision 0204).
 *
 * Applied in this order to each *segment* of the input (a code point plus the combining marks and conjoining
 * jamo that follow it, so NFKC composition never crosses a segment):
 * 1. **Typography first** for a segment that is a single known typographic character: curly, low, reversed,
 *    angled (guillemet) and prime quotes become `'` or `"`; every dash variant becomes `-`; `…` and `⋯` become
 *    `...`; variant brackets, braces and parentheses become ASCII; Unicode spaces become a space.
 * 2. Otherwise **NFKC** compatibility folding of the segment, then **case folding** (lower, upper, then lower in
 *    the root locale, so `ß` and `ẞ` both fold to `ss`), then the typography table again on every resulting character (this catches
 *    full-width forms that NFKC turns into ASCII quotes, and the like).
 * 3. Zero-width characters (ZWSP, ZWNJ, ZWJ, word joiner), BOM, soft hyphen, variation selectors and the
 *    combining grapheme joiner are **removed**.
 * 4. **Collapsing:** every run of whitespace (including newlines) becomes one space; leading and trailing
 *    whitespace is dropped; a run of dashes together with the whitespace around it becomes a single `-` with no
 *    spaces (`a — b`, `a--b` and `a - b` all become `a-b`).
 *
 * The result maps every normalized character back to the original range it came from (see [NormalizedText]):
 * expansions (`…` → `...`) map each output character to the whole source character, contractions (whitespace
 * and dash runs) map the single output character to the whole run, and removed characters map to nothing.
 *
 * Pure, deterministic and thread-safe.
 */
class TypographicNormalizer : TextNormalizer {

    override fun normalize(text: String): NormalizedText {
        val builder = NormalizedText.Builder(text)
        val out = Collapser(builder)
        val n = text.length
        var i = 0
        while (i < n) {
            val cp = text.codePointAt(i)
            var end = i + Character.charCount(cp)
            while (end < n) {
                val next = text.codePointAt(end)
                if (!attachesToPrevious(next)) break
                end += Character.charCount(next)
            }
            emitSegment(text, i, end, cp, out)
            i = end
        }
        return builder.build()
    }

    private fun emitSegment(text: String, start: Int, end: Int, firstCodePoint: Int, out: Collapser) {
        val single = end - start == Character.charCount(firstCodePoint)
        if (single) {
            if (firstCodePoint < 0x80) {
                // ASCII fast path: only case and whitespace/dash/quote classes matter.
                out.accept(foldAscii(firstCodePoint.toChar()), start, end)
                return
            }
            if (isRemoved(firstCodePoint)) return
            val direct = TYPOGRAPHY[firstCodePoint]
            if (direct != null) {
                for (c in direct) out.accept(c, start, end)
                return
            }
        }
        val segment = text.substring(start, end)
        val nfkc = if (Normalizer.isNormalized(segment, Normalizer.Form.NFKC)) segment
        else Normalizer.normalize(segment, Normalizer.Form.NFKC)
        // lower-upper-lower approximates full case folding: both ß and ẞ end up as "ss".
        val folded = nfkc.lowercase(Locale.ROOT).uppercase(Locale.ROOT).lowercase(Locale.ROOT)
        var k = 0
        while (k < folded.length) {
            val cp = folded.codePointAt(k)
            k += Character.charCount(cp)
            if (isRemoved(cp)) continue
            val mapped = TYPOGRAPHY[cp]
            if (mapped != null) {
                for (c in mapped) out.accept(c, start, end)
            } else if (cp < 0x10000) {
                out.accept(cp.toChar(), start, end)
            } else {
                val chars = Character.toChars(cp)
                for (c in chars) out.accept(c, start, end)
            }
        }
    }

    /**
     * Collapses whitespace and dash runs while appending to [builder]. Whitespace before a dash and after it is
     * absorbed into the dash's original range; other whitespace runs become one space (dropped at both ends).
     */
    private class Collapser(private val builder: NormalizedText.Builder) {
        private var wsStart = -1
        private var wsEnd = -1
        private var afterDash = false

        fun accept(c: Char, start: Int, end: Int) {
            when {
                isSpace(c) -> {
                    if (afterDash) {
                        builder.extendLast(end)
                    } else {
                        if (wsStart < 0) wsStart = start
                        wsEnd = end
                    }
                }

                c == '-' -> {
                    if (afterDash) {
                        builder.extendLast(end)
                    } else {
                        val from = if (wsStart >= 0) wsStart else start
                        wsStart = -1
                        builder.append('-', from, end)
                        afterDash = true
                    }
                }

                else -> {
                    if (wsStart >= 0) {
                        if (builder.length > 0) builder.append(' ', wsStart, wsEnd)
                        wsStart = -1
                    }
                    builder.append(c, start, end)
                    afterDash = false
                }
            }
        }
    }

    companion object {
        /** Typographic characters mapped before (and again after) NFKC; values are the replacement text. */
        private val TYPOGRAPHY: Map<Int, String> = buildMap {
            fun map(chars: String, to: String) {
                var k = 0
                while (k < chars.length) {
                    val cp = chars.codePointAt(k)
                    put(cp, to)
                    k += Character.charCount(cp)
                }
            }
            // Single quotes, apostrophes, primes and single guillemets.
            map("‘’‚‛′‵‹›ʼʻʹ`´＇❛❜", "'")
            // Double quotes, double primes and guillemets.
            map("“”„‟″‶«»〝〞〟＂❝❞", "\"")
            // Dashes and hyphens of every kind, and the minus sign.
            map("‐‑‒–—―−⸺⸻﹘﹣－⁃֊־〜", "-")
            // Ellipses.
            map("…⋯", "...")
            // Brackets, braces and parentheses.
            map("⁽₍❨❪﹙（⸨", "(")
            map("⁾₎❩❫﹚）⸩", ")")
            map("⁅❲〔【〖〘〚［⟦﹝", "[")
            map("⁆❳〕】〗〙〛］⟧﹞", "]")
            map("❴﹛｛", "{")
            map("❵﹜｝", "}")
            map("⟨〈〈❬❮", "<")
            map("⟩〉〉❭❯", ">")
        }

        /** True for characters that are dropped entirely. */
        internal fun isRemoved(cp: Int): Boolean = when (cp) {
            0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF, 0x00AD, 0x180E, 0x034F, 0x2061, 0x2062, 0x2063, 0x2064 -> true
            in 0xFE00..0xFE0F, in 0xE0100..0xE01EF -> true
            else -> false
        }

        internal fun isSpace(c: Char): Boolean = c.isWhitespace()

        /** Combining marks and conjoining jamo stay in the same segment as the code point before them. */
        private fun attachesToPrevious(cp: Int): Boolean {
            when (Character.getType(cp)) {
                Character.NON_SPACING_MARK.toInt(),
                Character.ENCLOSING_MARK.toInt(),
                Character.COMBINING_SPACING_MARK.toInt(),
                -> return !isRemoved(cp)
            }
            return cp in 0x1160..0x11FF || cp in 0xD7B0..0xD7FF
        }

        private fun foldAscii(c: Char): Char = when (c) {
            in 'A'..'Z' -> c + 32
            '`' -> '\''
            else -> c
        }
    }
}
