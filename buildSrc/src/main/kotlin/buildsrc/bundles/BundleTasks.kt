package buildsrc.bundles

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.jvm.toolchain.JavaLauncher
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.DigestInputStream
import java.security.MessageDigest
import javax.inject.Inject

/**
 * Downloads a Temurin jmods archive, checks its SHA-256 and unpacks its `.jmod` files into [jmodsDir]
 * (decision 0106). The build keeps them under the Gradle user home, so `clean` and new worktrees reuse them.
 */
@DisableCachingByDefault(because = "A checked download, kept outside the build folder")
abstract class FetchJmods : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputDirectory
    abstract val jmodsDir: DirectoryProperty

    @get:Inject
    protected abstract val fs: FileSystemOperations

    @get:Inject
    protected abstract val archives: ArchiveOperations

    @TaskAction
    fun fetch() {
        val source = url.get()
        val download = File(temporaryDir, source.substringAfterLast('/'))
        logger.lifecycle("Downloading $source")

        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        val response = client.send(HttpRequest.newBuilder(URI(source)).build(), HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() != 200) {
            response.body().close()
            throw GradleException("Could not download $source: HTTP ${response.statusCode()}")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(response.body(), digest).use { input ->
            download.outputStream().use { output -> input.copyTo(output) }
        }
        val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        if (!actual.equals(sha256.get(), ignoreCase = true)) {
            download.delete()
            throw GradleException("$source has SHA-256 $actual, not the expected ${sha256.get()}")
        }

        val target = jmodsDir.get().asFile
        fs.delete { delete(target) }
        val tree = if (download.name.endsWith(".zip")) archives.zipTree(download) else archives.tarTree(download)
        fs.copy {
            from(tree) {
                include("**/*.jmod")
                eachFile { path = name }
            }
            includeEmptyDirs = false
            into(target)
        }
        download.delete()
        if (!target.resolve("java.base.jmod").isFile) {
            throw GradleException("$source holds no java.base.jmod")
        }
    }
}

/**
 * Links a Java runtime with only [modules] from [jmodsDir], which may belong to another platform than the build
 * machine's (decision 0106).
 */
@DisableCachingByDefault(because = "Quick to redo; the output is large")
abstract class JlinkRuntime : DefaultTask() {
    /** The JDK whose jlink runs. It must have the same Java version as the jmods. */
    @get:Nested
    abstract val javaLauncher: Property<JavaLauncher>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val jmodsDir: DirectoryProperty

    @get:Input
    abstract val modules: ListProperty<String>

    @get:OutputDirectory
    abstract val runtimeDir: DirectoryProperty

    @get:Inject
    protected abstract val exec: ExecOperations

    @TaskAction
    fun link() {
        val output = runtimeDir.get().asFile
        deleteTree(output) // jlink refuses a folder that exists
        exec.exec {
            commandLine(
                jdkTool(javaLauncher.get(), "jlink"),
                "--module-path", jmodsDir.get().asFile.absolutePath,
                "--add-modules", modules.get().joinToString(","),
                // No --compress: the bundle archive compresses better without it, and the runtime starts faster.
                "--strip-debug",
                "--no-header-files",
                "--no-man-pages",
                "--output", output.absolutePath,
            )
        }
    }
}

/**
 * Makes a jpackage app image (a native launcher, the jar and [runtimeImage]) without an installer
 * (decision 0106). jpackage can only make an image for the machine it runs on.
 */
@DisableCachingByDefault(because = "Quick to redo; the output is large")
abstract class JpackageAppImage : DefaultTask() {
    /** The JDK whose jpackage runs. */
    @get:Nested
    abstract val javaLauncher: Property<JavaLauncher>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mainJar: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val runtimeImage: DirectoryProperty

    @get:Input
    abstract val appName: Property<String>

    @get:Input
    abstract val appVersion: Property<String>

    @get:Input
    abstract val appDescription: Property<String>

    /** Options for the JVM, written into the launcher's configuration. */
    @get:Input
    abstract val javaOptions: ListProperty<String>

    /** Extra jpackage options, such as `--win-console`. */
    @get:Input
    abstract val extraOptions: ListProperty<String>

    /** jpackage writes the image into `<destination>/<appName>`. */
    @get:OutputDirectory
    abstract val destination: DirectoryProperty

    @get:Inject
    protected abstract val exec: ExecOperations

    @get:Inject
    protected abstract val fs: FileSystemOperations

    @TaskAction
    fun pack() {
        val output = destination.get().asFile
        deleteTree(output)
        // jpackage copies everything in --input, so give it a folder holding only the jar.
        val input = File(temporaryDir, "input")
        fs.delete { delete(input) }
        fs.copy {
            from(mainJar)
            into(input)
        }
        val jar = mainJar.get().asFile.name
        exec.exec {
            commandLine(
                buildList {
                    add(jdkTool(javaLauncher.get(), "jpackage"))
                    addAll(listOf("--type", "app-image"))
                    addAll(listOf("--name", appName.get()))
                    addAll(listOf("--app-version", appVersion.get()))
                    addAll(listOf("--description", appDescription.get()))
                    addAll(listOf("--input", input.absolutePath))
                    addAll(listOf("--main-jar", jar))
                    addAll(listOf("--runtime-image", runtimeImage.get().asFile.absolutePath))
                    javaOptions.get().forEach { option -> addAll(listOf("--java-options", option)) }
                    addAll(extraOptions.get())
                    addAll(listOf("--dest", output.absolutePath))
                },
            )
        }
    }
}

/** The path of a JDK tool (`jlink`, `jpackage`) next to the launcher's `java`. */
private fun jdkTool(launcher: JavaLauncher, name: String): String {
    val bin = launcher.executablePath.asFile.parentFile
    val windows = launcher.executablePath.asFile.name.endsWith(".exe")
    return bin.resolve(if (windows) "$name.exe" else name).absolutePath
}

/**
 * Deletes a folder and everything in it. Some JDK builds mark files read-only (the jpackage task this replaces
 * met them), which stops a plain delete on Windows, so every file is made writable first.
 */
internal fun deleteTree(dir: File) {
    if (!dir.exists()) return
    dir.walkBottomUp().forEach { file -> file.setWritable(true) }
    if (!dir.deleteRecursively()) throw GradleException("Could not delete $dir")
}
