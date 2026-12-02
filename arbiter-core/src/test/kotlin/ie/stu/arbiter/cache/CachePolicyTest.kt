package ie.stu.arbiter.cache

import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractScope
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.text.NormalizedText
import ie.stu.arbiter.text.TextNormalizer
import ie.stu.arbiter.text.TolerantQuoteLocator
import ie.stu.arbiter.text.TypographicNormalizer
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CachePolicyTest {

    private val llm = LlmDescriptor("ollama", "gpt-oss:20b", null)
    private val hasher = TextHasher(TypographicNormalizer())
    private val locator = TolerantQuoteLocator()

    private val quote = "the forged letter folded inside his coat"
    private val oldText = "Renick rode north with $quote."
    private val newText = "By nightfall Renick rode north with $quote, alone."

    private fun contract(category: ContractCategory, description: String = "A requirement", scope: ContractScope = ContractScope.Chapter) =
        TestContracts.contract("${category.key}[0]", description, category, scope)

    private fun entry(
        contract: Contract,
        status: VerificationStatus,
        text: String = oldText,
        quotes: List<CachedQuote> = listOf(CachedQuote(quote, verified = true)),
        fingerprint: CacheFingerprint = CacheKeys.fingerprint(contract, llm, "v2.0"),
    ) = CacheEntry(fingerprint, hasher.hash(text), status, Confidence.HIGH, quotes, note = "cached note")

    private fun decide(
        entry: CacheEntry?,
        contract: Contract,
        text: String,
        expected: CacheFingerprint = CacheKeys.fingerprint(contract, llm, "v2.0"),
    ): CacheDecision = CachePolicy.decide(entry, contract, expected, hasher.hash(text)) { q -> locator.locate(q, text) }

    /**
     * The policy table (plan §4 VER item 4): every category × unchanged/changed text × every verdict status. With the
     * evidence still present in the new text, only a SATISFIED must_establish/must_occur survives an edit.
     */
    @TestFactory
    fun `policy table - category x text change x status`(): List<DynamicTest> {
        val statuses = VerificationStatus.entries.filter { it != VerificationStatus.ERROR }
        return ContractCategory.entries.flatMap { category ->
            listOf(false, true).flatMap { changed ->
                statuses.map { status ->
                    val expectHit = !changed ||
                        (status == VerificationStatus.SATISFIED && category in setOf(ContractCategory.MUST_ESTABLISH, ContractCategory.MUST_OCCUR))
                    val name = "${category.key} / ${if (changed) "changed" else "unchanged"} text / $status -> ${if (expectHit) "hit" else "miss"}"
                    DynamicTest.dynamicTest(name) {
                        val c = contract(category)
                        val decision = decide(entry(c, status), c, if (changed) newText else oldText)
                        if (expectHit) {
                            val hit = assertIs<CacheDecision.Hit>(decision)
                            assertEquals(status, hit.result.status)
                            assertTrue(hit.result.fromCache)
                        } else {
                            assertEquals(CacheDecision.Miss(MissReason.TEXT_CHANGED), decision)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `a hit re-locates evidence in the current text and keeps the cached verdict`() {
        val c = contract(ContractCategory.MUST_OCCUR)
        val hit = assertIs<CacheDecision.Hit>(decide(entry(c, VerificationStatus.SATISFIED), c, newText))

        val evidence = hit.result.evidence.single()
        assertEquals(TextSpan(newText.indexOf(quote), newText.indexOf(quote) + quote.length), evidence.span)
        assertEquals(c, hit.result.contract)
        assertEquals(Confidence.HIGH, hit.result.confidence)
        assertEquals("cached note", hit.result.note)
        assertNull(hit.result.durationMs)
    }

    @Test
    fun `after an edit, reusable verdicts still need verified evidence that is still there`() {
        val c = contract(ContractCategory.MUST_ESTABLISH)

        val quoteGone = "Renick rode north, empty-handed."
        assertEquals(CacheDecision.Miss(MissReason.EVIDENCE_GONE), decide(entry(c, VerificationStatus.SATISFIED), c, quoteGone))

        val unverified = entry(c, VerificationStatus.SATISFIED, quotes = listOf(CachedQuote(quote, verified = false)))
        assertEquals(CacheDecision.Miss(MissReason.EVIDENCE_GONE), decide(unverified, c, newText), "unverified when produced")

        val noQuotes = entry(c, VerificationStatus.SATISFIED, quotes = emptyList())
        assertEquals(CacheDecision.Miss(MissReason.EVIDENCE_GONE), decide(noQuotes, c, newText))

        val oneOfTwoGone = entry(
            c, VerificationStatus.SATISFIED,
            quotes = listOf(CachedQuote(quote, true), CachedQuote("the letter burned in the grate", true)),
        )
        assertEquals(CacheDecision.Miss(MissReason.EVIDENCE_GONE), decide(oneOfTwoGone, c, newText), "every quote must still locate")
    }

    @Test
    fun `unchanged text is a hit even when evidence was never verified`() {
        val c = contract(ContractCategory.MUST_ACHIEVE)
        val e = entry(c, VerificationStatus.PARTIAL, quotes = listOf(CachedQuote("not in the text", false)))
        val hit = assertIs<CacheDecision.Hit>(decide(e, c, oldText))
        assertEquals(false, hit.result.evidence.single().verified)
    }

    @Test
    fun `typography-only edits keep the text hash`() {
        val curly = "“You’re late,” said Mara — again…"
        val straight = "\"You're late,\" said Mara — again…"
        assertEquals(hasher.hash(curly), hasher.hash(straight))
        assertNotEquals(hasher.hash(curly), hasher.hash("\"You're early,\" said Mara — again…"))
    }

    @Test
    fun `the hash depends on the normalizer implementation`() {
        val identity = object : TextNormalizer {
            override fun normalize(text: String) = NormalizedText.identity(text)
        }
        assertNotEquals(TextHasher(identity).hash("same text"), hasher.hash("same text"))
    }

    @Test
    fun `no entry is a miss`() {
        val c = contract(ContractCategory.MUST_OCCUR)
        assertEquals(CacheDecision.Miss(MissReason.NO_ENTRY), decide(null, c, oldText))
    }

    @Test
    fun `fingerprint mismatches are misses even for unchanged text`() {
        val c = contract(ContractCategory.MUST_OCCUR)
        val cached = entry(c, VerificationStatus.SATISFIED)

        val otherModel = CacheKeys.fingerprint(c, LlmDescriptor("ollama", "glm-4.7-flash", null), "v2.0")
        assertEquals(CacheDecision.Miss(MissReason.MODEL_CHANGED), decide(cached, c, oldText, otherModel))

        val otherBackend = CacheKeys.fingerprint(c, LlmDescriptor("openai-compatible", "gpt-oss:20b", null), "v2.0")
        assertEquals(CacheDecision.Miss(MissReason.MODEL_CHANGED), decide(cached, c, oldText, otherBackend))

        val otherPrompt = CacheKeys.fingerprint(c, llm, "v2.1")
        assertEquals(CacheDecision.Miss(MissReason.PROMPT_CHANGED), decide(cached, c, oldText, otherPrompt))

        for (changed in listOf(
            c.copy(description = "A different requirement"),
            c.copy(category = ContractCategory.MUST_ESTABLISH),
            c.copy(scope = ContractScope.Section("sec-a")),
        )) {
            assertEquals(CacheDecision.Miss(MissReason.CONTRACT_CHANGED), decide(cached, changed, oldText), "$changed")
        }
    }

    @Test
    fun `contract fingerprint ignores the path and origin`() {
        val a = TestContracts.contract("must_occur[0]", "Same")
        val b = TestContracts.contract("must_occur[1]", "Same", origin = null)
        assertEquals(CacheKeys.contractFingerprint(a), CacheKeys.contractFingerprint(b))
        assertEquals("ollama/gpt-oss:20b", CacheKeys.llmFingerprint(llm))
    }

    @Test
    fun `an ERROR entry is never reused`() {
        val c = contract(ContractCategory.MUST_OCCUR)
        assertEquals(CacheDecision.Miss(MissReason.NOT_REUSABLE), decide(entry(c, VerificationStatus.ERROR), c, oldText))
    }

    @Test
    fun `ERROR results are never turned into entries`() {
        val c = contract(ContractCategory.MUST_OCCUR)
        val fp = CacheKeys.fingerprint(c, llm, "v2.0")
        assertNull(CacheEntry.of(ie.stu.arbiter.model.VerificationResult.error(c, "boom"), fp, "h", null))
    }

    @Test
    fun `sha256Hex matches a known vector`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc"))
    }
}
