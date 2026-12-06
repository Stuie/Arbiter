package ie.stu.arbiter.cli.output

import ie.stu.arbiter.ArbiterException
import ie.stu.arbiter.book.BookPart
import ie.stu.arbiter.book.BookProgress
import ie.stu.arbiter.book.BookReport
import ie.stu.arbiter.book.BookResult
import ie.stu.arbiter.book.CountRange
import ie.stu.arbiter.model.ContractOrigin
import ie.stu.arbiter.model.VerificationResult
import ie.stu.arbiter.contracts.ContractWarning
import ie.stu.arbiter.ingest.ChapterRef
import ie.stu.arbiter.isBackendUnavailable
import ie.stu.arbiter.model.ChapterVerificationReport
import ie.stu.arbiter.model.VerificationSummary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * JSON output (finding F33, decision 0851). Each `verify` run is one JSON document:
 *
 * ```
 * { "schemaVersion": 2, "project": …, "failOn": "problems", "exitCode": 1,
 *   "summary": { "chapters", "complete", "failed", "total", "satisfied", "partial", "notFound", "violated", "errors",
 *                "skipped" },
 *   "stats":   { "cacheHits", "cacheMisses", "llmCalls", "promptTokens", "outputTokens", "durationMs" },
 *   "reports": [ ChapterVerificationReport + "complete" + "placeholders" ],
 *   "failures": [ { "chapter", "error", "errorType", "backendUnavailable" } ],
 *   "lint": [ { "severity", "message", "file", "line" } ],
 *   "book": null | { "final", "sources", "summary", "progress", "results": [ … ], "warnings" } }
 * ```
 *
 * `book` (decision 1000) is null when the project has no book files and the run is not `--final`. The top-level
 * `summary` counts chapter results only; the book has its own.
 *
 * Each report is the core `ChapterVerificationReport` (results with every evidence quote, its `verified` flag and
 * its character `span`, the cached flag, timings, warnings and `RunStats`) plus two keys: `complete` (false for
 * the partial report of a chapter that failed part-way) and `placeholders` (Neo placeholder marks left in the
 * chapter; null when unknown). Readers that ignore unknown keys can decode each report as a
 * `ChapterVerificationReport`.
 */
object JsonOutput {
    /** Pretty-printed output, for files and people. */
    val pretty: Json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /** One-line output, for JSON Lines (watch mode). */
    val compact: Json = Json { encodeDefaults = true }

    /** A `verify` run as one pretty-printed JSON document. */
    fun verifyRun(run: VerifyRun): String = pretty.encodeToString(JsonElement.serializer(), verifyRunElement(run))

    /** The JSON tree of a `verify` run. */
    fun verifyRunElement(run: VerifyRun): JsonObject = buildJsonObject {
        put("schemaVersion", SCHEMA_VERSION)
        put("project", run.project)
        put("failOn", run.failOn.name.lowercase())
        put("exitCode", run.exitCode)
        putJsonObject("summary") { summary(run.summary, run.outcomes.size, run.outcomes.count { it.complete }, run.failures.size) }
        put("stats", stats(run.outcomes.mapNotNull { it.report }))
        putJsonArray("reports") { run.outcomes.forEach { o -> o.report?.let { add(report(it, o.complete, o.placeholders)) } } }
        putJsonArray("failures") { run.failures.forEach { add(failure(it.chapter, it.error!!)) } }
        putJsonArray("lint") { run.lint.forEach { add(warning(it)) } }
        put("book", run.book?.let(::book) ?: JsonNull)
    }

    /** The book section. */
    fun book(report: BookReport): JsonObject = buildJsonObject {
        put("final", report.final)
        put("sources", strings(report.sources))
        putJsonObject("summary") {
            val s = report.summary
            put("total", s.total)
            put("satisfied", s.satisfied)
            put("partial", s.partial)
            put("notFound", s.notFound)
            put("violated", s.violated)
            put("errors", s.errors)
            put("skipped", s.skipped)
        }
        put("progress", progress(report.progress))
        putJsonArray("results") { report.results.forEach { add(bookResult(it)) } }
        put("warnings", strings(report.warnings))
    }

    /** The draft's progress. */
    fun progress(p: BookProgress): JsonObject = buildJsonObject {
        put("words", p.words)
        put("wordsTarget", range(p.wordsTarget))
        put("chapters", p.chapters)
        put("chaptersTarget", range(p.chaptersTarget))
        put("prologues", p.prologues)
        put("epilogues", p.epilogues)
        put("others", p.others)
        put("placeholders", p.placeholders)
        putJsonArray("unwritten") { p.unwritten.forEach { add(chapter(it)) } }
        putJsonArray("short") { p.short.forEach { add(chapter(it)) } }
        put("chapterWordsTarget", range(p.chapterWordsTarget))
    }

