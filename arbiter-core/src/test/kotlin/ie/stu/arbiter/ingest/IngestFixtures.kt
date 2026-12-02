package ie.stu.arbiter.ingest

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import kotlin.io.path.isDirectory
import kotlin.io.path.relativeTo

/** Access to the synthetic fixtures under `src/test/resources/ingest/`. */
object IngestFixtures {

    /** The fixture at `ingest/[name]` on the test classpath. */
    fun path(name: String): Path {
        val url = IngestFixtures::class.java.getResource("/ingest/$name") ?: error("missing fixture ingest/$name")
        return Paths.get(url.toURI())
    }

    /** Copies the fixture `ingest/[name]` (file or folder) into [target] and returns the copy. */
    fun copy(name: String, target: Path): Path {
        val source = path(name)
        val dest = target.resolve(source.fileName.toString())
        if (!source.isDirectory()) {
            Files.copy(source, dest, StandardCopyOption.COPY_ATTRIBUTES)
            return dest
        }
        Files.walk(source).use { stream ->
            stream.forEach { p ->
                val out = dest.resolve(p.relativeTo(source).toString())
                if (p.isDirectory()) Files.createDirectories(out) else Files.copy(p, out, StandardCopyOption.COPY_ATTRIBUTES)
            }
        }
        return dest
    }
}
