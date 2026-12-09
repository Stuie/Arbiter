plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
    // Shared test helpers (FakeLlmClient, TestChapters) live in src/testFixtures and are consumed by
    // other modules via testImplementation(testFixtures(project(":arbiter-core"))).
    `java-test-fixtures`
}

dependencies {
    // Part of the public API (Flow, @Serializable model, JsonObject response schemas), so exposed to consumers.
    api(libs.kotlinxSerialization)
    api(libs.kotlinxCoroutines)

    // Ktor HTTP client for LLM backends
    implementation(libs.bundles.ktorClient)

    // YAML parsing with kotlinx-serialization
    implementation(libs.kaml)

    // HTML/XML parsing for Neo chapters, .docx and ingest element rules
    implementation(libs.jsoup)

    // Test fixtures
    testFixturesImplementation(kotlin("test"))

    // Testing
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinxCoroutinesTest)
    testImplementation(libs.ktorClientMock)
}

tasks.test {
    // EvalCorpusTest and EvalCorpusIntegrationTest read the committed corpus: an edit to a case reruns them.
    inputs.dir(rootProject.layout.projectDirectory.dir("eval/corpus"))
        .withPropertyName("evalCorpus")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
