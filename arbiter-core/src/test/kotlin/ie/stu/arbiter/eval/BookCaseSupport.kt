package ie.stu.arbiter.eval

import ie.stu.arbiter.ChapterSelectors
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.model.Contract
import ie.stu.arbiter.model.ContractCategory
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.steps.Requirements
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.ChapterVerifier
import ie.stu.arbiter.verifier.Polarity
import ie.stu.arbiter.verifier.Verdict
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A chapter verifier for book cases: each contract of a chapter (its own, and its shares of the book contracts) gets
 * the status [statusOf] gives it. A contract without one fails the run, naming its key, so a test sees every result
 * that `expected.yaml` does not list.
 */
internal class BookOracleVerifier(
    private val statusOf: (ChapterRef, Contract) -> VerificationStatus?,
) : ChapterVerifier {
    /** Every chapter-scoped key asked, as `<order>/<path>`. */
    val asked: MutableList<String> = mutableListOf()

    override fun verify(chapter: ManuscriptChapter, contracts: ContractSet, options: VerifyOptions): Flow<VerificationEvent> = flow {
        val ref = chapter.ref
        emit(VerificationEvent.Started(ref, contracts.contracts.size))
        val results = contracts.contracts.mapIndexed { i, c ->
            val key = "${ref.order}/${c.path.value}"
            asked += key
            val status = statusOf(ref, c) ?: error("no expected verdict for $key")
            ScriptedVerifier.result(c, status).also { emit(VerificationEvent.ContractVerified(ref, it, i + 1, contracts.contracts.size)) }
        }
        emit(VerificationEvent.Completed(ref, chapterReport(chapter, contracts, results, 100, llmCalls = 1)))
    }

    companion object {
        /** The oracle of [case]: every contract gets its preferred expected verdict. */
        fun of(case: EvalCase, chapters: List<ChapterRef>): BookOracleVerifier {
            val byKey = BookOracle.expectedByKey(case, chapters)
            return BookOracleVerifier { ref, c -> byKey["${ref.order}/${c.path.value}"]?.preferred }
        }
    }
}

/**
 * Scripted answers to the comparison steps (notes, decide, confirm) of a book case. Each chapter's notes quote its
 * first sentence for every question; the decision gives the status [statusOf] returns for the requirement's text
 * (or `not_addressed` / `absent` when it returns null); a problem is upheld when [upheld] says so.
 */
internal class BookOracle(
    private val statusOf: (String) -> Pair<VerificationStatus, ContractCategory>?,
    private val upheld: (String) -> Boolean = { true },
) {
    val llm: FakeLlmClient = FakeLlmClient().respondWith { request -> LlmResponse(answer(request)) }

    private fun answer(request: LlmRequest): String {
        val system = request.system.orEmpty()
        val requirement = REQUIREMENT.find(request.user)?.groupValues?.get(1)?.let(::unescape)
        return when {
            system.startsWith("You are Arbiter, a careful reader taking notes") -> notes(request)
            system.contains("You decide whether a requirement") -> {
                val (status, category) = requirement?.let(statusOf) ?: (VerificationStatus.NOT_FOUND to ContractCategory.MUST_OCCUR)
                val polarity = Polarity.of(category)
                val verdict = Verdict.entries.first { it.polarity == polarity && it.status == status }
                buildJsonObject {
                    put("notes", JsonArray(NOTE_ID.findAll(request.user).map { JsonPrimitive(it.groupValues[1]) }.toList()))
                    put("verdict", verdict.wire)
                    put("confidence", "high")
                    put("explanation", "Scripted: ${verdict.wire}.")
                }.toString()
            }
            else -> buildJsonObject {
                val keep = requirement?.let(upheld) ?: true
                put("answer", if (keep) "upheld" else "dismissed")
                put("reason", if (keep) "Scripted: upheld." else "Scripted: dismissed.")
            }.toString()
        }
    }

    private fun notes(request: LlmRequest): String {
        val first = FIRST_LINE.find(request.user)?.groupValues?.get(1).orEmpty()
        val sentence = SENTENCE.find(first)?.value ?: first.take(120)
        val answers = QUESTION.findAll(request.user).map { m ->
            buildJsonObject {
                put("id", m.groupValues[1])
                put("notes", JsonArray(listOf(buildJsonObject { put("fact", "Scripted fact."); put("quote", sentence) })))
            }
        }.toList()
        return buildJsonObject { put("answers", JsonArray(answers)) }.toString()
    }

    companion object {
        private val QUESTION = Regex("<question id=\"(q\\d+)\">")
        private val REQUIREMENT = Regex("<requirement>([\\s\\S]*?)</requirement>")
        private val NOTE_ID = Regex("(?m)^(n\\d+): ")
        private val FIRST_LINE = Regex("<section[^>]*>\\n([^\\n]+)")
        private val SENTENCE = Regex("^.{20,200}?[.!?]")

        private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

        /** [case]'s expected verdicts by canonical key (`book/<path>`, `<order>/<path>`), its scopes resolved over [chapters]. */
        fun expectedByKey(case: EvalCase, chapters: List<ChapterRef>): Map<String, ExpectedVerdict> {
            val scopes = case.expected.filter { !it.isBookScope }.mapNotNull { it.scope }.distinct()
                .associateWith { ChapterSelectors.resolve(chapters, it) }
            return case.expected.associateBy { requireNotNull(EvalScoring.canonicalKey(it, scopes)) { "scope of ${it.key}" } }
        }

        /**
         * The oracle of [case] over its real [sources]: each comparison (a chapter's `see` contract, a book file's
         * `across` contract) is decided with its preferred expected verdict.
         */
        fun of(case: EvalCase, sources: CaseSources): BookOracle {
            val chapters = sources.manuscript.chapters()
            val byKey = expectedByKey(case, chapters)
            val compared = HashMap<String, Pair<VerificationStatus, ContractCategory>>()
            for (b in sources.contracts.book().contracts.map { it.contract }.filter { it.category == ContractCategory.ACROSS }) {
                byKey["${ExpectedVerdict.BOOK_SCOPE}/${b.path.value}"]?.let { compared[b.description] = it.preferred to b.category }
            }
            for (ref in chapters) {
                val set = sources.contracts.contractsFor(sources.manuscript.load(ref.id))
                for (c in set.contracts.filter(Requirements::isCompared)) {
                    byKey["${ref.order}/${c.path.value}"]?.let { compared[c.comparison?.decide ?: c.description] = it.preferred to c.category }
                }
            }
            return BookOracle({ compared[it] })
        }
    }
}
