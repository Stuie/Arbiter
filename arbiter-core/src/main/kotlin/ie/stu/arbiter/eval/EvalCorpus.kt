package ie.stu.arbiter.eval

import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.UnknownPropertyException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlException
import ie.stu.arbiter.ConfigException
import ie.stu.arbiter.FileReadException
import ie.stu.arbiter.project.ProjectConfig
import ie.stu.arbiter.project.ProjectConfigParser
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * Finds and loads eval cases (plan §7, decision 0700).
 *
 * A corpus is a directory whose immediate subdirectories are cases. A case directory holds `case.yaml` (metadata,
 * [CaseManifest]), `arbiter.yaml` (an ordinary project config: source, ingest rules, contracts directory),
 * `expected.yaml` ([ExpectedVerdictsParser]), the chapter itself and its contract files, and a `SOURCE.md`
 * with provenance. Directories without `case.yaml` are ignored.
 *
 * Loading reads and validates the case's own files only. It does not open the manuscript or the contracts:
 * that happens when the case runs, through the project's source factories ([CaseSourceFactory]).
 *
 * Methods do blocking file I/O.
 */
object EvalCorpus {
    /** The metadata file that marks a directory as an eval case. */
    const val CASE_FILE: String = "case.yaml"

    /** The default expected-verdicts file name. */
    const val EXPECTED_FILE: String = "expected.yaml"

    /** The corpus directory, relative to the repository root. */
    const val DEFAULT_CORPUS_DIR: String = "eval/corpus"

    private val manifestYaml = Yaml(configuration = YamlConfiguration(strictMode = true))

    /**
     * The case directories directly inside [corpusDir] (those holding a `case.yaml`), sorted by name.
     *
     * @throws ConfigException if [corpusDir] is not a directory.
     */
    fun discover(corpusDir: Path): List<Path> {
        if (!corpusDir.isDirectory()) throw ConfigException("Eval corpus directory not found: $corpusDir")
        return try {
            Files.list(corpusDir).use { entries ->
                entries.filter { it.isDirectory() && it.resolve(CASE_FILE).isRegularFile() }
                    .sorted(compareBy { it.name })
                    .toList()
            }
        } catch (e: IOException) {
            throw FileReadException(corpusDir.toString(), e)
        }
    }

    /**
     * Loads the cases of [corpusDir]: all of them when [names] is empty, otherwise exactly the named ones, in
     * the order given (duplicates removed).
     *
     * @throws ConfigException if a named case does not exist (the message lists the available ones) or a case's
     *   files are invalid.
     */
    fun loadAll(corpusDir: Path, names: Collection<String> = emptyList()): List<EvalCase> {
        val dirs = discover(corpusDir)
        if (names.isEmpty()) return dirs.map(::load)
        val byName = dirs.associateBy { it.name }
        val unknown = names.filter { it !in byName }
        if (unknown.isNotEmpty()) {
            throw ConfigException(
                "Unknown eval case${if (unknown.size > 1) "s" else ""} ${unknown.joinToString(", ") { "'$it'" }} " +
                    "in $corpusDir. Available: ${byName.keys.joinToString(", ").ifEmpty { "none" }}",
            )
        }
        return names.distinct().map { load(byName.getValue(it)) }
    }

    /**
     * Loads one case from [caseDir]: `case.yaml`, `arbiter.yaml` and the expected-verdicts file.
     *
     * @throws ConfigException if a file is missing or invalid, the manifest's name differs from the folder name,
     *   or there are no expected verdicts.
     * @throws FileReadException if a file exists but cannot be read.
     */
    fun load(caseDir: Path): EvalCase {
        val dir = caseDir.toAbsolutePath().normalize()
        val folder = dir.name
        val manifestFile = dir.resolve(CASE_FILE)
        val manifest = parseManifest(read(manifestFile, "case metadata"), manifestFile.toString())
        if (manifest.name != null && manifest.name != folder) {
            throw ConfigException(
                "$manifestFile: name '${manifest.name}' does not match the case folder name '$folder'",
                manifestFile.toString(),
            )
        }
        if (manifest.book && manifest.chapter != null) {
            throw ConfigException(
                "$manifestFile: a book case verifies every chapter, so it takes no 'chapter:'",
                manifestFile.toString(),
            )
        }
        if (manifest.final && !manifest.book) {
            throw ConfigException("$manifestFile: 'final' applies only to book cases ('book: true')", manifestFile.toString())
        }
        val configFile = dir.resolve(ProjectConfig.FILE_NAME)
        val config = ProjectConfigParser.parse(read(configFile, "project config"), configFile.toString())
        val expectedFile = dir.resolve(manifest.expected).normalize()
        val expected = ExpectedVerdictsParser.parse(read(expectedFile, "expected verdicts"), expectedFile.toString(), scoped = manifest.book)
        if (expected.isEmpty()) {
            throw ConfigException("$expectedFile lists no expected verdicts", expectedFile.toString())
        }
        return EvalCase(folder, dir, manifest, config, expected)
    }

    /**
     * Parses `case.yaml` [text] strictly (unknown keys are errors). An empty document is an empty manifest.
     *
     * @throws ConfigException for malformed YAML or unknown keys, naming [file] and the line.
     */
    fun parseManifest(text: String, file: String = CASE_FILE): CaseManifest = try {
        manifestYaml.decodeFromString(CaseManifest.serializer(), text)
    } catch (e: EmptyYamlDocumentException) {
        CaseManifest()
    } catch (e: UnknownPropertyException) {
        throw ConfigException(
            "$file, line ${e.line}: unknown key '${e.propertyName}'. Valid keys: " +
                e.validPropertyNames.sorted().joinToString(", "),
            file, e.line, e,
        )
    } catch (e: YamlException) {
        throw ConfigException("$file, line ${e.line}: ${e.message?.substringBefore('\n')}", file, e.line, e)
    } catch (e: SerializationException) {
        throw ConfigException("$file: ${e.message}", file, null, e)
    }

    private fun read(file: Path, what: String): String = try {
        Files.readString(file) // strict UTF-8
    } catch (e: NoSuchFileException) {
        throw ConfigException("Eval case ${file.parent?.name ?: ""} has no $what file: $file", file.toString())
    } catch (e: IOException) {
        throw FileReadException(file.toString(), e)
    }
}
