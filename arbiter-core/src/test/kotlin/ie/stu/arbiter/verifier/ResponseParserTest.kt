package ie.stu.arbiter.verifier

import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.TestContracts
import ie.stu.arbiter.verifier.Replies.item
import ie.stu.arbiter.verifier.Replies.results
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResponseParserTest {

    private val occur = TestContracts.contract("must_occur[0]", "Renick finds the forged letter")
    private val mustNot = TestContracts.contract("must_not[0]", "No exposition dump", ContractCategory.MUST_NOT)
    private val name = TestContracts.contract("must_establish.protagonist.name", "Renick is named")
    private val items = PromptItem.forBatch(listOf(occur, mustNot, name))

    private fun answered(reply: BatchReply, id: String): ParsedAnswer =
        assertIs<ItemOutcome.Answered>(reply.outcomeFor(id)).answer

    private fun unusable(reply: BatchReply, id: String): String =
        assertIs<ItemOutcome.Unusable>(reply.outcomeFor(id)).reason

    @Test
    fun `parses a structured batch reply and maps verdicts per category`() {
        val reply = ResponseParser.parse(
            results(
                item("c1", "fully_met", "the forged letter folded inside his coat", note = "Clear."),
                item("c2", "absent", confidence = "medium"),
                item("c3", "partially_met", "Renick", confidence = "low"),
            ),
            items,
        )

        assertNull(reply.replyError)
        assertEquals(
            ParsedAnswer(VerificationStatus.SATISFIED, Confidence.HIGH, listOf("the forged letter folded inside his coat"), "Clear."),
            answered(reply, "c1"),
        )
        assertEquals(ParsedAnswer(VerificationStatus.SATISFIED, Confidence.MEDIUM, emptyList(), null), answered(reply, "c2"))
        assertEquals(VerificationStatus.PARTIAL, answered(reply, "c3").status)
    }

    @Test
    fun `must_not polarity is mapped in code`() {
        fun status(verdict: String) = answered(ResponseParser.parse(results(item("c2", verdict)), items), "c2").status

        assertEquals(VerificationStatus.VIOLATED, status("present"))
        assertEquals(VerificationStatus.PARTIAL, status("borderline"))
        assertEquals(VerificationStatus.SATISFIED, status("absent"))
    }

    @Test
    fun `positive verdicts map to the four statuses`() {
        fun status(verdict: String) = answered(ResponseParser.parse(results(item("c1", verdict)), items), "c1").status

        assertEquals(VerificationStatus.SATISFIED, status("fully_met"))
        assertEquals(VerificationStatus.PARTIAL, status("partially_met"))
        assertEquals(VerificationStatus.NOT_FOUND, status("not_addressed"))
        assertEquals(VerificationStatus.VIOLATED, status("contradicted"))
        assertEquals(VerificationStatus.SATISFIED, status("Fully Met"), "case and spaces are forgiven")
        assertEquals(VerificationStatus.NOT_FOUND, status("not_found"), "status names are unambiguous for positive contracts")
    }

    @Test
    fun `a verdict from the wrong vocabulary is unusable, never guessed`() {
        val reply = ResponseParser.parse(results(item("c1", "absent"), item("c2", "satisfied"), item("c3", "kinda")), items)

        assertTrue(unusable(reply, "c1").contains("'absent'"))
        assertTrue(unusable(reply, "c2").contains("must_not"), "satisfied is ambiguous for a must_not contract (F09)")
        assertTrue(unusable(reply, "c3").contains("kinda"))
    }

    @Test
    fun `the model cannot claim the ERROR status`() {
        val reply = ResponseParser.parse(results(item("c1", "error")), items)
        assertIs<ItemOutcome.Unusable>(reply.outcomeFor("c1"))
    }

    @Test
    fun `contracts left out of the reply are unusable`() {
        val reply = ResponseParser.parse(results(item("c1", "fully_met", "x")), items)

        assertIs<ItemOutcome.Answered>(reply.outcomeFor("c1"))
        assertEquals("The model's reply did not include this contract.", unusable(reply, "c2"))
    }

    @Test
    fun `not JSON is unusable for every contract, never NOT_FOUND`() {
        val reply = ResponseParser.parse("I think it is fine.", items)

        assertEquals("The model's reply was not valid JSON.", reply.replyError)
        items.forEach { assertEquals(reply.replyError, unusable(reply, it.id)) }
    }

    @Test
    fun `JSON without results is unusable`() {
        assertTrue(ResponseParser.parse("""{"answer": 42}""", items).replyError!!.contains("results"))
        assertTrue(ResponseParser.parse("", items).replyError!!.contains("JSON"))
    }

    @Test
    fun `tolerates code fences, surrounding prose and a bare array`() {
        val body = results(item("c1", "fully_met", "q"))
        assertEquals(VerificationStatus.SATISFIED, answered(ResponseParser.parse("```json\n$body\n```", items), "c1").status)
        assertEquals(VerificationStatus.SATISFIED, answered(ResponseParser.parse("Here you go:\n$body\nDone.", items), "c1").status)
        val bare = "[" + item("c1", "contradicted", "q") + "]"
        assertEquals(VerificationStatus.VIOLATED, answered(ResponseParser.parse(bare, items), "c1").status)
    }

    @Test
    fun `matches ids case-insensitively and by echoed contract path`() {
        val reply = ResponseParser.parse(results(item("C1", "fully_met"), item("must_not[0]", "present", "q")), items)

        assertEquals(VerificationStatus.SATISFIED, answered(reply, "c1").status)
        assertEquals(VerificationStatus.VIOLATED, answered(reply, "c2").status)
    }

    @Test
    fun `a single-contract call accepts a bare result object without an id`() {
        val single = PromptItem.forBatch(listOf(mustNot))
        val reply = ResponseParser.parse("""{"verdict":"present","confidence":"high","quotes":["The war had begun"]}""", single)

        assertEquals(VerificationStatus.VIOLATED, answered(reply, "c1").status)
    }

    @Test
    fun `the first result for an id wins and unknown ids are ignored`() {
        val reply = ResponseParser.parse(results(item("c1", "fully_met"), item("c1", "contradicted"), item("c9", "fully_met")), items)

        assertEquals(VerificationStatus.SATISFIED, answered(reply, "c1").status)
        assertEquals(setOf("c1"), reply.outcomes.keys)
    }

    @Test
    fun `quotes are trimmed, de-duplicated, blanks dropped and capped at three`() {
        val reply = ResponseParser.parse(results(item("c1", "fully_met", " a ", "a", "", "b", "c", "d")), items)
        assertEquals(listOf("a", "b", "c"), answered(reply, "c1").quotes)
    }

    @Test
    fun `missing or unknown confidence is low and empty notes are dropped`() {
        val reply = ResponseParser.parse(
            """{"results":[{"id":"c1","verdict":"fully_met","quotes":[],"note":"null"},{"id":"c3","verdict":"fully_met","confidence":"sure","note":"  "}]}""",
            items,
        )
        assertEquals(Confidence.LOW, answered(reply, "c1").confidence)
        assertNull(answered(reply, "c1").note)
        assertEquals(Confidence.LOW, answered(reply, "c3").confidence)
        assertNull(answered(reply, "c3").note)
    }

    @Test
    fun `a result without a verdict is unusable`() {
        val reply = ResponseParser.parse("""{"results":[{"id":"c1","quotes":[]}]}""", items)
        assertTrue(unusable(reply, "c1").contains("no verdict"))
    }

    @Test
    fun `evidence as a single string is accepted`() {
        val reply = ResponseParser.parse("""{"results":[{"id":"c1","verdict":"fully_met","evidence":"He sat down heavily."}]}""", items)
        assertEquals(listOf("He sat down heavily."), answered(reply, "c1").quotes)
    }

    @Test
    fun `parsed answers become results with unverified evidence`() {
        val result = ParsedAnswer(VerificationStatus.SATISFIED, Confidence.HIGH, listOf("q"), "n").toResult(occur, 12)

        assertEquals(occur, result.contract)
        assertEquals(listOf(false), result.evidence.map { it.verified })
        assertEquals(12L, result.durationMs)
        assertEquals(false, result.fromCache)
    }
}
