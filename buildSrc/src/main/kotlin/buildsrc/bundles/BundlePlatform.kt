package buildsrc.bundles

/**
 * The Java runtime every Arbiter bundle carries (decision 0106): an Eclipse Temurin release, linked down to the
 * modules Arbiter uses.
 *
 * To move to a newer Temurin release, change [RELEASE] and every checksum in [BundlePlatform]. The Adoptium API
 * lists them: `https://api.adoptium.net/v3/assets/latest/25/hotspot?image_type=jmods&vendor=eclipse`.
 */
object BundledRuntime {
    /** The Temurin release whose jmods build the runtimes. */
    const val RELEASE = "jdk-25.0.5.1+2"

    /**
     * Its Java version. The JDK that runs jlink and jpackage on the build machine must have the same one; Gradle's
     * toolchains find or download it.
     */
    const val FEATURE = 25

    /**
     * The modules linked into the runtime. `jdeps --print-module-deps` on the fat jar finds most of them; the rest
     * are loaded as services or by name, which jdeps cannot see.
     */
    val MODULES = listOf(
        "java.base",
        // JNA and Okio (under kaml) log through java.util.logging.
        "java.logging",
        // Mordant and Ktor read the JVM's arguments.
        "java.management",
        // jsoup's HTTP helper links against it; Arbiter never fetches pages, but no code path should fail to link.
        "java.net.http",
        // Legacy console code pages (decision 0852). Character sets are services, invisible to jdeps.
        "jdk.charsets",
        // sun.misc.Unsafe for JNA and coroutines, and ExtendedWatchEventModifier.FILE_TREE for watch on Windows.
        "jdk.unsupported",
    )
}

/**
 * A platform Arbiter is bundled for (decision 0106).
 *
 * Linux and macOS bundles are a `.tar.gz` with a shell launcher, and any machine can build them. The Windows bundle
 * is a `.zip` around a jpackage app image, so its launcher is a real `arbiter.exe`; only a Windows x64 machine can
 * build it.
 */
enum class BundlePlatform(
    /** The name in archive and task names, such as `linux-x64`. */
    val id: String,
    private val temurinOs: String,
    private val temurinArch: String,
    /** SHA-256 of the Temurin jmods archive for this platform, as the Adoptium API gives it. */
    val jmodsSha256: String,
) {
    LINUX_X64("linux-x64", "linux", "x64", "dc3ddb2debedd571473622a77e847dc6627959e7031f0a8ff17ad88b8f4f7f20"),
    LINUX_ARM64("linux-arm64", "linux", "aarch64", "f82ed3990f3921f04936727c65943f4ee76a9aefca246d49e9fe9990f1187f41"),
    MACOS_X64("macos-x64", "mac", "x64", "e6bed093f82af7f89f010e2845a7ebb12659cd795495be342a546eccf157d3b8"),
    MACOS_ARM64("macos-arm64", "mac", "aarch64", "a0ed7960eb9c59bdbebfdb11597760ef76de4a2ac45487fa9cbeabf58ebe4e1a"),
    WINDOWS_X64("windows-x64", "windows", "x64", "27262773630249d4173336a35dd8c10636f18a167a648b1dede6380c07d0f39e"),
    ;

    val isWindows: Boolean get() = temurinOs == "windows"

    /** `LinuxX64` for `linux-x64`, for task names. */
    val taskSuffix: String get() = id.split('-').joinToString("") { part -> part.replaceFirstChar(Char::uppercaseChar) }

    /** Where Temurin publishes this platform's jmods for [BundledRuntime.RELEASE]. */
    val jmodsUrl: String
        get() {
            val release = BundledRuntime.RELEASE
            val tag = release.replace("+", "%2B")
            val version = release.removePrefix("jdk-").replace('+', '_')
            val extension = if (isWindows) "zip" else "tar.gz"
            val feature = BundledRuntime.FEATURE
            return "https://github.com/adoptium/temurin$feature-binaries/releases/download/$tag/" +
                "OpenJDK${feature}U-jmods_${temurinArch}_${temurinOs}_hotspot_$version.$extension"
        }

    companion object {
        /** The platform of the machine running the build, or null when Arbiter has no bundle for it. */
        fun host(): BundlePlatform? {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            val os = when {
                osName.startsWith("windows") -> "windows"
                osName.startsWith("mac") || osName.startsWith("darwin") -> "mac"
                osName.startsWith("linux") -> "linux"
                else -> return null
            }
            val arch = when (System.getProperty("os.arch").orEmpty().lowercase()) {
                "amd64", "x86_64" -> "x64"
                "aarch64", "arm64" -> "aarch64"
                else -> return null
            }
            return entries.firstOrNull { it.temurinOs == os && it.temurinArch == arch }
        }
    }
}
