# 0100. Build hygiene and dependency versions for v2

- Status: Proposed
- Date: 2026-12-01
- Workstream: FND

## Context
The prototype build had an empty `utils` module, a beta Shadow plugin, an unused `kotlinx-datetime`, no HTML parser, no version, and no test fixtures. Several choices beyond the plan's checklist came up while fixing these.

## Decision
- **Modules:** only `:app` and `:arbiter-core`. The `utils` module is deleted, together with its settings entry and the IntelliJ module line.
- **Versions** (checked on the Gradle Plugin Portal and Maven Central on 2026-12-01, all in `gradle/libs.versions.toml`):
  - Shadow `com.gradleup.shadow` 9.6.1;
  - jsoup 1.24.1;
  - slf4j-nop 2.0.20.
  - Kotlin, kotlinx, Ktor, kaml and Clikt keep their prototype versions. Upgrading them is not Phase 1 work.
- **kotlinx-datetime** is removed because nothing uses it.
- **jsoup** is an `implementation` dependency of `arbiter-core`. Ingest uses it for Neo HTML, `.docx` XML and `drop-elements` rules. `ProjectConfigParser` uses it to validate selectors.
- **Version:** `version=0.2.0` lives in `gradle.properties`. It feeds the jar manifest (`Implementation-Version`) and `jpackage --app-version`.
- **Fat jar manifest:** the jar also carries `Enable-Native-Access: ALL-UNNAMED`. Clikt loads JNA for terminal detection, and without this JDK 24+ prints restricted-method warnings on every run.
- **slf4j-nop is a `runtimeOnly` dependency of `:app`.** Ktor logs through SLF4J. With no provider, SLF4J prints three warning lines to stderr on every run. The CLI reports errors itself, so a no-op binding is right. Core gets no SLF4J binding, so library users can choose their own.
- **`buildSrc` uses JDK toolchain 21**, matching the project; it was 25. The mismatch produced JVM-target warnings.
- **`java-test-fixtures`** is applied to `arbiter-core`. `app` tests depend on `testFixtures(project(":arbiter-core"))`.
- **Live-LLM gate (plan §2.10):** the convention plugin reads `-Parbiter.liveLlm=true` and always passes system property `arbiter.liveLlm` (`"true"` or `"false"`) to tests. When the gate is on, the test task is never up to date and never taken from the build cache, so live tests really run. Test failures print full exception output.
- `arbiter-core` exposes `kotlinx-serialization-json` and `kotlinx-coroutines-core` as `api` dependencies, because its public types use `JsonObject` and `Flow`.

## Alternatives considered
- Shadow 8.x: does not support Gradle 9.
- A Logback binding for the CLI: adds configuration for logs nobody reads. Ktor's own logging plugin is not installed.
- Leaving the SLF4J warnings: they look like errors to authors and break `2>` captures.

## Consequences
Phase 2 must not edit any build file (plan §2.9). A workstream that needs a new dependency asks the integrator. `./gradlew build -Parbiter.liveLlm=true` reruns every test, live ones included.
