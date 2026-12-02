package ie.stu.arbiter.text

import ie.stu.arbiter.model.TextSpan
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NormalizedTextTest {

    @Test
    fun `identity maps every index to itself`() {
        val nt = NormalizedText.identity("hello")
        assertEquals("hello", nt.normalized)
        assertEquals(TextSpan(1, 4), nt.toOriginal(TextSpan(1, 4)))
        assertEquals(TextSpan(5, 5), nt.toOriginal(TextSpan(5, 5)))
    }

    @Test
    fun `expansion maps any part of the expanded output to the whole source char`() {
        // "a…b" -> "a...b"
        val original = "a…b"
        val nt = NormalizedText.Builder(original)
            .appendOriginal(0, 1)
            .append("...", 1, 2)
            .appendOriginal(2, 3)
            .build()

        assertEquals("a...b", nt.normalized)
        assertEquals(TextSpan(1, 2), nt.toOriginal(TextSpan(2, 3)))       // the middle dot -> the ellipsis
        assertEquals(TextSpan(0, 3), nt.toOriginal(TextSpan(0, 5)))       // everything
        assertEquals("…b", nt.toOriginal(TextSpan(3, 5)).substringOf(original))
    }

    @Test
    fun `contraction maps the single output char to the whole source run`() {
        // "a -- b" -> "a-b": the dash and its spaces collapse into one char
        val original = "a -- b"
        val nt = NormalizedText.Builder(original)
            .appendOriginal(0, 1)
            .append('-', 1, 5)
            .appendOriginal(5, 6)
            .build()

        assertEquals("a-b", nt.normalized)
        assertEquals(TextSpan(1, 5), nt.toOriginal(TextSpan(1, 2)))
        assertEquals(original, nt.toOriginal(TextSpan(0, 3)).substringOf(original))
    }

    @Test
    fun `dropped chars are excluded at the edges of a span`() {
        // zero-width space dropped: "a​b" -> "ab"
        val original = "a​b"
        val nt = NormalizedText.Builder(original).appendOriginal(0, 1).appendOriginal(2, 3).build()

        assertEquals("ab", nt.normalized)
        assertEquals(TextSpan(2, 3), nt.toOriginal(TextSpan(1, 2)))
        assertEquals(TextSpan(0, 3), nt.toOriginal(TextSpan(0, 2)))
    }

    @Test
    fun `empty spans map to positions`() {
        val nt = NormalizedText.Builder("xyz").appendOriginal(1, 3).build() // "yz"
        assertEquals(TextSpan(1, 1), nt.toOriginal(TextSpan(0, 0)))
        assertEquals(TextSpan(3, 3), nt.toOriginal(TextSpan(2, 2)))
        assertEquals(TextSpan(0, 0), NormalizedText.Builder("   ").build().toOriginal(TextSpan(0, 0)))
    }

    @Test
    fun `builder helpers extend and drop`() {
        val b = NormalizedText.Builder("ab  ")
        b.appendOriginal(0, 2).append(' ', 2, 3).extendLast(4)
        assertEquals(' ', b.lastChar)
        b.dropLast()
        val nt = b.build()
        assertEquals("ab", nt.normalized)
        assertEquals(2, nt.length)
        assertEquals(1, nt.originalStart(1))
        assertEquals(2, nt.originalEnd(1))
    }

    @Test
    fun `constructor rejects inconsistent maps`() {
        assertFailsWith<IllegalArgumentException> { NormalizedText("ab", "ab", intArrayOf(0), intArrayOf(1)) }
        assertFailsWith<IllegalArgumentException> { NormalizedText("ab", "ab", intArrayOf(0, 1), intArrayOf(1, 3)) }
        assertFailsWith<IllegalArgumentException> { NormalizedText("ab", "ab", intArrayOf(1, 0), intArrayOf(2, 1)) }
        assertFailsWith<IllegalArgumentException> { NormalizedText("ab", "a", intArrayOf(1), intArrayOf(0)) }
    }

    @Test
    fun `toOriginal rejects spans outside the normalized text`() {
        val nt = NormalizedText.identity("abc")
        assertFailsWith<IllegalArgumentException> { nt.toOriginal(TextSpan(1, 4)) }
    }

    @Test
    fun `property - TypographicNormalizer spans always slice valid substrings`() {
        val alphabet = "ab \n\t “”XY.'"
        val random = Random(1234)
        val normalizer = TypographicNormalizer()
        repeat(500) {
            val original = String(CharArray(random.nextInt(0, 30)) { alphabet[random.nextInt(alphabet.length)] })
            val nt = normalizer.normalize(original)
            for (start in 0..nt.length) {
                for (end in start..nt.length) {
                    val mapped = nt.toOriginal(TextSpan(start, end))
                    assertTrue(mapped.end <= original.length, "span $mapped outside '$original'")
                    val slice = mapped.substringOf(original) // must not throw
                    if (end > start) {
                        // The mapped original slice normalizes to (at least) the normalized slice; normalizing a
                        // slice on its own trims edge whitespace, so compare trimmed forms.
                        val expected = nt.normalized.substring(start, end).trim()
                        assertTrue(
                            normalizer.normalize(slice).normalized.contains(expected),
                            "'$slice' from '$original' should normalize to contain '$expected'",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `TypographicNormalizer folds case, quotes and whitespace`() {
        val nt = TypographicNormalizer().normalize("  “Hello,”  she\nsaid’s  ")
        assertEquals("\"hello,\" she said's", nt.normalized)
    }

    @Test
    fun `TolerantQuoteLocator finds quotes despite typography, case and line breaks`() {
        val text = "Mara looked up.\n\n“You’re late,” she said.\nThe caravan had gone."
        val locator = TolerantQuoteLocator()

        val span = locator.locate("\"you're LATE,\" she said. The caravan", text)!!

        assertEquals("“You’re late,” she said.\nThe caravan", span.substringOf(text))
    }

    @Test
    fun `TolerantQuoteLocator returns null for absent or blank quotes`() {
        val locator = TolerantQuoteLocator()
        assertNull(locator.locate("not in the text", "Some text."))
        assertNull(locator.locate("   ", "Some text."))
    }
}
