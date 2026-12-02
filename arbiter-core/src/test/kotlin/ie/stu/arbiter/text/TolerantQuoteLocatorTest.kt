package ie.stu.arbiter.text

import ie.stu.arbiter.testing.TestChapters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TolerantQuoteLocatorTest {

    private val locator = TolerantQuoteLocator()
    private val text = TestChapters.SAMPLE_TEXT

    private fun found(quote: String, inText: String = text): String {
        val span = assertNotNull(locator.locate(quote, inText), "quote not found: $quote")
        return span.substringOf(inText)
    }

    @Test
    fun `exact quotes are found in original coordinates`() {
        assertEquals("pushed open the tavern door", found("pushed open the tavern door"))
    }

    @Test
    fun `straight quotes, hyphens, dots and case match the author's typography`() {
        assertEquals(
            "“You’re late,” said Mara",
            found("\"you're late,\" SAID Mara"),
        )
        assertEquals("dawn—without you.", found("dawn--without you."))
        assertEquals("dawn—without you.", found("dawn - without you."))
        assertEquals("catch it… eventually", found("catch it... eventually"))
    }

    @Test
    fun `quotes may span paragraph breaks`() {
        assertEquals("eventually.”\n\n* * *\n\nBy nightfall", found("eventually.\" * * * By nightfall"))
    }

    @Test
    fun `surrounding quotation marks and leading or trailing ellipses are ignored`() {
        assertEquals("Renick was alone on the north road", found("\"...Renick was alone on the north road...\""))
        assertEquals("Renick was alone on the north road", found("'Renick was alone on the north road'"))
        assertEquals("He sat down heavily.", found("…He sat down heavily."))
        assertEquals("He sat down heavily", found("…He sat down heavily,"))
    }

    @Test
    fun `elided quotes match their parts in order within a window`() {
        val span = found("Renick Val wiped the sweat ... the tavern door")
        assertEquals("Renick Val wiped the sweat from his forehead and pushed open the tavern door", span)
        assertNotNull(locator.locate("Renick Val wiped the sweat [...] pushed open", text))
        assertNotNull(locator.locate("Renick Val wiped the sweat (…) pushed open", text))
    }

    @Test
    fun `elided parts out of order or too far apart are not matched`() {
        assertNull(locator.locate("the tavern door ... Renick Val wiped the sweat", text))
        val far = "Start of the long passage here. " + "filler words ".repeat(80) + "and the end of it."
        assertNull(locator.locate("Start of the long passage ... the end of it", far))
        val near = "Start of the long passage here. " + "filler words ".repeat(10) + "and the end of it."
        assertNotNull(locator.locate("Start of the long passage ... the end of it", near))
    }

    @Test
    fun `long near-verbatim quotes match fuzzily`() {
        // one word misremembered in a 70+ character quote
        val quote = "Renick Val wiped the sweat off his forehead and pushed open the tavern door"
        assertEquals(
            "Renick Val wiped the sweat from his forehead and pushed open the tavern door",
            found(quote),
        )
    }

    @Test
    fun `paraphrases and short inexact quotes are rejected`() {
        assertNull(locator.locate("Renick mopped his brow before shoving through the inn's entrance", text))
        assertNull(locator.locate("the tavern doors", text))
        assertNull(locator.locate("Mara was late", text))
    }

    @Test
    fun `blank quotes are never found`() {
        assertNull(locator.locate("   ", text))
        assertNull(locator.locate("\"…\"", text))
    }

    @Test
    fun `thresholds are the documented constants`() {
        assertEquals(40, TolerantQuoteLocator.FUZZY_MIN_QUOTE_LENGTH)
        assertEquals(0.90, TolerantQuoteLocator.FUZZY_MIN_SIMILARITY)
        assertEquals(600, TolerantQuoteLocator.ELISION_MAX_GAP)
        assertEquals(12, TolerantQuoteLocator.ELISION_MIN_TOTAL_LENGTH)
        assertEquals(1000, TolerantQuoteLocator.FUZZY_MAX_QUOTE_LENGTH)
    }

    @Test
    fun `locating several quotes in one text reuses the normalized text and stays correct`() {
        val other = "A different text entirely, with a different door."
        assertEquals("different door", found("different door", other))
        assertEquals("tavern door", found("tavern door"))
        assertEquals("different door", found("different door", other))
    }

    @Test
    fun `found spans are never empty and lie within the text`() {
        for (quote in listOf("Renick", "* * *", "…", "late,”", "north road")) {
            val span = locator.locate(quote, text) ?: continue
            assertTrue(span.start < span.end && span.end <= text.length, "$quote -> $span")
        }
    }
}
