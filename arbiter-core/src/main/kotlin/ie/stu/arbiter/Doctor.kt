package ie.stu.arbiter

import ie.stu.arbiter.DoctorCheck.Kind
import ie.stu.arbiter.DoctorCheck.Status
import ie.stu.arbiter.contracts.ContractSource
import ie.stu.arbiter.contracts.Severity
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.ingest.ManuscriptChapter
import ie.stu.arbiter.ingest.ManuscriptSource
import ie.stu.arbiter.llm.ConservativeTokenEstimator
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmHealth
import ie.stu.arbiter.llm.ReasoningEffort
import ie.stu.arbiter.project.Project
import ie.stu.arbiter.verifier.OutputBudget
import ie.stu.arbiter.verifier.VerifyOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.text.NumberFormat
import java.util.Locale

/**
 * Runs the checks of [Arbiter.doctor] (decision 0806). Every check catches what it can go wrong with and turns it
 * into an [Status.ERROR] check, so a broken setup still gets a full report.
 */
internal class Doctor(
    private val project: Project?,
    private val manuscript: ManuscriptSource,
    private val contracts: ContractSource,
    private val backend: LlmHandle,
    private val options: VerifyOptions,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val checks = mutableListOf<DoctorCheck>()
    private var health: LlmHealth? = null

    suspend fun run(): DoctorReport {
        checkConfig()
        val chapters = checkSource()
        val loaded = if (chapters != null) checkChapters(chapters) else {
            skip(Kind.CHAPTERS, "Not checked: the chapters could not be listed.")
            null
        }
        if (chapters != null && loaded != null) checkContracts(chapters, loaded) else {
            skip(Kind.CONTRACTS, "Not checked: the chapters could not be listed.")
        }
        val client = checkBackend()
        checkModel(client)
        checkContext(loaded)
        checkCache()
        return DoctorReport(checks.toList(), health)
    }

    private fun add(kind: Kind, status: Status, message: String, hint: String? = null) {
        checks += DoctorCheck(kind, status, message, hint)
    }

    private fun skip(kind: Kind, message: String) = add(kind, Status.INFO, message)

    private suspend fun <T> io(block: () -> T): T = withContext(ioDispatcher) { block() }

    private fun describe(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName.orEmpty()

    private fun checkConfig() {
        val p = project
        when {
            p == null -> add(Kind.CONFIG, Status.INFO, "No project: this Arbiter was wired directly.")
            p.warnings.isNotEmpty() -> add(Kind.CONFIG, Status.WARNING, "${p.description}\n" + p.warnings.joinToString("\n"))
            else -> add(Kind.CONFIG, Status.OK, p.description)
        }
    }

    private suspend fun checkSource(): List<ChapterRef>? {
        val description = try {
            manuscript.description
        } catch (e: Exception) {
            rethrowCancellation(e)
            "the manuscript source"
        }
        return try {
            io { manuscript.chapters() }.also { add(Kind.SOURCE, Status.OK, description) }
        } catch (e: Exception) {
            rethrowCancellation(e)
            add(Kind.SOURCE, Status.ERROR, "$description: ${describe(e)}", "Check source.path and source.book in arbiter.yaml.")
            null
        }
    }

    private suspend fun checkChapters(chapters: List<ChapterRef>): List<ManuscriptChapter> {
        if (chapters.isEmpty()) {
            add(Kind.CHAPTERS, Status.WARNING, "No chapters found.", "Check that source.path points at the manuscript and, for single files, the split setting.")
            return emptyList()
        }
        val loaded = mutableListOf<ManuscriptChapter>()
        val failed = mutableListOf<String>()
        for (ref in chapters) {
            try {
                loaded += io { manuscript.load(ref.id) }
            } catch (e: Exception) {
                rethrowCancellation(e)
                failed += "${ref.displayName} (${ref.id}): ${describe(e)}"
            }
        }
        val words = loaded.sumOf { it.wordCount }
        val placeholders = loaded.sumOf { it.placeholderCount }
        val withWarnings = loaded.filter { it.warnings.isNotEmpty() }
        val summary = buildString {
            append("${chapters.size} chapter${plural(chapters.size)}, ${number(words)} words")
            if (placeholders > 0) append(", ${number(placeholders)} placeholder${plural(placeholders)}")
        }
        when {
            failed.isNotEmpty() -> add(
                Kind.CHAPTERS, Status.ERROR,
                "$summary; ${failed.size} cannot be read:\n" + failed.joinToString("\n") { "  $it" },
            )
            withWarnings.isNotEmpty() -> add(
                Kind.CHAPTERS, Status.WARNING,
                "$summary; ${withWarnings.size} with ingest warnings:\n" +
                    withWarnings.joinToString("\n") { c -> "  ${c.ref.displayName}: ${c.warnings.joinToString("; ")}" },
                "Run 'arbiter show <chapter>' to see the text Arbiter sends.",
            )
            else -> add(Kind.CHAPTERS, Status.OK, summary)
        }
        return loaded
    }

    private suspend fun checkContracts(chapters: List<ChapterRef>, loaded: List<ManuscriptChapter>) {
        try {
            val sets = io { loaded.map { contracts.contractsFor(it) } }
            val lint = io { contracts.lint(chapters) }
            val warnings = (sets.flatMap { it.warnings } + lint).distinct()
            val errors = warnings.count { it.severity == Severity.ERROR }
            val problems = warnings.count { it.severity == Severity.WARNING }
            val total = sets.sumOf { it.contracts.size }
            val without = sets.count { it.contracts.isEmpty() }
            val message = buildString {
                append("${number(total)} contract${plural(total)} for ${loaded.size} chapter${plural(loaded.size)}")
                if (without > 0) append(" ($without without any)")
                append("; $errors error${plural(errors)}, $problems warning${plural(problems)}")
            }
            val hint = "Run 'arbiter contracts' for details."
            when {
                errors > 0 -> add(Kind.CONTRACTS, Status.ERROR, message, hint)
                problems > 0 -> add(Kind.CONTRACTS, Status.WARNING, message, hint)
                total == 0 -> add(Kind.CONTRACTS, Status.WARNING, message, "Add contract files (see contracts.dir), or run 'arbiter init'.")
                else -> add(Kind.CONTRACTS, Status.OK, message)
            }
        } catch (e: Exception) {
            rethrowCancellation(e)
            add(Kind.CONTRACTS, Status.ERROR, "The contracts cannot be read: ${describe(e)}")
        }
    }

    private suspend fun checkBackend(): LlmClient? {
        val client = try {
            backend.client()
        } catch (e: Exception) {
            rethrowCancellation(e)
            add(Kind.BACKEND, Status.ERROR, "The LLM client cannot be created: ${describe(e)}", "Check the llm section of arbiter.yaml.")
            return null
        }
        val descriptor = client.descriptor
        val where = "${descriptor.backend} ${descriptor.model}" + (descriptor.baseUrl?.let { " at $it" } ?: "")
        val h = try {
            client.health()
        } catch (e: Exception) {
            rethrowCancellation(e)
            LlmHealth(reachable = false, modelAvailable = false, message = describe(e))
        }
        health = h
        if (h.reachable) add(Kind.BACKEND, Status.OK, where)
        else add(Kind.BACKEND, Status.ERROR, "$where is not reachable" + (h.message?.let { ": $it" } ?: ""))
        return client
    }

    private fun checkModel(client: LlmClient?) {
        val h = health
        if (client == null || h == null || !h.reachable) {
            skip(Kind.MODEL, "Not checked: the backend is not available.")
            return
        }
        val model = client.descriptor.model
        if (!h.modelAvailable) {
            add(Kind.MODEL, Status.ERROR, "Model '$model' is not available" + (h.message?.let { ": $it" } ?: ""))
            return
        }
        val wantsReasoning = !options.reasoningOff
        when (h.supportsReasoning) {
            false -> if (wantsReasoning) {
                add(
                    Kind.MODEL, Status.WARNING,
                    "Model '$model' is available but does not support reasoning effort; it will be left out of requests.",
                    "Set llm.reasoning: off to silence this.",
                )
            } else {
                add(Kind.MODEL, Status.OK, "Model '$model' is available.")
            }
            true -> add(Kind.MODEL, Status.OK, "Model '$model' is available and supports reasoning effort.")
            null -> add(Kind.MODEL, Status.OK, "Model '$model' is available.")
        }
    }

    private fun checkContext(loaded: List<ManuscriptChapter>?) {
        val maximum = health?.modelContextLength
        if (maximum == null) {
            skip(Kind.CONTEXT, "The model's context window is unknown.")
            return
        }
        val configured = options.llmOptions.contextTokens
        val window = configured?.coerceAtMost(maximum) ?: maximum
        val longest = loaded?.maxByOrNull { it.text.length }
        val needed = longest?.let { estimateNeeded(it) }
        val windowText = if (configured == null) {
            "${number(maximum)} tokens (sized per request up to the model maximum)"
        } else {
            "${number(window)} tokens configured (model maximum ${number(maximum)})"
        }
        val longestText = if (longest != null && needed != null) {
            "; the longest chapter (${longest.ref.displayName}) needs about ${number(needed)} with the prompt and answer"
        } else {
            ""
        }
        when {
            configured != null && configured > maximum -> add(
                Kind.CONTEXT, Status.WARNING,
                "llm.context_tokens ${number(configured)} is more than the model's maximum ${number(maximum)}; ${number(maximum)} is used$longestText.",
                "Lower llm.context_tokens or set it to auto.",
            )
            needed != null && needed > window -> add(
                Kind.CONTEXT, Status.WARNING,
                "$windowText$longestText, which does not fit.",
                "Raise llm.context_tokens (or use auto), lower verify.max_batch, split the chapter, or use a model with a larger context.",
            )
            else -> add(Kind.CONTEXT, Status.OK, "$windowText$longestText.")
        }
    }

    /**
     * A conservative estimate of the tokens a full batch on [chapter] needs: the chapter text, an allowance for
     * the rules and the contract list, and the output budget of a full batch at the highest automatic tier.
     */
    private fun estimateNeeded(chapter: ManuscriptChapter): Int {
        val effort = if (options.reasoningOff) null else options.reasoning ?: ReasoningEffort.MEDIUM
        return ConservativeTokenEstimator.estimateText(chapter.text) + PROMPT_ALLOWANCE +
            OutputBudget.forCall(options.maxBatchSize, effort)
    }

    private suspend fun checkCache() {
        val p = project
        when {
            p == null -> skip(Kind.CACHE, "Unknown: this Arbiter was wired directly.")
            p.cacheDir == null -> {
                if (p.config.cache.enabled) {
                    add(Kind.CACHE, Status.WARNING, "Caching is off because no safe cache folder was found (see Config).")
                } else {
                    skip(Kind.CACHE, "Caching is off (cache.enabled: false).")
                }
            }
            !options.useCache -> skip(Kind.CACHE, "Caching is off for this run (${p.cacheDir}).")
            else -> io { writable(p.cacheDir) }
        }
    }

    private fun writable(dir: Path) {
        try {
            if (Files.exists(dir)) {
                if (!Files.isDirectory(dir)) {
                    add(Kind.CACHE, Status.ERROR, "$dir exists but is not a folder.", "Set cache.dir to a folder.")
                    return
                }
                val probe = Files.createTempFile(dir, ".arbiter-doctor-", ".tmp")
                Files.deleteIfExists(probe)
                add(Kind.CACHE, Status.OK, "$dir (writable)")
                return
            }
            var ancestor: Path? = dir.parent
            while (ancestor != null && !Files.exists(ancestor)) ancestor = ancestor.parent
            if (ancestor != null && Files.isDirectory(ancestor) && Files.isWritable(ancestor)) {
                add(Kind.CACHE, Status.OK, "$dir (created on the first save)")
            } else {
                add(Kind.CACHE, Status.ERROR, "$dir cannot be created: ${ancestor ?: "no parent folder"} is not writable.", "Set cache.dir to a writable folder.")
            }
        } catch (e: IOException) {
            add(Kind.CACHE, Status.ERROR, "$dir is not writable: ${describe(e)}", "Set cache.dir to a writable folder, or turn caching off.")
        } catch (e: SecurityException) {
            add(Kind.CACHE, Status.ERROR, "$dir is not writable: ${describe(e)}", "Set cache.dir to a writable folder, or turn caching off.")
        }
    }

    private fun rethrowCancellation(e: Exception) {
        if (e is CancellationException) throw e
    }

    private fun plural(n: Int) = if (n == 1) "" else "s"

    private fun number(n: Int): String = NumberFormat.getIntegerInstance(Locale.ENGLISH).format(n)

    private companion object {
        /** Tokens allowed for the system rules and the contract list in a full batch. */
        const val PROMPT_ALLOWANCE = 2048
    }
}
