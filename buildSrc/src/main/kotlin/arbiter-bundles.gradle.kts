// Bundles: Arbiter with its own trimmed Java runtime, one archive per platform, so nobody needs Java installed
// (decision 0106). `./gradlew :app:bundle` builds this machine's; `./gradlew :app:bundleAll` builds every bundle
// this machine can. A plain `./gradlew build` builds none and downloads nothing.
package buildsrc.convention

import buildsrc.bundles.BundlePlatform
import buildsrc.bundles.BundledRuntime
import buildsrc.bundles.FetchJmods
import buildsrc.bundles.JlinkRuntime
import buildsrc.bundles.JpackageAppImage
import buildsrc.bundles.deleteTree
import org.apache.tools.ant.filters.FixCrLfFilter

plugins {
    `java-base`
}

val bundlesDir: Provider<Directory> = layout.buildDirectory.dir("bundles")
val bundleVersion = project.version.toString()

// The JDK that runs jlink and jpackage here. Gradle finds an installed one or downloads it.
val packagingJdk: Provider<JavaLauncher> = extensions.getByType<JavaToolchainService>().launcherFor {
    languageVersion = JavaLanguageVersion.of(BundledRuntime.FEATURE)
}

// Downloaded jmods live under the Gradle user home: they survive `clean` and are shared between worktrees.
val jmodsCache: File = gradle.gradleUserHomeDir.resolve("caches/arbiter-bundles/${BundledRuntime.RELEASE}")

val host: BundlePlatform? = BundlePlatform.host()

pluginManager.withPlugin("com.gradleup.shadow") {
    val fatJar = tasks.named<Jar>("shadowJar").flatMap { it.archiveFile }
    // jpackage only makes an image for the machine it runs on, so only a Windows x64 machine builds that bundle.
    val buildable = BundlePlatform.entries.filter { platform -> !platform.isWindows || host == platform }
    val bundleTasks = buildable.associateWith { platform -> registerBundle(platform, fatJar) }

    tasks.register("bundleAll") {
        group = "distribution"
        description = "Builds an Arbiter bundle with its own Java runtime for every platform this machine can build."
        dependsOn(bundleTasks.values)
    }

    tasks.register("bundle") {
        group = "distribution"
        description = "Builds the Arbiter bundle with its own Java runtime for this machine's platform."
        val own = host?.let { bundleTasks[it] }
        if (own != null) {
            dependsOn(own)
        } else {
            val machine = "${System.getProperty("os.name")} on ${System.getProperty("os.arch")}"
            doFirst { throw GradleException("Arbiter has no bundle for $machine.") }
        }
    }
}

// Read-only files from a JDK would stop a plain delete on Windows (see deleteTree).
tasks.named<Delete>("clean") {
    val bundles = bundlesDir // a local, so the configuration cache does not have to store the script
    doFirst { deleteTree(bundles.get().asFile) }
}

/** Registers the tasks that build one platform's bundle and returns the one that writes the archive. */
fun registerBundle(platform: BundlePlatform, fatJar: Provider<RegularFile>): TaskProvider<out AbstractArchiveTask> {
    val suffix = platform.taskSuffix
    val bundleName = "arbiter-$bundleVersion-${platform.id}"
    val work = bundlesDir.map { it.dir("work/${platform.id}") }

    val jmods = tasks.register<FetchJmods>("fetchJmods$suffix") {
        description = "Downloads and checks the Temurin ${BundledRuntime.RELEASE} jmods for ${platform.id}."
        url = platform.jmodsUrl
        sha256 = platform.jmodsSha256
        jmodsDir.set(jmodsCache.resolve(platform.id))
    }

    val runtime = tasks.register<JlinkRuntime>("jlinkRuntime$suffix") {
        description = "Links the Java runtime for the ${platform.id} bundle."
        javaLauncher = packagingJdk
        jmodsDir = jmods.flatMap { it.jmodsDir }
        modules = BundledRuntime.MODULES
        runtimeDir = work.map { it.dir("runtime") }
    }

    if (platform.isWindows) {
        val image = tasks.register<JpackageAppImage>("jpackage$suffix") {
            description = "Makes the ${platform.id} app image: arbiter.exe, the jar and the runtime."
            javaLauncher = packagingJdk
            mainJar = fatJar
            runtimeImage = runtime.flatMap { it.runtimeDir }
            appName = "arbiter"
            appVersion = bundleVersion
            appDescription = "Checks prose chapters against their narrative contracts"
            // The launcher does not read the jar manifest's Enable-Native-Access (decision 0100), so pass it here.
            javaOptions = listOf("--enable-native-access=ALL-UNNAMED")
            // A console program: output goes to the terminal that started it, and Ctrl+C stops it.
            extraOptions = listOf("--win-console")
            destination = work.map { it.dir("image") }
        }
        return tasks.register<Zip>("bundle$suffix") {
            group = "distribution"
            description = "Builds $bundleName.zip: arbiter.exe with its own Java runtime."
            archiveFileName = "$bundleName.zip"
            destinationDirectory = bundlesDir
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
            from(image.flatMap { it.destination.dir("arbiter") }) {
                into(bundleName)
            }
        }
    }

    return tasks.register<Tar>("bundle$suffix") {
        group = "distribution"
        description = "Builds $bundleName.tar.gz: bin/arbiter with its own Java runtime."
        archiveFileName = "$bundleName.tar.gz"
        compression = Compression.GZIP
        destinationDirectory = bundlesDir
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
        into(bundleName) {
            from(layout.projectDirectory.file("src/bundle/arbiter.sh")) {
                into("bin")
                rename { "arbiter" }
                filePermissions { unix("rwxr-xr-x") }
                // A shell script with CRLF line ends does not run, whatever Git did on checkout.
                filter<FixCrLfFilter>("eol" to FixCrLfFilter.CrLf.newInstance("lf"))
            }
            from(fatJar) {
                into("lib")
            }
            from(runtime.flatMap { it.runtimeDir }) {
                into("runtime")
                // A Windows build machine has no execute bits to copy, so set them.
                filesMatching(listOf("**/bin/*", "**/lib/jspawnhelper")) {
                    permissions { unix("rwxr-xr-x") }
                }
            }
        }
    }
}
