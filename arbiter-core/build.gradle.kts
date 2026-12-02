plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
}

dependencies {
    // Kotlinx ecosystem
    implementation(libs.bundles.kotlinxEcosystem)

    // Ktor HTTP client for Ollama API
    implementation(libs.bundles.ktorClient)

    // YAML parsing with kotlinx-serialization
    implementation(libs.kaml)

    // Testing
    testImplementation(kotlin("test"))
    testImplementation(libs.ktorClientMock)
}
