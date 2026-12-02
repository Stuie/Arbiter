package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.Evidence
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.text.QuoteLocator
import ie.stu.arbiter.text.TolerantQuoteLocator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvidenceVerifierTest {

    private val chapter = TestChapters.chapter()
    private val whole = ScopedText.whole(chapter)
    private val verifier = EvidenceVerifier(TolerantQuoteLocator())

    private fun result(
        status: VerificationStatus,
        vararg quotes: String,
        category: ContractCategory = ContractCategory.MUST_OCCUR,
        note: String? = null,
    ) = VerificationResult(
        contract = TestContracts.contract("${category.key}[0]", category = category),
        status = status,
        confidence = Confidence.HIGH,
        evidence = quotes.map(Evidence::unverified),
        note = note,
    )

    @Test
    fun `located quotes become verified evidence with chapter spans`() {
        val checked = verifier.verify(result(VerificationStatus.SATISFIED, "you're late,"), whole)

        val evidence = checked.evidence.single()
        assertTrue(evidence.verified)
        assertEquals("You’re late,", evidence.span!!.substringOf(chapter.text))
        assertEquals("you're late,", evidence.quote, "the quote is kept as the model wrote it")
        assertEquals(Confidence.HIGH, checked.confidence)
        assertNull(checked.note)
    }

    @Test
    fun `a supported verdict whose quotes are not in the text is downgraded to low with a note`() {
        for (status in listOf(VerificationStatus.SATISFIED, VerificationStatus.PARTIAL)) {
            val checked = verifier.verify(result(status, "a dragon descended", note = "Seen."), whole)

            assertEquals(Confidence.LOW, checked.confidence, "$status")
            assertFalse(checked.evidence.single().verified)
            assertEquals(
                "Seen. Arbiter: none of the quoted evidence was found in the text, so confidence was lowered to low.",
                checked.note,
            )
            assertEquals(status, checked.status, "the verdict itself is not changed")
        }
    }

    @Test
    fun `contradicted without a quote found in the text is reported as not found`() {
        for (category in listOf(ContractCategory.MUST_OCCUR, ContractCategory.STATE_AFTER, ContractCategory.OUTLINE)) {
            val unquoted = verifier.verify(result(VerificationStatus.VIOLATED, category = category), whole)
            assertEquals(VerificationStatus.NOT_FOUND, unquoted.status, "$category")
            assertEquals(Confidence.LOW, unquoted.confidence)
            assertTrue(unquoted.note!!.contains("reported as not found"), unquoted.note)

            val misquoted = verifier.verify(result(VerificationStatus.VIOLATED, "a dragon descended", category = category), whole)
            assertEquals(VerificationStatus.NOT_FOUND, misquoted.status)
            assertEquals(listOf("a dragon descended"), misquoted.evidence.map { it.quote }, "the unverified quote is still shown")
        }

        val quoted = verifier.verify(result(VerificationStatus.VIOLATED, "He sat down heavily."), whole)
        assertEquals(VerificationStatus.VIOLATED, quoted.status, "a contradiction the text shows stays")
        assertEquals(Confidence.HIGH, quoted.confidence)

        val mustNot = verifier.verify(result(VerificationStatus.VIOLATED, category = ContractCategory.MUST_NOT), whole)
        assertEquals(VerificationStatus.VIOLATED, mustNot.status, "must_not keeps its own rule: present but unquoted is low confidence")
        assertEquals(Confidence.LOW, mustNot.confidence)
    }

    @Test
    fun `quotes joined with an ellipsis are found when every part is found in order`() {
        val joined = "Renick Val wiped the sweat ... the forged letter folded inside his coat"
        val located = verifier.locate(joined, whole)
        assertEquals(
            TextSpan(chapter.text.indexOf("Renick Val"), chapter.text.indexOf("inside his coat") + "inside his coat".length),
            located,
        )
        assertNull(verifier.locate("the forged letter folded inside his coat … Renick Val wiped the sweat", whole), "out of order")
        assertNull(verifier.locate("Renick Val wiped the sweat … a dragon descended on the town", whole), "a part is missing")
        assertNotNull(verifier.locate("“You’re late,” said Mara… “The caravan left at dawn", whole), "short parts and quote marks are fine")
    }

    @Test
    fun `quotes that are the requirement or bits of the reply format are left out with a note`() {
        val contract = TestContracts.contract("must_occur[0]", "Mara gives Renick the forged letter at the tavern")
        val raw = VerificationResult(
            contract, VerificationStatus.SATISFIED, Confidence.HIGH,
            listOf("Mara gives Renick the forged letter", "verdict", "present", "\"],", "He sat down heavily.").map(Evidence::unverified),
        )

        val checked = verifier.verify(raw, whole)

        assertEquals(listOf("He sat down heavily."), checked.evidence.map { it.quote })
        assertEquals(Confidence.HIGH, checked.confidence)
        assertTrue(checked.note!!.contains("left out 4 quotes"), checked.note)
    }

    @Test
    fun `several quotes joined into one string the way JSON joins them are split and located one by one`() {
        val joined = "\"He sat down heavily.\",\"the forged letter folded inside his coat\""
        val checked = verifier.verify(result(VerificationStatus.SATISFIED, joined), whole)

        assertEquals(listOf("He sat down heavily.", "the forged letter folded inside his coat"), checked.evidence.map { it.quote })
        assertTrue(checked.evidence.all { it.verified })
        assertEquals(Confidence.HIGH, checked.confidence)
        assertNull(checked.note)
    }

    @Test
    fun `a quote holding reply fields is left out, not split`() {
        val leaked = "verdict\":\"fully_met\",\"confidence\":\"high\",\"note\":\"Renick is late"
        val checked = verifier.verify(result(VerificationStatus.SATISFIED, leaked, "He sat down heavily."), whole)

        assertEquals(listOf("He sat down heavily."), checked.evidence.map { it.quote })
        assertTrue(checked.note!!.contains("left out 1 quote"), checked.note)
    }

    @Test
    fun `a quote with a reply-format tail is still found`() {
        val span = TestChapters.spanOf(chapter, "He sat down heavily.")
        assertEquals(span, verifier.locate("\"He sat down heavily.\"],", whole))
    }

    @Test
    fun `a supported verdict without any quote is downgraded`() {
        val checked = verifier.verify(result(VerificationStatus.SATISFIED), whole)

        assertEquals(Confidence.LOW, checked.confidence)
        assertEquals("Arbiter: the model gave no quote to support this verdict, so confidence was lowered to low.", checked.note)
    }

    @Test
    fun `one verified quote is enough`() {
        val checked = verifier.verify(result(VerificationStatus.SATISFIED, "not in the text", "He sat down heavily."), whole)

        assertEquals(Confidence.HIGH, checked.confidence)
        assertEquals(listOf(false, true), checked.evidence.map { it.verified })
    }

    @Test
    fun `must_not absent and not_found need no quote`() {
        val absent = verifier.verify(result(VerificationStatus.SATISFIED, category = ContractCategory.MUST_NOT), whole)
        assertEquals(Confidence.HIGH, absent.confidence)
        assertNull(absent.note)

        val notFound = verifier.verify(result(VerificationStatus.NOT_FOUND), whole)
        assertEquals(Confidence.HIGH, notFound.confidence)

        val present = verifier.verify(result(VerificationStatus.VIOLATED, category = ContractCategory.MUST_NOT), whole)
        assertEquals(Confidence.LOW, present.confidence, "a present anti-pattern must be quoted")
    }

    @Test
    fun `needsQuote table`() {
        assertTrue(EvidenceVerifier.needsQuote(ContractCategory.MUST_OCCUR, VerificationStatus.SATISFIED))
        assertFalse(EvidenceVerifier.needsQuote(ContractCategory.MUST_NOT, VerificationStatus.SATISFIED))
        assertTrue(EvidenceVerifier.needsQuote(ContractCategory.MUST_NOT, VerificationStatus.PARTIAL))
        assertTrue(EvidenceVerifier.needsQuote(ContractCategory.STATE_AFTER, VerificationStatus.VIOLATED))
        assertFalse(EvidenceVerifier.needsQuote(ContractCategory.OUTLINE, VerificationStatus.NOT_FOUND))
        assertFalse(EvidenceVerifier.needsQuote(ContractCategory.OUTLINE, VerificationStatus.ERROR))
    }

    @Test
    fun `section-scoped evidence must come from the section and spans are in chapter coordinates`() {
        val sectioned = TestChapters.sectioned(listOf("sec-a" to "Alpha scene text here.", "sec-b" to "Beta scene text here."))
        val contract = TestContracts.contract("outline.sec-b", category = ContractCategory.OUTLINE, scope = ContractScope.Section("sec-b"))
        val scope = ScopedText.of(sectioned, contract)!!

        val inSection = verifier.verify(
            VerificationResult(contract, VerificationStatus.SATISFIED, Confidence.HIGH, listOf(Evidence.unverified("Beta scene"))),
            scope,
        )
        assertEquals(TestChapters.spanOf(sectioned, "Beta scene"), inSection.evidence.single().span)

        val elsewhere = verifier.verify(
            VerificationResult(contract, VerificationStatus.SATISFIED, Confidence.HIGH, listOf(Evidence.unverified("Alpha scene"))),
            scope,
        )
        assertFalse(elsewhere.evidence.single().verified)
        assertTrue(elsewhere.note!!.contains("section 'sec-b'"))
    }

    @Test
    fun `wrapping quotation marks and edge ellipses are tolerated`() {
        val span = TestChapters.spanOf(chapter, "the forged letter folded inside his coat")
        assertEquals(span, verifier.locate("\"the forged letter folded inside his coat\"", whole))
        assertEquals(span, verifier.locate("...the forged letter folded inside his coat…", whole))
        assertNull(verifier.locate("\"...a\"", whole), "very short leftovers are not searched")
    }

    @Test
    fun `existing verification state is recomputed and ERROR results pass through`() {
        val stale = VerificationResult(
            TestContracts.contract("must_occur[0]"), VerificationStatus.SATISFIED, Confidence.HIGH,
            listOf(Evidence.located("He sat down heavily.", TextSpan(0, 3))),
        )
        assertEquals(TestChapters.spanOf(chapter, "He sat down heavily."), verifier.verify(stale, whole).evidence.single().span)

        val error = VerificationResult.error(TestContracts.contract("must_occur[0]"), "boom")
        assertEquals(error, verifier.verify(error, whole))
    }

    @Test
    fun `the injected locator is used`() {
        val calls = mutableListOf<String>()
        val locator = object : QuoteLocator {
            override fun locate(quote: String, text: String): TextSpan {
                calls += quote
                return TextSpan(0, 1)
            }
        }
        val checked = EvidenceVerifier(locator).verify(result(VerificationStatus.SATISFIED, "anything"), whole)

        assertEquals(listOf("anything"), calls)
        assertEquals(TextSpan(0, 1), checked.evidence.single().span)
    }
}
