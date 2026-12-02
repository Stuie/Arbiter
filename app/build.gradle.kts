plugins {
    id("buildsrc.convention.kotlin-jvm")
    alias(libs.plugins.kotlinPluginSerialization)
    application
    alias(libs.plugins.shadow)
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

// Native executable with bundled JRE
tasks.register<Exec>("jpackage") {
    dependsOn("shadowJar")

    val inputDir = layout.buildDirectory.dir("libs")
    val outputDir = layout.buildDirectory.dir("dist")
    val appVersion = project.version.toString()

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
        "--app-version", appVersion,
        "--dest", outputDir.get().asFile.absolutePath,
        "--type", "app-image"
    )

    // On Windows, create a console application (not GUI)
    if (isWindows) {
        args.add("--win-console")
    }

    commandLine(args)
}
