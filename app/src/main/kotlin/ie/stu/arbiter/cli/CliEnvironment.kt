package ie.stu.arbiter.cli

import ie.stu.arbiter.ingest.WatchTarget
import ie.stu.arbiter.llm.LlmClient
import ie.stu.arbiter.llm.LlmClients
import ie.stu.arbiter.project.LlmConfig
import ie.stu.arbiter.project.ProjectLoader
import ie.stu.arbiter.watch.FileWatcher
import java.nio.charset.Charset
import java.nio.file.Path
import java.time.Clock

/**
 * Everything the commands take from the outside world, so tests can replace it (a temporary working folder, a
 * fake model, a scripted file watcher). [system] is what the real `arbiter` program uses.
 *
 * @property workingDir the folder `arbiter` was started in; projects are looked for from here.
 * @property llmFactory creates the model client for a backend configuration.
 * @property projectLoader finds and loads `arbiter.yaml` projects and legacy layouts.
 * @property watcherFactory builds the file watcher for `arbiter watch`; null for the default (native or polling).
 * @property stdoutCharset the character set of standard output when it cannot show every character (a Windows
 *   console on an old code page); text output is then folded to characters it can show. Null when it can show
 *   everything (UTF-8, or tests).
 * @property stderrCharset the same for standard error.
 * @property clock the time shown in watch-mode headers.
 * @property version the program version shown by `--version`.
 */
class CliEnvironment(
    val workingDir: Path,
    val llmFactory: (LlmConfig) -> LlmClient = LlmClients::create,
    val projectLoader: ProjectLoader = ProjectLoader(),
    val watcherFactory: ((List<WatchTarget>) -> FileWatcher)? = null,
    val stdoutCharset: Charset? = null,
    val stderrCharset: Charset? = null,
    val clock: Clock = Clock.systemDefaultZone(),
    val version: String = DEFAULT_VERSION,
) {
    companion object {
        /** Shown by `--version` when the program was not started from the packaged jar. */
        const val DEFAULT_VERSION: String = "development build"

        /** The environment of the real program, started in the JVM's working directory. */
        fun system(stdoutCharset: Charset? = null, stderrCharset: Charset? = null): CliEnvironment = CliEnvironment(
            workingDir = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize(),
            stdoutCharset = stdoutCharset,
            stderrCharset = stderrCharset,
            version = CliEnvironment::class.java.`package`?.implementationVersion ?: DEFAULT_VERSION,
        )
    }
}
