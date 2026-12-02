package ie.stu.arbiter

import ie.stu.arbiter.eval.EvalCase
import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.llm.LlmRequest
import ie.stu.arbiter.model.ContractPath
import ie.stu.arbiter.model.VerificationStatus
import ie.stu.arbiter.testing.FakeLlmClient
import ie.stu.arbiter.verifier.Replies
import ie.stu.arbiter.verifier.VerificationEvent
import ie.stu.arbiter.watch.FileChanges
import ie.stu.arbiter.watch.FileWatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.time.Duration.Companion.seconds

/** Helpers for the facade and end-to-end tests. */
internal object FacadeFixtures {

    /** A test resource folder or file on disk. */
    fun resource(name: String): Path = Path.of(requireNotNull(FacadeFixtures::class.java.getResource(name)) { name }.toURI())

    /** Copies the tree at [from] to [to] (created) and returns [to]. */
    fun copyTree(from: Path, to: Path): Path {
        Files.walk(from).use { paths ->
            paths.forEach { source ->
                val target = to.resolve(from.relativize(source).toString())
                if (Files.isDirectory(source)) target.createDirectories() else Files.copy(source, target)
            }
        }
        return to
    }

    /** Writes [text] to [relative] under [dir], creating folders, and returns the file. */
    fun write(dir: Path, relative: String, text: String): Path =
        dir.resolve(relative).also { it.parent.createDirectories(); it.writeText(text) }

    /**
     * Every file under [dir] (relative path with '/') mapped to its SHA-256, size and modification time, to prove
     * a tree was not changed.
     */
    fun snapshot(dir: Path): Map<String, String> = Files.walk(dir).use { paths ->
        paths.filter(Files::isRegularFile).toList().associate { file ->
            val hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)).joinToString("") { "%02x".format(it) }
            dir.relativize(file).toString().replace('\\', '/') to "$hash ${Files.size(file)} ${Files.getLastModifiedTime(file).toMillis()}"
        }
    }

    /** The verdict a model that finds everything in order would give for the contract at [path]. */
    fun allMetVerdict(path: String): String = if (path.startsWith("must_not")) "absent" else "fully_met"

    /** The prompt-v2 verdict a perfect model gives for [status], in the vocabulary of the contract at [path]. */
    fun verdictFor(path: String, status: VerificationStatus): String =
        if (path.startsWith("must_not")) {
            when (status) {
                VerificationStatus.SATISFIED -> "absent"
                VerificationStatus.PARTIAL -> "borderline"
                VerificationStatus.VIOLATED -> "present"
                else -> error("$path: a must_not contract cannot expect $status")
            }
        } else {
            when (status) {
                VerificationStatus.SATISFIED -> "fully_met"
                VerificationStatus.PARTIAL -> "partially_met"
                VerificationStatus.NOT_FOUND -> "not_addressed"
                VerificationStatus.VIOLATED -> "contradicted"
                VerificationStatus.ERROR, VerificationStatus.SKIPPED -> error("$status is never expected")
            }
        }

    /** A fake model that answers every contract of [case] with its preferred expected verdict and first quote. */
    fun perfectModel(case: EvalCase): FakeLlmClient = FakeLlmClient().respondWith(
        Replies.answering { path ->
            val expected = requireNotNull(case.expectationFor(ContractPath(path))) { "${case.name}: unexpected contract $path" }
            Replies.Answer(verdictFor(path, expected.preferred), expected.quotes.take(1))
        },
    )

    /** A fake model that answers every contract with [allMetVerdict] and no quotes. */
    fun allMet(): FakeLlmClient = FakeLlmClient().respondWith(Replies.answering { Replies.answer(allMetVerdict(it)) })

    /** The `<chapter …>…</chapter>` block of a prompt-v2 request (the prose the model judges). */
    fun chapterBlock(request: LlmRequest): String =
        requireNotNull(Regex("<chapter[\\s\\S]*?</chapter>").find(request.user)) { "no <chapter> block" }.value

    /** The report of the single `Completed` event for [chapterId] in [events]. */
    fun completed(events: List<VerificationEvent>, chapterId: String) =
        events.filterIsInstance<VerificationEvent.Completed>().single { it.chapter.id == chapterId }.report
}

/**
 * A [FileWatcher] driven by the test: the initial rescan (when asked for), then whatever is [send]t.
 */
internal class ScriptedWatcher : FileWatcher {
    private val batches = Channel<FileChanges>(Channel.UNLIMITED)

    @Volatile
    override var targets: List<WatchTarget> = emptyList()
        private set

    @Volatile
    var cancelled = false
        private set

    /** The factory to put in `WatchSettings.watcher`. */
    val factory: (List<WatchTarget>) -> FileWatcher = { targets ->
        this.targets = targets
        this
    }

    fun send(vararg changed: Path) {
        batches.trySend(FileChanges(changed.map { it.toAbsolutePath().normalize() }.toSet()))
    }

    override fun changes(initialRescan: Boolean): Flow<FileChanges> = flow {
        try {
            if (initialRescan) emit(FileChanges.rescanOf(targets))
            for (batch in batches) emit(batch)
        } finally {
            cancelled = true
        }
    }
}

/**
 * Receives from this channel until an element matches [predicate]; returns everything received, in order. Uses a
 * real-time timeout, so call it from `runBlocking`, not `runTest` (whose virtual clock would fire the timeout while
 * work is running on other dispatchers).
 */
internal suspend fun <T> Channel<T>.receiveUntil(predicate: (T) -> Boolean): List<T> = withTimeout(30.seconds) {
    val seen = mutableListOf<T>()
    do {
        val next = receive()
        seen += next
    } while (!predicate(next))
    seen
}
