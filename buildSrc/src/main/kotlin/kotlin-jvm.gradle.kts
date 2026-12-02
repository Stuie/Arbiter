// The code in this file is a convention plugin - a Gradle mechanism for sharing reusable build logic.
// `buildSrc` is a Gradle-recognized directory and every plugin there will be easily available in the rest of the build.
package buildsrc.convention

import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    // Apply the Kotlin JVM plugin to add support for Kotlin in JVM projects.
    kotlin("jvm")
}

kotlin {
    // Use JVM 21 (LTS) for broad compatibility
    jvmToolchain(21)
}

// Live-LLM test gate (plan §2.10). Run `./gradlew test -Parbiter.liveLlm=true` to enable tests annotated with
// `@EnabledIfSystemProperty(named = "arbiter.liveLlm", matches = "true")`. Everything else never needs a live model.
val liveLlmEnabled: Boolean = providers.gradleProperty("arbiter.liveLlm")
    .map { it.trim().equals("true", ignoreCase = true) }
    .getOrElse(false)

tasks.withType<Test>().configureEach {
    // Configure all test Gradle tasks to use JUnitPlatform.
    useJUnitPlatform()

    // Always pass the flag through ("true" or "false") so tests can see whether the gate is open.
    systemProperty("arbiter.liveLlm", liveLlmEnabled.toString())
    if (liveLlmEnabled) {
        // A live run talks to a real model: never treat it as up to date or reuse a cached result.
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }

    // Log information about all test results, not only the failed ones.
    testLogging {
        events(
            TestLogEvent.FAILED,
            TestLogEvent.PASSED,
            TestLogEvent.SKIPPED
        )
        exceptionFormat = TestExceptionFormat.FULL
    }
}
