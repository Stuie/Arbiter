package ie.stu.arbiter.cli

import com.github.ajalt.clikt.testing.CliktCommandTestResult
import com.github.ajalt.clikt.testing.test
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.llm.LlmResponse
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.watch.FileChanges
import ie.stu.arbiter.watch.FileWatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** Builds projects, fake models and CLIs for the command tests. Nothing here calls a real model. */
internal object CliTestSupport {

    /** The prose of the standard one-chapter test project. */
    val CHAPTER_TEXT: String = """
        Renick Val wiped the sweat from his forehead. The tavern was loud with dock workers.

        * * *

        Mara found the forged letter under the bar and hid it in her sleeve.
    """.trimIndent() + "\n"

    /** The standard contracts: one per category tier. Paths: must_establish[0], must_occur[0], must_not[0]. */
    val CONTRACTS_MD: String = """
        ---
        chapter: 1
        ---
        ## Must establish
        - Renick's name
        ## Must occur
        - Mara finds the forged letter
        ## Must not
        - No exposition dump about the war
    """.trimIndent() + "\n"

    /** Writes a one-chapter `file` project into [dir] and returns [dir]. [extraYaml] is appended to arbiter.yaml. */
    fun project(dir: Path, extraYaml: String = "", contracts: String = CONTRACTS_MD): Path {
        write(dir, "arbiter.yaml", "source:\n  type: file\n  path: chapter.md\ncontracts:\n  dir: contracts\n$extraYaml")
        write(dir, "chapter.md", CHAPTER_TEXT)
        write(dir, "contracts/chapter-01.md", contracts)
        return dir
    }

    /** Writes a two-chapter `folder` project (chapters/01, chapters/02, each with its own contracts.md). */
    fun twoChapterProject(dir: Path): Path {
        write(dir, "arbiter.yaml", "source:\n  type: folder\n  path: chapters\n")
        write(dir, "chapters/01/draft.md", CHAPTER_TEXT)
        write(dir, "chapters/01/contracts.md", "## Must occur\n- Mara finds the forged letter\n")
        write(dir, "chapters/02/draft.md", "Renick left the tavern at dawn.\n")
        write(dir, "chapters/02/contracts.md", "## Must occur\n- Renick leaves the tavern\n")
        return dir
    }

    /** Writes [text] to [relative] under [dir], creating folders. */
    fun write(dir: Path, relative: String, text: String): Path =
        dir.resolve(relative).also { it.parent.createDirectories(); it.writeText(text) }

    /** The repository's eval corpus (tests run in the `app` folder). */
    fun corpus(): Path = Path.of("..", "eval", "corpus").toAbsolutePath().normalize()

    /** Copies the tree at [from] into [to] and returns [to]. */
    fun copyTree(from: Path, to: Path): Path {
        Files.walk(from).use { paths ->
            paths.forEach { source ->
                val target = to.resolve(from.relativize(source).toString())
                if (Files.isDirectory(source)) target.createDirectories() else Files.copy(source, target)
            }
        }
        return to
    }

    /** One answer in the prompt-v2 reply format. */
    data class Answer(val verdict: String, val quotes: List<String> = emptyList(), val confidence: String = "high", val note: String = "")

    private val CONTRACT = Regex("<contract id=\"(c\\d+)\" name=\"([^\"]*)\"")

    /** The (prompt id, contract path) pairs a request asks about. */
    fun contractsIn(request: LlmRequest): List<Pair<String, String>> =
        CONTRACT.findAll(request.user).map { it.groupValues[1] to it.groupValues[2].replace("&quot;", "\"").replace("&amp;", "&") }.toList()

    /** A reply answering every contract of [request] with [answer] (by contract path). */
    fun reply(request: LlmRequest, answer: (String) -> Answer): LlmResponse {
        val items = contractsIn(request).map { (id, path) ->
            val a = answer(path)
            buildJsonObject {
                put("id", id)
                put("quotes", JsonArray(a.quotes.map(::JsonPrimitive)))
                put("verdict", a.verdict)
                put("confidence", a.confidence)
                put("note", a.note)
            }
        }
        return LlmResponse(buildJsonObject { put("results", JsonArray(items)) }.toString(), finishReason = LlmResponse.FINISH_STOP)
    }

    /** The verdict a model gives when everything is in order. */
    fun allMet(path: String): Answer {
        val p = path.removePrefix("book.")
        return when {
            p.startsWith("must_not") || p.startsWith("canon") || p.startsWith("continuity.") -> Answer("absent")
            p.startsWith("must_establish") -> Answer("fully_met", listOf("Renick Val wiped the sweat from his forehead"))
            else -> Answer("fully_met", listOf("Mara found the forged letter under the bar"))
        }
    }

    /** A fake model answering with [answer]. */
    fun model(answer: (String) -> Answer = ::allMet): FakeLlmClient = FakeLlmClient().respondWith { reply(it, answer) }

    /**
     * A CLI working in [dir] with [llm] as every model; [configs] records the backend settings asked for.
     */
    fun cli(
        dir: Path,
        llm: FakeLlmClient = model(),
        configs: MutableList<LlmConfig> = mutableListOf(),
        watcher: ((List<WatchTarget>) -> FileWatcher)? = null,
        cacheRoot: Path = dir.resolve(".fallback-cache"),
    ): ArbiterCli = ArbiterCli.create(
        CliEnvironment(
            workingDir = dir,
            llmFactory = { config -> configs += config; llm },
            projectLoader = ProjectLoader(fallbackCacheRoot = cacheRoot, userHome = dir),
            watcherFactory = watcher,
            clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC),
            version = "9.9.9-test",
        ),
    )

    /** Runs [args] through Clikt's test harness. */
    fun ArbiterCli.run(vararg args: String): CliktCommandTestResult = test(args.toList())
}

/**
 * A file watcher for tests: the initial rescan (when asked), then each batch in [batches], then the flow ends
 * (which ends `arbiter watch`).
 */
internal class ScriptedWatcher(private val batches: List<Set<Path>>) : FileWatcher {
    override var targets: List<WatchTarget> = emptyList()
        private set

    val factory: (List<WatchTarget>) -> FileWatcher = { targets ->
        this.targets = targets
        this
    }

    override fun changes(initialRescan: Boolean): Flow<FileChanges> = flow {
        if (initialRescan) emit(FileChanges.rescanOf(targets))
        batches.forEach { emit(FileChanges(it.map { p -> p.toAbsolutePath().normalize() }.toSet())) }
    }
}
