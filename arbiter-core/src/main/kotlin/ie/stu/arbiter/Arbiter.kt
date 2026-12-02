package ie.stu.arbiter

import ie.stu.arbiter.cache.JsonDirectoryCacheStore
import ie.stu.arbiter.contracts.ContractSet
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.ContractSources
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.ingest.ManuscriptSources
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmClients
import ie.stu.arbiter.llm.LlmDescriptor
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.project.ContractsConfig
import ie.stu.arbiter.project.IngestConfig
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.SourceConfig
import ie.stu.arbiter.project.SourceType
import ie.stu.arbiter.verifier.ChapterVerifier
import ie.stu.arbiter.verifier.DefaultChapterVerifier
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Facade over a manuscript source, a contract source, an LLM client and a verifier: the API the CLI uses now and
 * a GUI will use later (plan F13, F32).
 *
 * Phase 1 version: a thin wiring of the new interfaces with the legacy-mode factory [legacy]. The INT workstream
 * rebuilds this facade in Phase 3 (project loading, lint, watch, doctor).
 *
 * @property manuscript where chapters come from.
 * @property contractSource where contracts come from.
 * @property defaultOptions options used when [verify] is called without any.
 */
class Arbiter(
    val manuscript: ManuscriptSource,
    val contractSource: ContractSource,
    private val llm: LlmClient,
    private val verifier: ChapterVerifier = DefaultChapterVerifier(llm),
    val defaultOptions: VerifyOptions = VerifyOptions(),
) {
    /** The backend and model in use. */
    val llmDescriptor: LlmDescriptor get() = llm.descriptor

    /** The manuscript's chapters in reading order (blocking I/O). */
    fun chapters(): List<ChapterRef> = manuscript.chapters()

    /** Loads one chapter (blocking I/O). */
    fun load(chapterId: String): ManuscriptChapter = manuscript.load(chapterId)

    /** The contracts for [chapter] (blocking I/O). */
    fun contracts(chapter: ManuscriptChapter): ContractSet = contractSource.contractsFor(chapter)

    /** Verifies an already loaded chapter against [contracts]. */
    fun verify(
        chapter: ManuscriptChapter,
        contracts: ContractSet,
        options: VerifyOptions = defaultOptions,
    ): Flow<VerificationEvent> = verifier.verify(chapter, contracts, options)

    /**
     * Loads and verifies the chapters [chapterIds] (all chapters when null), one after another, emitting each
     * chapter's events. Stops after the first [VerificationEvent.Failed] (the backend is unusable).
     */
    fun verify(chapterIds: List<String>? = null, options: VerifyOptions = defaultOptions): Flow<VerificationEvent> =
        flow {
            val ids = chapterIds ?: withContext(Dispatchers.IO) { chapters() }.map { it.id }
            for (id in ids) {
                val chapter = withContext(Dispatchers.IO) { load(id) }
                val contracts = withContext(Dispatchers.IO) { contracts(chapter) }
                var failed = false
                verifier.verify(chapter, contracts, options).collect { event ->
                    emit(event)
                    if (event is VerificationEvent.Failed) failed = true
                }
                if (failed) return@flow
            }
        }

    /** Checks the LLM backend (never throws for backend problems). */
    suspend fun health(): LlmHealth = llm.health()

    /** Releases the LLM client. */
    suspend fun close() {
        llm.close()
    }

    companion object {
        /**
         * Legacy mode (no `arbiter.yaml`): one draft file verified against one YAML contracts file. Results are
         * cached in `.arbiter/cache/` beside the contracts file (plan §3).
         *
         * @param draft the chapter file (`draft.md`).
         * @param contracts the contracts file (`contracts.yaml`).
         * @param llmConfig backend settings (defaults: local Ollama, `gpt-oss:20b`).
         * @param options default verification options.
         * @throws ConfigException if the backend is unsupported.
         */
        fun legacy(
            draft: Path,
            contracts: Path,
            llmConfig: LlmConfig = LlmConfig(),
            options: VerifyOptions = VerifyOptions(),
        ): Arbiter {
            val draftPath = draft.toAbsolutePath().normalize()
            val contractsPath = contracts.toAbsolutePath().normalize()
            val projectDir = contractsPath.parent ?: draftPath.parent
            val manuscript = ManuscriptSources.create(
                SourceConfig(type = SourceType.FILE, path = draftPath.toString()),
                IngestConfig(),
                projectDir,
            )
            val contractSource = ContractSources.create(ContractsConfig(), projectDir, legacyFile = contractsPath)
            val llm = LlmClients.create(llmConfig)
            val cache = JsonDirectoryCacheStore(projectDir.resolve(".arbiter").resolve("cache"))
            return Arbiter(manuscript, contractSource, llm, DefaultChapterVerifier(llm, cache), options)
        }
    }
}