    /** One book result with its parts. */
    fun bookResult(r: BookResult): JsonObject = buildJsonObject {
        put("path", r.path)
        put("description", r.description)
        put("status", r.status.name)
        put("note", r.note)
        put("placement", r.placement)
        put("category", r.category?.key)
        put("origin", origin(r.origin))
        putJsonArray("parts") { r.parts.forEach { add(part(it)) } }
    }

    private fun part(p: BookPart): JsonObject = buildJsonObject {
        put("chapter", chapter(p.chapter))
        put("status", p.status.name)
        put("note", p.note)
        put("result", p.result?.let { pretty.encodeToJsonElement(VerificationResult.serializer(), it) } ?: JsonNull)
    }

    private fun range(r: CountRange?): JsonElement = r?.let {
        buildJsonObject {
            put("min", it.min)
            put("max", it.max)
        }
    } ?: JsonNull

    private fun origin(o: ContractOrigin?): JsonElement = o?.let { pretty.encodeToJsonElement(ContractOrigin.serializer(), it) } ?: JsonNull

    /**
     * The document for a `verify` run that stopped before checking anything (a project or chapter problem, exit 2;
     * the backend unavailable, exit 3): the same shape as [verifyRunElement], with no reports and one failure whose
     * `chapter` is null, so `--format json` output is always valid JSON (decision 0908).
     */
    fun stopped(
        project: String?,
        failOn: String?,
        exitCode: Int,
        error: String,
        errorType: String?,
        backendUnavailable: Boolean,
        lint: List<ContractWarning> = emptyList(),
    ): String = pretty.encodeToString(
        JsonElement.serializer(),
        buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put("project", project)
            put("failOn", failOn)
            put("exitCode", exitCode)
            putJsonObject("summary") { summary(VerificationSummary.fromResults(emptyList()), 0, 0, 0) }
            put("stats", stats(emptyList()))
            putJsonArray("reports") {}
            putJsonArray("failures") {
                add(
                    buildJsonObject {
                        put("chapter", JsonNull)
                        put("error", error)
                        put("errorType", errorType)
                        put("backendUnavailable", backendUnavailable)
                    }
                )
            }
            putJsonArray("lint") { lint.forEach { add(warning(it)) } }
            put("book", JsonNull)
        },
    )

    /** One report with the CLI's extra keys. */
    fun report(report: ChapterVerificationReport, complete: Boolean = true, placeholders: Int? = null): JsonObject {
        val base = pretty.encodeToJsonElement(ChapterVerificationReport.serializer(), report).jsonObject
        return JsonObject(base + mapOf("complete" to JsonPrimitive(complete), "placeholders" to (placeholders?.let(::JsonPrimitive) ?: JsonNull)))
    }

    /** A chapter that was not (completely) verified. */
    fun failure(chapter: ChapterRef, error: ArbiterException): JsonObject = buildJsonObject {
        put("chapter", chapter(chapter))
        put("error", error.message)
        put("errorType", error::class.simpleName)
        put("backendUnavailable", error.isBackendUnavailable)
    }

    /** A chapter reference. */
    fun chapter(ref: ChapterRef): JsonElement = pretty.encodeToJsonElement(ChapterRef.serializer(), ref)

    /** A contract warning. */
    fun warning(w: ContractWarning): JsonObject = buildJsonObject {
        put("severity", w.severity.name.lowercase())
        put("message", w.message)
        put("file", w.file)
        put("line", w.line)
    }

    /** Totals of the run statistics of [reports]. */
    fun stats(reports: List<ChapterVerificationReport>): JsonObject = buildJsonObject {
        val s = reports.map { it.stats }
        put("cacheHits", s.sumOf { it.cacheHits })
        put("cacheMisses", s.sumOf { it.cacheMisses })
        put("llmCalls", s.sumOf { it.llmCalls })
        put("promptTokens", s.mapNotNull { it.promptTokens }.takeIf { it.isNotEmpty() }?.sum())
        put("outputTokens", s.mapNotNull { it.outputTokens }.takeIf { it.isNotEmpty() }?.sum())
        put("durationMs", s.sumOf { it.durationMs })
    }

    private fun JsonObjectBuilder.summary(s: VerificationSummary, chapters: Int, complete: Int, failed: Int) {
        put("chapters", chapters)
        put("complete", complete)
        put("failed", failed)
        put("total", s.total)
        put("satisfied", s.satisfied)
        put("partial", s.partial)
        put("notFound", s.notFound)
        put("violated", s.violated)
        put("errors", s.errors)
        put("skipped", s.skipped)
    }

    /** A list of strings as a JSON array. */
    fun strings(values: Iterable<String>): JsonArray = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }

    /** The version of the CLI's JSON documents (matches the report schema version). */
    const val SCHEMA_VERSION: Int = 2
}
