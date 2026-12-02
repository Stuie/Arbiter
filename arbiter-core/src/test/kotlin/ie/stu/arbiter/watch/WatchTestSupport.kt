package ie.stu.arbiter.watch

import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.Watchable
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration

/**
 * A scriptable [WatchBackend]: registration checks the real file system (so missing directories behave as they
 * do with the JDK), while events are injected by the test with [signal]. Thread-safe.
 */
internal class FakeWatchBackend(override val supportsTree: Boolean = false) : WatchBackend {
    private val keys = ConcurrentHashMap<Path, FakeKey>()
    private val queue = LinkedBlockingQueue<WatchKey>()
    private val failures = ConcurrentHashMap<Path, IOException>()

    @Volatile
    var closed: Boolean = false
        private set

    /** Registrations in order: directory and whether it was a tree registration. */
    val registrations: MutableList<Pair<Path, Boolean>> = java.util.Collections.synchronizedList(mutableListOf())

    /** Makes registering [dir] throw [failure]. */
    fun failRegistration(dir: Path, failure: IOException) {
        failures[dir] = failure
    }

    override fun register(dir: Path, tree: Boolean): WatchKey {
        if (closed) throw ClosedWatchServiceException()
        failures[dir]?.let { throw it }
        if (!Files.exists(dir)) throw NoSuchFileException(dir.toString())
        if (!Files.isDirectory(dir)) throw NotDirectoryException(dir.toString())
        registrations.add(dir to tree)
        return keys.compute(dir) { _, existing -> existing?.takeIf { it.isValid } ?: FakeKey(dir) }!!
    }

    /** The key registered for [dir]. */
    fun keyOf(dir: Path): FakeKey = keys[dir] ?: error("$dir is not registered; registered: ${keys.keys}")

    /** True when [dir] has a valid registration. */
    fun isRegistered(dir: Path): Boolean = keys[dir]?.isValid == true

    /** Queues [events] (kind and context relative to [dir]) on the key of [dir] and signals it. */
    fun signal(dir: Path, vararg events: Pair<WatchEvent.Kind<*>, Path?>) {
        val key = keyOf(dir)
        for ((kind, context) in events) key.add(FakeEvent(kind, context))
        queue.put(key)
    }

    /** Signals an OVERFLOW on the key of [dir]. */
    fun overflow(dir: Path) = signal(dir, StandardWatchEventKinds.OVERFLOW to null)

    override fun poll(timeout: Duration): WatchKey? {
        if (closed) throw ClosedWatchServiceException()
        val key = queue.poll(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        if (closed || key === CLOSED) throw ClosedWatchServiceException()
        return key
    }

    override fun close() {
        closed = true
        queue.put(CLOSED)
    }

    private companion object {
        val CLOSED: WatchKey = FakeKey(Path.of("closed"))
    }
}

internal class FakeKey(private val dir: Path) : WatchKey {
    private val events = mutableListOf<WatchEvent<*>>()

    @Volatile
    private var valid = true

    @Synchronized
    fun add(event: WatchEvent<*>) {
        events += event
    }

    /** Makes the next [reset] report the key as invalid (its directory went away). */
    fun invalidate() {
        valid = false
    }

    override fun isValid(): Boolean = valid

    @Synchronized
    override fun pollEvents(): List<WatchEvent<*>> = events.toList().also { events.clear() }

    override fun reset(): Boolean = valid

    override fun cancel() {
        valid = false
    }

    override fun watchable(): Watchable = dir
}

internal class FakeEvent(private val kind: WatchEvent.Kind<*>, private val context: Path?) : WatchEvent<Path?> {
    @Suppress("UNCHECKED_CAST")
    override fun kind(): WatchEvent.Kind<Path?> = kind as WatchEvent.Kind<Path?>
    override fun count(): Int = 1
    override fun context(): Path? = context
}

internal val CREATE: WatchEvent.Kind<Path> = StandardWatchEventKinds.ENTRY_CREATE
internal val MODIFY: WatchEvent.Kind<Path> = StandardWatchEventKinds.ENTRY_MODIFY
internal val DELETE: WatchEvent.Kind<Path> = StandardWatchEventKinds.ENTRY_DELETE

/** Writes files with strictly increasing modification times, so polling snapshots never miss a change. */
internal class FileWriter {
    private val clock = AtomicLong(Instant.parse("2026-01-01T00:00:00Z").epochSecond)

    fun write(file: Path, content: String = "content of ${file.fileName}"): Path {
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
        Files.setLastModifiedTime(file, FileTime.from(Instant.ofEpochSecond(clock.incrementAndGet())))
        return file
    }
}

/** The absolute, normalized form the watchers report. */
internal fun Path.norm(): Path = toAbsolutePath().normalize()

/** Helper for event pairs: `CREATE on "a.md"`. */
internal infix fun WatchEvent.Kind<*>.on(context: String): Pair<WatchEvent.Kind<*>, Path?> = this to Path.of(context)
