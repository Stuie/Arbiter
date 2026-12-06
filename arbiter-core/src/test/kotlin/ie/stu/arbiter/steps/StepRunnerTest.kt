package ie.stu.arbiter.steps

import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.Comparison
import ie.stu.arbiter.model.Confidence
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.TextSpan
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.testing.TestChapters
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StepRunnerTest {

    private val ferryText = TestChapters.paragraphs(
        "Ilse boarded the ferry at dawn.",
        "Captain Orrin limped on his left leg as he took the rope.",
        "She promised Jonah she would clear his debt to Harrow by midsummer.",
    )
    private val saltText = TestChapters.paragraphs(
        "The salt works stank of brine.",
        "Orrin came down the steps, favouring his right leg.",
        "Ilse counted the coins onto Harrow's desk.",
    )
    private var texts = mutableMapOf("ferry" to ferryText, "salt" to saltText, "reck" to "")
    private val ferry = TestChapters.ref("ferry", "The Ferry", 1)
    private val salt = TestChapters.ref("salt", "Salt Works", 2)
    private val reck = TestChapters.ref("reck", "The Reckoning", 3)
    private val refs = listOf(ferry, salt, reck)

    private fun chapter(id: String): ManuscriptChapter {
        val ref = refs.single { it.id == id }
        return TestChapters.chapter(texts.getValue(id), id = id, title = ref.title, order = ref.order)
    }

    private val limp = Contract(ContractPath("across[0]"), "Captain Orrin's limp is described the same way throughout", ContractCategory.ACROSS)
    private val promise = Contract(
        ContractPath("must_occur[0]"), "Ilse keeps the promise she made to her brother", ContractCategory.MUST_OCCUR,
        comparison = Comparison(see = "1"),
    )

    private fun limpAcross(scope: List<ie.stu.arbiter.ingest.ChapterRef> = listOf(ferry, salt)) = Requirement("book.across[0]", limp, null, scope)
    private fun promiseSee() = Requirement("salt:must_occur[0]", promise, salt, listOf(ferry, salt), listOf(ferry))

    private val QUESTION = Regex("<question id=\"(q\\d+)\">([\\s\\S]*?)</question>")
    private val NOTE_ID = Regex("(?m)^(n\\d+): ")

    /** Scripted answers: notes from sentences with the topic's keywords, then a decision and a confirmation. */
    private inner class Story(var verdict: String = "contradicted", var upheld: Boolean = true, val misquote: Boolean = false) {
        val llm = FakeLlmClient().respondWith { request -> answer(request) }

        fun answer(request: LlmRequest): LlmResponse {
            val system = request.system.orEmpty()
            val text = when {
                system.startsWith("You are Arbiter, a careful reader taking notes") -> notes(request)
                system.contains("You decide whether a requirement") -> decision(request)
                else -> buildJsonObject {
                    put("answer", if (upheld) "upheld" else "dismissed")
                    put("reason", if (upheld) "The two chapters disagree." else "Orrin is in disguise in Salt Works.")
                }.toString()
            }
            return LlmResponse(text)
        }

        private fun notes(request: LlmRequest): String {
            val chapterText = texts.values.first { it.isNotEmpty() && it.lines().first() in request.user }
            val answers = QUESTION.findAll(request.user).map { m ->
                val question = m.groupValues[2]
                val keywords = if ("limp" in question) listOf("leg") else listOf("promised", "coins")
                val sentences = chapterText.split(ManuscriptChapter.PARAGRAPH_SEPARATOR).filter { s -> keywords.any { it in s } }
                val notes = sentences.map { s ->
                    buildJsonObject {
                        put("fact", "Fact: ${s.take(30)}")
                        put("quote", if (misquote) "$s Not in the text at all." else s)
                    }
                }
                buildJsonObject {
                    put("id", m.groupValues[1])
                    put("notes", JsonArray(notes))
                }
            }.toList()
            return buildJsonObject { put("answers", JsonArray(answers)) }.toString()
        }

        private fun decision(request: LlmRequest): String = buildJsonObject {
            put("notes", JsonArray(NOTE_ID.findAll(request.user).map { JsonPrimitive(it.groupValues[1]) }.toList()))
            put("verdict", verdict)
            put("confidence", "high")
            put("explanation", "The Ferry has the left leg, Salt Works the right.")
        }.toString()
    }

    private fun runner(story: Story, cache: StepCache? = InMemoryStepCache()) =
        StepRunner(story.llm, cache, VerifyOptions(), load = { chapter(it.id) })

    private fun chapterTags(request: LlmRequest): Int = Regex("<chapter[ >]").findAll(request.user).count()

    @Test
    fun `a contradiction is decided from notes, confirmed against the passages and quoted with its chapters`() = runBlocking {
        val story = Story()
        val outcome = runner(story).run(listOf(limpAcross())).getValue("book.across[0]")
        val r = outcome.result
        assertEquals(VerificationStatus.VIOLATED, r.status)
        assertEquals(Confidence.HIGH, r.confidence)
        assertEquals("The Ferry has the left leg, Salt Works the right.", r.note)
        assertEquals(listOf("ferry", "salt"), r.evidence.map { it.chapter?.id })
        assertTrue(r.evidence.all { it.verified })
        assertEquals(TestChapters.spanOf(chapter("salt"), "Orrin came down the steps, favouring his right leg."), r.evidence[1].span)

        // Two notes calls (one per chapter), a decision and a confirmation; never two chapters in one call.
        val requests = story.llm.requests
        assertEquals(4, requests.size)
        assertTrue(requests.all { chapterTags(it) <= 1 }, "no call carries more than one chapter's text")
        val decide = requests[2]
        assertEquals(0, chapterTags(decide))
        assertFalse("stank of brine" in decide.user, "the decision sees notes, not chapters")
        assertContains(decide.user, "n2: Fact: Orrin came down the steps, fa")
        val confirm = requests[3]
        assertContains(confirm.user, "<passage chapter=\"2. Salt Works\">")
        assertContains(confirm.user, "The salt works stank of brine.")   // the paragraph around the quote
        assertEquals(setOf("salt", "ferry"), outcome.cited.keys)
    }

    @Test
    fun `a problem dismissed on a closer look passes with low confidence`() = runBlocking {
        val r = runner(Story(upheld = false)).run(listOf(limpAcross())).getValue("book.across[0]").result
        assertEquals(VerificationStatus.SATISFIED, r.status)
        assertEquals(Confidence.LOW, r.confidence)
        assertContains(r.note!!, "dismissed it: Orrin is in disguise in Salt Works.")
    }

    @Test
    fun `two rounds carry the source's notes into the owning chapter's question`() = runBlocking {
        val story = Story(verdict = "fully_met")
        val r = runner(story).run(listOf(promiseSee())).getValue("salt:must_occur[0]").result
        assertEquals(VerificationStatus.SATISFIED, r.status)
        val (first, second) = story.llm.requests.take(2)
        assertContains(first.user, "Ilse boarded the ferry")
        assertContains(second.user, "Ilse counted the coins")
        assertContains(second.user, "Notes from other chapters:\n- In The Ferry: Fact: She promised Jonah she would c\n")
        // The source's quote names its chapter; the owner's own quote does not.
        assertEquals(listOf("ferry", null), r.evidence.map { it.chapter?.id })
        assertEquals(3, story.llm.requestCount, "no confirmation for a pass")
    }

    @Test
    fun `an unwritten source skips the requirement`() = runBlocking {
        texts["ferry"] = ""
        val story = Story()
        val r = runner(story).run(listOf(promiseSee())).getValue("salt:must_occur[0]").result
        assertEquals(VerificationStatus.SKIPPED, r.status)
        assertEquals("Not checked: 1. The Ferry, which it refers to, has no text yet.", r.note)
        assertEquals(0, story.llm.requestCount)
    }

    @Test
    fun `an unwritten chapter in scope skips what is not met yet, but not a contradiction`() = runBlocking {
        val notYet = runner(Story(verdict = "not_addressed")).run(listOf(limpAcross(refs))).getValue("book.across[0]").result
        assertEquals(VerificationStatus.SKIPPED, notYet.status)
        assertContains(notYet.note!!, "May still happen: 3. The Reckoning not written yet.")
        val contradicted = runner(Story()).run(listOf(limpAcross(refs))).getValue("book.across[0]").result
        assertEquals(VerificationStatus.VIOLATED, contradicted.status)
    }

    @Test
    fun `the cache answers a second run, and an edit re-notes only that chapter`() = runBlocking {
        val cache = InMemoryStepCache()
        assertEquals(4, Story().also { runner(it, cache).run(listOf(limpAcross())) }.llm.requestCount)

        val again = Story()
        val outcome = runner(again, cache).run(listOf(limpAcross())).getValue("book.across[0]")
        assertEquals(0, again.llm.requestCount)
        assertEquals(VerificationStatus.VIOLATED, outcome.result.status)

        // A new paragraph changes the text but not where the notes' quotes are: only the notes are asked for again.
        texts["ferry"] = ferryText + ManuscriptChapter.PARAGRAPH_SEPARATOR + "The gulls wheeled overhead."
        val edited = Story()
        assertEquals(VerificationStatus.VIOLATED, runner(edited, cache).run(listOf(limpAcross())).getValue("book.across[0]").result.status)
        assertEquals(1, edited.llm.requestCount)
        assertContains(edited.llm.requests.single().user, "The gulls wheeled overhead.")

        // A peek answers from the cache without the model, and leaves out what the cache cannot answer.
        val peek = Story()
        assertEquals(VerificationStatus.VIOLATED, runner(peek, cache).peek(listOf(limpAcross())).getValue("book.across[0]").result.status)
        assertTrue(runner(peek, InMemoryStepCache()).peek(listOf(limpAcross())).isEmpty())
        assertTrue(runner(peek, null).peek(listOf(limpAcross())).isEmpty())
        assertEquals(0, peek.llm.requestCount)
    }

    @Test
    fun `notes whose quote is not in the chapter are dropped and counted`() = runBlocking {
        val story = Story(misquote = true)
        val r = runner(story).run(listOf(limpAcross())).getValue("book.across[0]").result
        // With no notes left, nothing is decided: no chapter says anything about it.
        assertEquals(VerificationStatus.NOT_FOUND, r.status)
        assertContains(r.note!!, "(2 notes were dropped: their quotes are not in the text.)")
        assertEquals(2, story.llm.requestCount)
    }

    @Test
    fun `the passage around a quote is its paragraph and one either side`() {
        val text = TestChapters.paragraphs("A", "B", "C", "D", "E")
        val c = text.indexOf("C")
        assertEquals("B\n\nC\n\nD", text.substring(StepRunner.window(text, TextSpan(c, c + 1))))
        assertEquals("A\n\nB", text.substring(StepRunner.window(text, TextSpan(0, 1))))
        val e = text.indexOf("E")
        assertEquals("D\n\nE", text.substring(StepRunner.window(text, TextSpan(e, e + 1))))
    }

    @Test
    fun `explanations lose the note ids the author never sees`() {
        assertEquals(
            "Chapter 1 states three years, whereas Chapters 2 and 3 state seven.",
            DecidePrompt.withoutNoteIds("Chapter 1 states three years (n3), whereas Chapters 2 and 3 state seven (n4, n5, n6)."),
        )
        assertEquals("A note shows the ghost; notes agree.", DecidePrompt.withoutNoteIds("Note n1 shows the ghost; notes n2 and n3 agree."))
    }

    @Test
    fun `the fixed splits name the requirement, and the author's questions replace them`() {
        assertEquals(
            "Note every fact in this chapter that bears on this: Captain Orrin's limp is described the same way throughout",
            Split.firstQuestion(limpAcross()),
        )
        val asked = Requirement("k", limp.copy(comparison = Comparison(ask = "How does Orrin walk?", decide = "Is it one leg?")), null, listOf(ferry))
        assertEquals("How does Orrin walk?", Split.firstQuestion(asked))
        assertEquals("Is it one leg?", Split.decideQuestion(asked))
        assertNull(Comparison().takeIf { !it.isEmpty })
    }
}
