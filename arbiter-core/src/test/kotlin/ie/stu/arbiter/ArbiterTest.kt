package ie.stu.arbiter

import ie.stu.arbiter.contracts.SingleFileContractSource
import ie.stu.arbiter.ingest.SingleFileSource
import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.VerificationEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ArbiterTest {

    @TempDir
    lateinit var dir: Path

    private fun files(): Pair<Path, Path> {
        val draft = dir.resolve("draft.md").apply {
            writeText("Renick Val wiped the sweat from his forehead.\n\nThe caravan had already gone.\n")
        }
        val contracts = dir.resolve("contracts.yaml").apply {
            writeText("must_establish:\n  protagonist:\n    name: \"Renick is named\"\nmust_occur:\n  - \"The caravan leaves\"\n")
        }
        return draft to contracts
    }

    @Test
    fun `verifies the legacy draft and contracts pair through the new interfaces`() = runTest {
        val (draft, contractsFile) = files()
        // Both contracts are in the LOW reasoning tier, so the default verifier asks about them in one batch. The
        // partial verdict is then read a second time (decision 0504), which agrees.
        val llm = FakeLlmClient().enqueueText(
            """{"results":[""" +
                """{"id":"c1","quotes":["Renick Val wiped the sweat"],"verdict":"fully_met","confidence":"high","note":""},""" +
                """{"id":"c2","quotes":["The caravan had already gone"],"verdict":"partially_met","confidence":"medium","note":"implied"}""" +
                """]}""",
            """{"results":[{"id":"c1","quotes":["The caravan had already gone"],"verdict":"partially_met","confidence":"medium","note":""}]}""",
        )
        val arbiter = Arbiter(SingleFileSource(draft), SingleFileContractSource(contractsFile), llm)

        val events = arbiter.verify().toList()

        val report = assertIs<VerificationEvent.Completed>(events.last()).report
        assertEquals("draft", report.chapter.id)
        assertEquals(listOf("must_establish.protagonist.name", "must_occur[0]"), report.results.map { it.contract.path.value })
        assertEquals(listOf(VerificationStatus.SATISFIED, VerificationStatus.PARTIAL), report.results.map { it.status })
        assertTrue(report.results.all { it.evidence.single().verified })
        assertEquals(listOf(contractsFile.toString()), report.contractSources)
        assertTrue(report.source.contains("draft.md"))
        assertEquals(listOf(VerificationStatus.PARTIAL, VerificationStatus.PARTIAL), report.results[1].readings)
        assertEquals(2, llm.requestCount)
        assertEquals(listOf(42, 43), llm.requests.map { it.options.seed })

        arbiter.close()
        assertTrue(llm.closed)
    }

    @Test
    fun `stops after a failed chapter`() = runTest {
        val (draft, contractsFile) = files()
        val llm = FakeLlmClient().enqueueError(LlmConnectionException("down"))
        val arbiter = Arbiter(SingleFileSource(draft), SingleFileContractSource(contractsFile), llm)

        val events = arbiter.verify(listOf("draft", "draft")).toList()

        assertEquals(1, events.count { it is VerificationEvent.Started })
        assertIs<VerificationEvent.Failed>(events.last())
    }

    @Test
    fun `a legacy pair opens with file sources and an Ollama client without network access`() = runTest {
        val (draft, contractsFile) = files()
        val legacy = ProjectLoader().legacy(draft, contractsFile)
        val arbiter = Arbiter.open(legacy.copy(config = legacy.config.copy(llm = LlmConfig(model = "llama3.2:3b"))))

        assertEquals(LlmDescriptor("ollama", "llama3.2:3b", LlmConfig.DEFAULT_OLLAMA_BASE_URL), arbiter.llmDescriptor)
        val chapter = arbiter.load(arbiter.chapters().single().id)
        assertEquals(2, arbiter.contracts(chapter).contracts.size)
        arbiter.close()
    }

    @Test
    fun `backend-unavailable classification`() {
        assertTrue(LlmConnectionException().isBackendUnavailable)
        assertTrue(LlmAuthException().isBackendUnavailable)
        assertTrue(ModelNotFoundException("m", "ollama").isBackendUnavailable)
        listOf(
            LlmResponseException(), LlmOutputTruncatedException(), ContextWindowExceededException(10, 5),
            ConfigException("x"), SourceException("x"), FileReadException("p"), ContractParseException(),
        ).forEach { assertEquals(false, it.isBackendUnavailable, it::class.simpleName) }
    }

    @Test
    fun `exception messages are written for the author`() {
        assertEquals("Model 'gpt-oss:20b' is not available on the ollama backend", ModelNotFoundException("gpt-oss:20b", "ollama").message)
        assertTrue(ContextWindowExceededException(20_000, 8_192).message!!.contains("20000"))
        assertEquals("Failed to read file: a.md", FileReadException("a.md").message)
        assertEquals("a.md", FileReadException("a.md").path)
        assertIs<LlmResponseException>(LlmOutputTruncatedException(partialText = "{"))
    }
}
