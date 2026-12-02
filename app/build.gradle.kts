plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
    application
    id("com.gradleup.shadow") version "9.0.0-beta12"
}

dependencies {
    // Core library
    implementation(project(":arbiter-core"))
    implementation(project(":utils"))

    // Kotlinx ecosystem
    implementation(libs.bundles.kotlinxEcosystem)

    // CLI parsing
    implementation(libs.clikt)

    // Testing
    testImplementation(kotlin("test"))
}

application {
    mainClass = "ie.stu.arbiter.cli.AppKt"
}

// Fat JAR configuration
tasks.shadowJar {
    archiveBaseName.set("arbiter")
    archiveClassifier.set("")  // No "-all" suffix
    archiveVersion.set("")     // No version in filename
    // Result: arbiter.jar
}

// Native executable with bundled JRE
tasks.register<Exec>("jpackage") {
    dependsOn("shadowJar")

    val inputDir = layout.buildDirectory.dir("libs")
    val outputDir = layout.buildDirectory.dir("dist")

    doFirst {
        // Clean previous output - delete the arbiter subdirectory
        // jpackage creates read-only files, so we need to make them writable first
        val arbiterDir = outputDir.get().asFile.resolve("arbiter")
        if (arbiterDir.exists()) {
            arbiterDir.walkBottomUp().forEach { file ->
                file.setWritable(true)
            }
            arbiterDir.deleteRecursively()
        }
    }

    val isWindows = System.getProperty("os.name").lowercase().contains("windows") ||
            System.getProperty("os.name").lowercase().contains("cygwin")

    val args = mutableListOf(
        "jpackage",
        "--input", inputDir.get().asFile.absolutePath,
        "--main-jar", "arbiter.jar",
        "--name", "arbiter",
        "--app-version", "1.0.0",
        "--dest", outputDir.get().asFile.absolutePath,
        "--type", "app-image"
    )

    // On Windows, create a console application (not GUI)
    if (isWindows) {
        args.add("--win-console")
    }

    commandLine(args)
}
