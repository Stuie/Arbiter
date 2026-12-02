package ie.stu.arbiter.text

import ie.stu.arbiter.model.TextSpan
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TypographicNormalizerTest {

    private val normalizer = TypographicNormalizer()

    private fun norm(text: String) = normalizer.normalize(text).normalized

    @Test
    fun `curly, low, reversed, prime and angled quotes become ASCII`() {
        assertEquals("\"hello,\" she said", norm("“Hello,” she said"))
        assertEquals("'tis 'quoted' 'low' \"low\"", norm("’Tis ‘quoted’ ‚low‛ „low‟"))
        assertEquals("5' 6\" ' \"", norm("5′ 6″ ‵ ‶"))
        assertEquals("\"guillemets\" 'single'", norm("«guillemets» ‹single›"))
        assertEquals("don't don't don't", norm("don’t donʼt don`t"))
        assertEquals("\"full\" 'width'", norm("＂full＂ ＇width＇"))
    }

    @Test
    fun `every dash variant becomes a hyphen and dash runs collapse with their spaces`() {
        for (dash in listOf("-", "‐", "‑", "‒", "–", "—", "―", "−", "⸺", "⸻", "－", "﹣")) {
            assertEquals("a-b", norm("a${dash}b"), "dash U+%04X".format(dash[0].code))
            assertEquals("a-b", norm("a $dash b"), "spaced dash U+%04X".format(dash[0].code))
        }
        assertEquals("dawn-without you", norm("dawn -- without you"))
        assertEquals("dawn-without you", norm("dawn---without you"))
        assertEquals("dawn-without", norm("dawn —\n— without"))
        assertEquals("well-known", norm("well-known"))
    }

    @Test
    fun `ellipses expand to three dots`() {
        assertEquals("wait... what", norm("Wait… what"))
        assertEquals("a...b", norm("a⋯b"))
    }

    @Test
    fun `variant brackets, braces and parentheses become ASCII`() {
        assertEquals("(a) [b] {c} <d>", norm("（a） ［b］ ｛c｝ 〈d〉"))
        assertEquals("[note] [x] (y)", norm("【note】 〔x〕 ⁽y⁾"))
    }

    @Test
    fun `unicode spaces become one space and whitespace runs collapse, trimmed`() {
        assertEquals("a b c d e f", norm("  a\u00A0b\u2009c\u3000d\n\n\te\u202F\u2007f  "))
        assertEquals("one two", norm("one\r\n\r\ntwo"))
    }

    @Test
    fun `zero-width characters, BOM, soft hyphen and variation selectors are removed`() {
        assertEquals("abcdefg", norm("\uFEFFa\u200Bb\u200Cc\u200Dd\u2060e\u00ADf\uFE0Fg"))
    }

    @Test
    fun `NFKC compatibility folding and case folding apply`() {
        assertEquals("fine office", norm("ﬁne OFFICE"))
        assertEquals("strasse", norm("STRAẞE"))
        assertEquals("strasse", norm("straße"))
        assertEquals("abc 123", norm("ＡＢＣ １２３"))
        assertEquals("café", norm("CAFE\u0301"))
        assertEquals(norm("café"), norm("cafe\u0301"))
    }

    @Test
    fun `surrogate pairs pass through`() {
        assertEquals("rocket 🚀 go", norm("Rocket 🚀 go"))
    }

    @Test
    fun `offsets map expansions, contractions and removals back to the original`() {
        val original = "He said—“wait…”\u200B now"
        val nt = normalizer.normalize(original)
        assertEquals("he said-\"wait...\" now", nt.normalized)

        val dash = nt.normalized.indexOf('-')
        assertEquals("—", nt.toOriginal(TextSpan(dash, dash + 1)).substringOf(original))

        val dots = nt.normalized.indexOf("...")
        assertEquals("…", nt.toOriginal(TextSpan(dots + 1, dots + 2)).substringOf(original))
        assertEquals("…", nt.toOriginal(TextSpan(dots, dots + 3)).substringOf(original))

        val now = nt.normalized.indexOf("now")
        assertEquals("now", nt.toOriginal(TextSpan(now, now + 3)).substringOf(original))
        assertEquals(original, nt.toOriginal(TextSpan(0, nt.length)).substringOf(original))
    }

    @Test
    fun `dash spans cover the surrounding spaces in the original`() {
        val original = "dawn — without"
        val nt = normalizer.normalize(original)
        assertEquals("dawn-without", nt.normalized)
        assertEquals(" — ", nt.toOriginal(TextSpan(4, 5)).substringOf(original))
    }

    @Test
    fun `normalization is deterministic`() {
        val text = "“You’re late,” said Mara—“the caravan left…”"
        assertEquals(norm(text), norm(String(text.toCharArray())))
    }

    @Test
    fun `property - spans always slice valid substrings that normalize back`() {
        val alphabet = listOf(
            "a", "B", "z", " ", "\n", "\t", "\u00A0", "“", "”", "‘", "’", "'", "\"", "—", "–", "-", "…", ".",
            "\u200B", "\u00AD", "\uFEFF", "ß", "ﬁ", "Ａ", "（", "）", "e\u0301", "\u0301", "🚀", "«", "x",
        )
        val random = Random(20261201)
        repeat(400) {
            val original = buildString { repeat(random.nextInt(0, 24)) { append(alphabet[random.nextInt(alphabet.size)]) } }
            val nt = normalizer.normalize(original)
            for (start in 0..nt.length) {
                for (end in start..nt.length) {
                    val mapped = nt.toOriginal(TextSpan(start, end))
                    assertTrue(mapped.start in 0..mapped.end && mapped.end <= original.length, "span $mapped in '$original'")
                    val slice = mapped.substringOf(original)
                    if (mapped.start in 1 until original.length) assertTrue(!original[mapped.start].isLowSurrogate(), "split surrogate in '$original'")
                    if (end > start) {
                        val expected = nt.normalized.substring(start, end).trim()
                        val renormalized = normalizer.normalize(slice).normalized
                        assertTrue(
                            renormalized.contains(expected),
                            "'$slice' (from '$original') normalizes to '$renormalized', expected to contain '$expected'",
                        )
                    }
                }
            }
        }
    }
}
