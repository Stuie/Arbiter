package ie.stu.arbiter.project

import ie.stu.arbiter.ConfigException
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectLoaderTest {

    @TempDir
    lateinit var root: Path

    private val fallback by lazy { root.resolve("user-cache") }
    private val home by lazy { root.resolve("home") }
    private val loader by lazy { ProjectLoader(fallbackCacheRoot = fallback, userHome = home) }

    private fun write(relative: String, text: String = "x"): Path =
        root.resolve(relative).also { it.parent.createDirectories(); it.writeText(text) }

    @Test
    fun `arbiter yaml is found in the start folder or the nearest parent`() {
        val config = write("novel/arbiter.yaml", "source: {type: file, path: book.md}\n")
        val deep = root.resolve("novel/chapters/01").createDirectories()

        assertEquals(config, loader.find(deep))
        assertEquals(config, loader.find(root.resolve("novel")))
        assertEquals(config, loader.find(write("novel/chapters/01/draft.md")))
        assertNull(loader.find(root.resolve("elsewhere").createDirectories()))
    }

    @Test
    fun `a project config resolves every path against its folder`() {
        write(
            "novel/arbiter.yaml",
            """
            source: {type: markdown, path: manuscript/book.md, split: heading2}
            contracts: {dir: plans, outline_cards: false}
            cache: {dir: ../caches/novel}
            llm: {model: llama3.2:3b, timeout_seconds: 42, reasoning: high}
            """.trimIndent(),
        )
        val project = loader.load(root.resolve("novel/manuscript").createDirectories())

        val dir = root.resolve("novel").toAbsolutePath().normalize()
        assertEquals(dir, project.dir)
        assertEquals(ProjectOrigin.ConfigFile(dir.resolve("arbiter.yaml")), project.origin)
        assertEquals(dir.resolve("manuscript/book.md").normalize().toString(), project.config.source.path)
        assertEquals(SplitMode.HEADING2, project.config.source.split)
        assertEquals(dir.resolve("plans").toString(), project.config.contracts.dir)
        assertEquals(false, project.config.contracts.outlineCards)
        assertEquals(root.resolve("caches/novel").toAbsolutePath().normalize(), project.cacheDir)
        assertEquals(42, project.config.llm.timeoutSeconds)
        assertEquals(ReasoningSetting.HIGH, project.config.llm.reasoning)
        assertNull(project.legacyContractsFile)
        assertEquals(false, project.isLegacy)
        assertTrue(project.warnings.isEmpty())
        // absolute paths resolve to themselves, so the resolved config is independent of the project folder
        assertEquals(project.config.source.resolvePath(root.resolve("elsewhere")).toString(), project.config.source.path)
    }

    @Test
    fun `a leading tilde means the user's home folder`() {
        write("novel/arbiter.yaml", "source: {type: neo, path: ~/Documents/NEO Library, book: Tide}\ncache: {dir: \"~\"}\n")
        val project = loader.load(root.resolve("novel"))

        assertEquals(home.resolve("Documents").resolve("NEO Library").toAbsolutePath().normalize().toString(), project.config.source.path)
        assertEquals(home.toAbsolutePath().normalize(), project.cacheDir)
    }

    @Test
    fun `--config accepts the file or its folder`() {
        val config = write("p/arbiter.yaml", "source: {type: file, path: c.md}\n")
        assertEquals(loader.loadConfig(config), loader.loadConfig(config.parent))
        assertFailsWith<ConfigException> { loader.loadConfig(root.resolve("missing/arbiter.yaml")) }
    }

    @Test
    fun `invalid and unreadable configs are ConfigExceptions naming the file`() {
        val bad = write("bad/arbiter.yaml", "source: {type: file, path: c.md}\nunknown_key: 1\n")
        val e = assertFailsWith<ConfigException> { loader.load(bad.parent) }
        assertTrue(e.message!!.contains(bad.toString()), e.message)
        assertEquals(bad.toString(), e.file)

        val latin1 = root.resolve("latin1/arbiter.yaml").also {
            it.parent.createDirectories()
            it.writeBytes("source: {type: file, path: café.md}\n".toByteArray(Charsets.ISO_8859_1))
        }
        assertTrue(assertFailsWith<ConfigException> { loader.load(latin1.parent) }.message!!.contains("UTF-8"))
    }

    @Test
    fun `cache can be turned off`() {
        write("p/arbiter.yaml", "source: {type: file, path: c.md}\ncache: {enabled: false}\n")
        assertNull(loader.load(root.resolve("p")).cacheDir)
    }

    @Test
    fun `legacy pair - draft and contracts in the start folder, cache beside the contracts`() {
        val draft = write("ch/draft.md")
        val contracts = write("ch/contracts.yaml")
        val project = loader.load(root.resolve("ch"))

        assertEquals(ProjectOrigin.LegacyPair(draft.toAbsolutePath(), contracts.toAbsolutePath()), project.origin)
        assertEquals(SourceType.FILE, project.config.source.type)
        assertEquals(draft.toAbsolutePath().toString(), project.config.source.path)
        assertEquals(contracts.toAbsolutePath(), project.legacyContractsFile)
        assertEquals(root.resolve("ch/.arbiter/cache").toAbsolutePath().normalize(), project.cacheDir)
        assertTrue(project.isLegacy)
    }

    @Test
    fun `legacy pair accepts draft txt and Markdown or yml contracts, preferring md and yaml`() {
        write("a/draft.txt")
        write("a/contracts.md")
        val a = assertIs<ProjectOrigin.LegacyPair>(loader.load(root.resolve("a")).origin)
        assertEquals("draft.txt", a.draft.fileName.toString())
        assertEquals("contracts.md", a.contracts.fileName.toString())

        write("b/draft.md")
        write("b/draft.txt")
        write("b/contracts.yml")
        write("b/contracts.yaml")
        val b = assertIs<ProjectOrigin.LegacyPair>(loader.load(root.resolve("b")).origin)
        assertEquals("draft.md", b.draft.fileName.toString())
        assertEquals("contracts.yaml", b.contracts.fileName.toString())
    }

    @Test
    fun `explicit legacy files put the project and cache in the contracts folder`() {
        val project = loader.legacy(root.resolve("drafts/one.md"), root.resolve("plans/one.yaml"))
        assertEquals(root.resolve("plans").toAbsolutePath().normalize(), project.dir)
        assertEquals(root.resolve("plans/.arbiter/cache").toAbsolutePath().normalize(), project.cacheDir)
        assertEquals(root.resolve("drafts/one.md").toAbsolutePath().normalize().toString(), project.config.source.path)
    }

    @Test
    fun `legacy folder - chapters NN folders become a folder source`() {
        write("novel/chapters/01/draft.md")
        write("novel/chapters/01/contracts.yaml")
        write("novel/chapters/02/contracts.yaml")
        val project = loader.load(root.resolve("novel"))

        val chapters = root.resolve("novel/chapters").toAbsolutePath().normalize()
        assertEquals(ProjectOrigin.LegacyFolder(chapters), project.origin)
        assertEquals(SourceConfig(SourceType.FOLDER, chapters.toString()), project.config.source)
        assertEquals(root.resolve("novel/.arbiter/cache").toAbsolutePath().normalize(), project.cacheDir)
        assertNull(project.legacyContractsFile)
    }

    @Test
    fun `an arbiter yaml above wins over a legacy chapter folder`() {
        write("novel/arbiter.yaml", "source: {type: folder, path: chapters}\n")
        write("novel/chapters/01/draft.md")
        write("novel/chapters/01/contracts.yaml")
        assertIs<ProjectOrigin.ConfigFile>(loader.load(root.resolve("novel/chapters/01")).origin)
    }

    @Test
    fun `a folder that is neither a project nor a legacy chapter says what to do`() {
        write("empty/draft.md")
        root.resolve("empty/chapters/notes").createDirectories()
        val e = assertFailsWith<ConfigException> { loader.load(root.resolve("empty")) }
        assertTrue(e.message!!.contains("arbiter init"), e.message)
    }

    @Test
    fun `invalid paths are ConfigExceptions`() {
        val config = ProjectConfig(SourceConfig(SourceType.FILE, "bad\u0000name.md"))
        assertFailsWith<ConfigException> { loader.fromConfig(config, root) }
    }

    @Test
    fun `a cache inside a Neo library moves to the per-user cache folder with a warning`() {
        write("library/library.json", "{}")
        write("library/book-a1/book.json", "{}")
        write("library/arbiter.yaml", "source: {type: neo, path: .}\n")
        val project = loader.load(root.resolve("library"))

        val expected = fallback.toAbsolutePath().normalize().resolve(ProjectLoader.projectKey(project.dir))
        assertEquals(expected, project.cacheDir)
        assertTrue(project.warnings.single().contains("inside the Neo library"), project.warnings.toString())
    }

    @Test
    fun `a cache pointed into the configured Neo library is moved even without marker files`() {
        write("p/arbiter.yaml", "source: {type: neo, path: ../lib}\ncache: {dir: ../lib/cache}\n")
        val project = loader.load(root.resolve("p"))
        assertTrue(project.cacheDir!!.startsWith(fallback.toAbsolutePath().normalize()), project.cacheDir.toString())
        assertEquals(1, project.warnings.size)
    }

    @Test
    fun `a cache inside a Neo book folder is moved, one beside the library is not`() {
        write("lib/book-x/book.json", "{}")
        val inBook = loader.fromConfig(
            ProjectConfig(SourceConfig(SourceType.FILE, "c.md"), cache = CacheConfig(dir = "lib/book-x/.arbiter")),
            root,
        )
        assertTrue(inBook.cacheDir!!.startsWith(fallback.toAbsolutePath().normalize()))

        val beside = loader.fromConfig(ProjectConfig(SourceConfig(SourceType.NEO, "lib")), root)
        assertEquals(root.resolve(".arbiter/cache").toAbsolutePath().normalize(), beside.cacheDir)
        assertTrue(beside.warnings.isEmpty())
    }

    @Test
    fun `when even the fallback is inside a library, caching is turned off`() {
        write("lib/library.json", "{}")
        val trapped = ProjectLoader(fallbackCacheRoot = root.resolve("lib/fallback"), userHome = home)
        val project = trapped.fromConfig(ProjectConfig(SourceConfig(SourceType.NEO, "lib")), root.resolve("lib"))
        assertNull(project.cacheDir)
        assertTrue(project.warnings.single().contains("caching is off"))
    }

    @Test
    fun `project keys are stable, readable and distinct`() {
        val a = ProjectLoader.projectKey(Path.of("/x/My Novel"))
        assertEquals(a, ProjectLoader.projectKey(Path.of("/x/My Novel")))
        assertTrue(a.startsWith("My-Novel-"), a)
        assertNotEquals(a, ProjectLoader.projectKey(Path.of("/y/My Novel")))
    }

    @Test
    fun `the default fallback root follows the platform conventions`() {
        val path = ProjectLoader.defaultFallbackCacheRoot { name -> if (name == "LOCALAPPDATA" || name == "XDG_CACHE_HOME") root.toString() else null }
        assertTrue(path.toString().contains("rbiter"), path.toString())
        assertTrue(Files.notExists(path) || Files.isDirectory(path))
    }
}
