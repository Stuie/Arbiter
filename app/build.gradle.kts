plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
    application
    alias(libs.plugins.shadow)
    // Per-platform bundles with their own Java runtime: `bundle`, `bundleAll` (decision 0106)
    id("buildsrc.convention.arbiter-bundles")
}

dependencies {
    // Core library (exposes kotlinx-serialization-json and kotlinx-coroutines as API dependencies)
    implementation(project(":arbiter-core"))

    // CLI parsing
    implementation(libs.clikt)

    // Turns on colour (ANSI) processing in Windows consoles; already a dependency of Clikt's terminal library
    implementation(libs.jna)

    // Silence SLF4J's "no providers" warning from Ktor (the CLI reports errors itself)
    runtimeOnly(libs.slf4jNop)

    // Testing
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinxCoroutinesTest)
    testImplementation(testFixtures(project(":arbiter-core")))
}

application {
    mainClass = "ie.stu.arbiter.cli.AppKt"
}

tasks.test {
    // Files outside this module that tests read. Declared so that an edit to one reruns the tests, rather than
    // reusing results from the build cache (which CI restores, decision 0107).
    // DocsExamplesTest parses every example in the README and the user guide (decision 0860).
    inputs.files(rootProject.layout.projectDirectory.files("README.md", "docs/USER_GUIDE.md"))
        .withPropertyName("documentedExamples")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // CLI tests run commands on the eval cases (CliTestSupport.corpus).
    inputs.dir(rootProject.layout.projectDirectory.dir("eval/corpus"))
        .withPropertyName("evalCorpus")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// Fat JAR configuration
tasks.shadowJar {
    archiveBaseName.set("arbiter")
    archiveClassifier.set("")  // No "-all" suffix
    archiveVersion.set("")     // No version in filename
    // Result: arbiter.jar

    manifest {
        attributes(
            "Implementation-Title" to "Arbiter",
            "Implementation-Version" to project.version.toString(),
            // Clikt's terminal detection loads JNA; allow it so JDK 24+ doesn't print restricted-method warnings.
            "Enable-Native-Access" to "ALL-UNNAMED",
        )
    }
}
