# 0106. Bundles: Arbiter with its own Java runtime, one archive per platform

- Status: Proposed
- Date: 2026-12-08
- Workstream: FND

## Context
Running Arbiter meant installing Java, building the fat jar and writing an alias for `java -jar …`. The owner wants a plain `arbiter` command on Windows, macOS and Linux that anyone can install. The old `jpackage` task made a Windows app image holding the whole JDK and the thin jar as well as the fat one, and nothing put it on the PATH. Bundles are the first step; publishing them through package managers comes later (see Consequences).

## Decision
- **Bundles:** one archive per platform, holding the fat jar and a Java runtime that jlink has cut down to the modules Arbiter uses. Running one needs no Java installed.
  - Platforms: `linux-x64`, `linux-arm64`, `macos-x64` and `macos-arm64` as `.tar.gz`, and `windows-x64` as `.zip`. Each is named `arbiter-<version>-<platform>`, and so is the folder inside it.
  - **Linux and macOS** bundles hold `bin/arbiter`, `lib/arbiter.jar` and `runtime/`. `bin/arbiter` is a POSIX shell launcher: it follows symbolic links to find the bundle, then runs `runtime/bin/java -jar lib/arbiter.jar`. Any build machine can make these bundles, because jlink can link another platform's jmods.
  - **Windows:** the bundle is a jpackage app image: `arbiter.exe` (built with `--win-console`), `app/` and `runtime/`. The launcher is a real executable because a `.bat` launcher would make Ctrl+C in `arbiter watch` ask "Terminate batch job (Y/N)?", and winget's portable installs want an `.exe`. jpackage builds only for the machine it runs on, so only a Windows x64 machine builds this bundle. The launcher passes `--enable-native-access=ALL-UNNAMED` itself, because it does not read the jar manifest's attribute (decision 0100).
- **Runtime:** Eclipse Temurin, pinned in `buildSrc/src/main/kotlin/buildsrc/bundles/BundlePlatform.kt`:
  - `BundledRuntime.RELEASE` names the release, now `jdk-25.0.5.1+2`, and each platform carries the SHA-256 of its jmods archive.
  - Temurin publishes jmods as separate archives (`image_type=jmods`); its JDK archives leave them out (JEP 493).
  - The build downloads each archive once into `~/.gradle/caches/arbiter-bundles/<release>/<platform>/`, and refuses one whose checksum differs.
  - The runtime is Java 25 (LTS), though the code still targets 21.
  - jlink and jpackage come from a Java 25 Gradle toolchain, because jlink needs the same Java version as the jmods it links.
- **Modules:** `java.base`, `java.logging`, `java.management`, `java.net.http`, `jdk.charsets` and `jdk.unsupported`. `BundledRuntime.MODULES` gives the reason for each. jdeps also reports `java.desktop` and `java.instrument`, but only optional code in JNA and in the coroutines debug agent uses them, so they are left out.
- **jlink options:** `--strip-debug --no-header-files --no-man-pages`. There is no `--compress` and no CDS archive. Measured on Windows:
  - an uncompressed runtime zips to 17 MB, against 21 MB with `zip-6`, and starts about 20 ms sooner;
  - a CDS archive saved about 50 ms of a 400 ms start, and added 27 MB.
- **Tasks:** the convention plugin `buildsrc.convention.arbiter-bundles`, applied by `:app`, adds:
  - `bundle`, which builds this machine's bundle;
  - `bundleAll`, which builds every bundle this machine can;
  - `bundle<Platform>` (such as `bundleLinuxX64`), which builds one.

  The archives go to `app/build/bundles/`. They are reproducible: no file times, and a fixed file order. A plain `./gradlew build` builds no bundle and downloads nothing. The old `jpackage` task is removed.
- **Line ends:** the Unix launcher's template is `app/src/bundle/arbiter.sh`. `.gitattributes` keeps `*.sh` files LF, and the build converts the launcher to LF anyway.

## Alternatives considered
- **GraalVM native image:** one binary that starts in milliseconds, but several things stand in the way:
  - GraalVM Community Edition dropped Intel Macs after 25.0.1.
  - Clikt would need 5.1 or later.
  - `WindowsConsole` (JNA), the reflective `FILE_TREE` lookup and kotlinx-serialization's serializer lookups all need configuration.
  - `--version` reads the jar manifest, which a native binary does not have.
  - Each OS must build its own binary.

  The JVM starts in about 0.35 s, which is small next to a verify run. Worth revisiting if something comes to call `arbiter` many times a second.
- **Kotlin/Native:** a rewrite, because jsoup, `WatchService`, zip reading and JNA are JVM-only.
- **jpackage installers (msi, pkg, deb):** they do not put the command on the PATH, and the macOS one installs a `.app`. They suit the future GUI better (decision 0012).
- **The Gradle `application` plugin's start scripts:** they still need Java installed.
- **jpackage app images on every platform:** each OS would need its own build machine, and a shell launcher is enough on Unix.
- **JReleaser's jlink assembler:** it still needs the target JDKs supplied, and its Gradle plugin documents Gradle 8 (this build uses 9.2.1). It remains the likely tool for publishing.

## Consequences
- **Tested:**
  - On Windows, the zip's `arbiter.exe`.
  - Under WSL Ubuntu with no Java installed, the `linux-x64` bundle.

  The checks covered `--version`, exit codes, `chapters` and `contracts` on eval cases, JSON on stdout, HTTPS from the runtime, and, on Linux, the launcher through symbolic links.
- **Not yet run:** the macOS and `linux-arm64` bundles. Their Mach-O files keep the Eclipse Foundation's Developer ID signatures. Whether Gatekeeper allows a bundle downloaded with a browser is untested.
- **Updating the runtime:** a new Temurin release means changing `RELEASE` and the five checksums. The comment in `BundlePlatform.kt` says where the Adoptium API lists them.
- **Next steps, waiting on the owner:**
  - a Git host for releases;
  - publishing to GitHub Releases, a Homebrew tap, a Scoop bucket and a winget manifest, probably with JReleaser's command-line tool;
  - a CI matrix: a Windows runner for the Windows bundle, and a Mac runner to test the macOS bundles;
  - whether Intel Macs stay;
  - code signing.
