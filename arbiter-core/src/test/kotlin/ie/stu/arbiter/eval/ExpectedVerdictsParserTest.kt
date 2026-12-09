package ie.stu.arbiter.eval

import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus.NOT_FOUND
import ie.stu.arbiter.model.VerificationStatus.PARTIAL
import ie.stu.arbiter.model.VerificationStatus.SATISFIED
import ie.stu.arbiter.model.VerificationStatus.VIOLATED
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExpectedVerdictsParserTest {

    @Test
    fun `parses the three entry forms`() {
        val verdicts = ExpectedVerdictsParser.parse(
            """
            # comment
            "must_occur[0]": satisfied
            "must_achieve[0].voice": [satisfied, partial]
            "must_occur[4]":
              expect: not_found
              tags: [trap]
              why: The pool of tears is Chapter II.
              quote: "a quote"
              absent: [pool, swim]
            "state_after.alice":
              expect: [Not Found, VIOLATED]
              tags: ending
            """.trimIndent(),
        )

        assertEquals(
            listOf("must_occur[0]", "must_achieve[0].voice", "must_occur[4]", "state_after.alice"),
            verdicts.map { it.path.value },
        )
        assertEquals(listOf(SATISFIED), verdicts[0].acceptable)
        assertEquals(listOf(SATISFIED, PARTIAL), verdicts[1].acceptable)
        assertEquals(PARTIAL, verdicts[1].acceptable[1])
        val trap = verdicts[2]
        assertEquals(listOf(NOT_FOUND), trap.acceptable)
        assertEquals(listOf("trap"), trap.tags)
        assertEquals("The pool of tears is Chapter II.", trap.why)
        assertEquals(listOf("a quote"), trap.quotes)
        assertEquals(listOf("pool", "swim"), trap.absent)
        assertEquals(listOf(NOT_FOUND, VIOLATED), verdicts[3].acceptable)
        assertEquals(NOT_FOUND, verdicts[3].preferred)
        assertEquals(listOf("ending"), verdicts[3].tags)
        assertNull(verdicts[0].why)
        assertEquals(2, verdicts[0].line)
    }

    @Test
    fun `accepts checks membership`() {
        val v = ExpectedVerdict(ContractPath("x"), listOf(NOT_FOUND, VIOLATED))
        assertTrue(v.accepts(VIOLATED))
        assertTrue(!v.accepts(SATISFIED))
    }

    @Test
    fun `an empty document has no verdicts`() {
        assertEquals(emptyList(), ExpectedVerdictsParser.parse(""))
        assertEquals(emptyList(), ExpectedVerdictsParser.parse("# nothing yet\n"))
    }

    @Test
    fun `rejects error as an acceptable verdict`() {
        val e = assertFailsWith<ConfigException> { ExpectedVerdictsParser.parse("\"a\": [satisfied, error]", "exp.yaml") }
        assertTrue("never an acceptable verdict" in e.message!!, e.message)
        assertEquals("exp.yaml", e.file)
        assertEquals(1, e.line)
    }

    @Test
    fun `rejects unknown statuses, keys, empty lists, repeats and a missing expect`() {
        fun fails(yaml: String, fragment: String) {
            val e = assertFailsWith<ConfigException> { ExpectedVerdictsParser.parse(yaml) }
            assertTrue(fragment in e.message!!, "'$fragment' not in: ${e.message}")
        }
        fails("\"a\": done", "unknown status 'done'")
        fails("\"a\":\n  expect: satisfied\n  reason: x", "unknown key 'reason'")
        fails("\"a\": []", "lists no acceptable status")
        fails("\"a\": [partial, partial]", "lists a status twice")
        fails("\"a\":\n  tags: [x]", "has no 'expect:'")
        fails("- a\n- b", "expected a map")
        fails("\"a\": satisfied\n\"a\": partial", "line")
    }

    @Test
    fun `malformed YAML reports the line`() {
        val e = assertFailsWith<ConfigException> { ExpectedVerdictsParser.parse("\"a\": [satisfied\n\"b\": x", "e.yaml") }
        assertTrue(e.message!!.startsWith("e.yaml, line"), e.message)
    }

    @Test
    fun `status names are flexible about case and separators`() {
        assertEquals(NOT_FOUND, ExpectedVerdictsParser.parseStatus("not-found"))
        assertEquals(NOT_FOUND, ExpectedVerdictsParser.parseStatus(" Not Found "))
        assertEquals(SATISFIED, ExpectedVerdictsParser.parseStatus("SATISFIED"))
        assertNull(ExpectedVerdictsParser.parseStatus("met"))
    }

    @Test
    fun `book cases scope every key`() {
        val verdicts = ExpectedVerdictsParser.parse(
            """
            "Book/canon[0]": violated
            "3/must_occur[1]": satisfied
            "stave-iv/book.canon[0]":
              expect: [satisfied, partial]
              tags: [lure]
            "book/targets.words": satisfied
            """.trimIndent(),
            scoped = true,
        )

        assertEquals(listOf("book", "3", "stave-iv", "book"), verdicts.map { it.scope })
        assertEquals(listOf("canon[0]", "must_occur[1]", "book.canon[0]", "targets.words"), verdicts.map { it.path.value })
        assertEquals(listOf("book/canon[0]", "3/must_occur[1]", "stave-iv/book.canon[0]", "book/targets.words"), verdicts.map { it.key })
        assertTrue(verdicts[0].isBookScope && !verdicts[1].isBookScope)
        assertEquals(listOf("lure"), verdicts[2].tags)
        assertEquals(3, verdicts[2].line)
    }

    @Test
    fun `a book case's key needs a scope and a path, once`() {
        for (key in listOf("must_occur[0]", "/must_occur[0]", "3/")) {
            val e = assertFailsWith<ConfigException> { ExpectedVerdictsParser.parse("\"$key\": satisfied\n", scoped = true) }
            assertTrue("needs a scope in a book case" in e.message!!, e.message)
        }
        val twice = assertFailsWith<ConfigException> {
            ExpectedVerdictsParser.parse("\"book/canon[0]\": satisfied\n\"BOOK/canon[0]\": violated\n", scoped = true)
        }
        assertTrue("'book/canon[0]' is listed twice" in twice.message!!, twice.message)
    }

    @Test
    fun `a chapter case's verdicts have no scope`() {
        val verdict = ExpectedVerdictsParser.parse("\"must_occur[0]\": satisfied\n").single()
        assertNull(verdict.scope)
        assertEquals("must_occur[0]", verdict.key)
    }
}
