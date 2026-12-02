package ie.stu.arbiter.watch

import ie.stu.arbiter.SourceException
import ie.stu.arbiter.ingest.WatchTarget
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.attribute.BasicFileAttributes

/**
 * The event-handling core of [NativeFileWatcher]: turns `WatchService` keys and events into [RawChanges], and
 * keeps registrations in step with the directory tree. Not thread-safe; one thread drives it.
 *
 * It keeps an index of the matched files it believes exist ([known]). The index lets it report the files inside
 * a directory that is deleted or moved away (the OS reports only the directory), ignore directories and
 * unmatched files, and drop events for temporary files that vanished before they were looked at.
 *
 * Registration modes:
 * - **tree** ([WatchBackend.supportsTree], Windows): each target directory is registered once, recursive ones
 *   with `FILE_TREE`, which also covers subdirectories created later;
 * - **per directory** (elsewhere): every covered directory is registered, and directories created later are
 *   registered (then scanned, to catch files written before the registration took effect) when their creation
 *   event arrives.
 *
 * A target directory that does not exist yet is retried by [retryPendingRoots]; when it appears its files are
 * reported as created. Lost events (`OVERFLOW`) and a target directory becoming invalid produce a rescan of the
 * targets concerned.
 */
internal class NativeWatchState(targets: List<WatchTarget>, private val backend: WatchBackend) {

    private val targets: List<ResolvedTarget> = targets.map(::ResolvedTarget)
    private val treeMode: Boolean = backend.supportsTree

    /** Every distinct target directory, and whether its registration covers the whole tree. */
    private val roots: Map<Path, Boolean> = this.targets.groupBy { it.dir }
        .mapValues { (_, group) -> treeMode && group.any { it.recursive } }

    private data class Registration(val dir: Path, val tree: Boolean)

    private val registrations = HashMap<WatchKey, Registration>()
    private val registeredDirs = HashMap<Path, WatchKey>()
    private val pendingRoots = LinkedHashSet<Path>()
    private val known = HashSet<Path>()

    /** True while some target directory could not be registered (it did not exist). */
    val hasPendingRoots: Boolean get() = pendingRoots.isNotEmpty()

    /** Matched files currently believed to exist (for tests). */
    val knownFiles: Set<Path> get() = known

    /** Directories currently registered (for tests). */
    val registeredDirectories: Set<Path> get() = registeredDirs.keys

    /**
     * Registers every target directory and indexes the files already there (reported as nothing: they are the
     * baseline). Missing target directories become pending.
     *
     * @throws SourceException if an existing directory cannot be registered.
     */
    fun start() {
        for (root in roots.keys) {
            if (!registerRoot(root)) pendingRoots.add(root)
        }
        for (target in targets) {
            if (target.dir !in pendingRoots) index(target, target.dir, report = null)
        }
    }

    /** Retries registering missing target directories; the files of any that now exist are reported created. */
    fun retryPendingRoots(): RawChanges {
        if (pendingRoots.isEmpty()) return RawChanges.NONE
        val out = Output()
        for (root in pendingRoots.toList()) {
            if (!registerRoot(root)) continue
            pendingRoots.remove(root)
            for (target in targets) {
                if (target.dir == root) index(target, root, report = out)
            }
        }
        return out.build()
    }

    /** Handles a signalled [key]: its pending events, then its reset. */
    fun onKey(key: WatchKey): RawChanges {
        val registration = registrations[key]
        if (registration == null) {
            key.cancel() // a stale key from a directory that is no longer tracked
            return RawChanges.NONE
        }
        val out = Output()
        for (event in key.pollEvents()) {
            if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                onOverflow(registration, out)
                continue
            }
            val context = event.context() as? Path ?: continue
            onEvent(event.kind(), registration.dir.resolve(context).normalize(), out)
        }
        if (!key.reset()) onInvalid(key, registration, out)
        return out.build()
    }

    private fun onEvent(kind: WatchEvent.Kind<*>, path: Path, out: Output) {
        if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
            forget(path, out)
            return
        }
        val attributes = attributesOf(path)
        when {
            // Gone already (a temporary file renamed away, or deleted right after): only a known file counts.
            attributes == null -> forget(path, out)
            attributes.isDirectory -> if (kind == StandardWatchEventKinds.ENTRY_CREATE) discover(path, out)
            matchesAny(path) -> {
                known.add(path)
                out.change(path, if (kind == StandardWatchEventKinds.ENTRY_CREATE) ChangeKind.CREATED else ChangeKind.MODIFIED)
            }
        }
    }

    /** A directory appeared (created or moved in): register it where needed and report the files inside. */
    private fun discover(dir: Path, out: Output) {
        for (target in targets) {
            if (dir != target.dir && target.covers(dir)) index(target, dir, report = out)
        }
    }

    /** [path] no longer exists: report it and every known file under it as deleted. */
    private fun forget(path: Path, out: Output) {
        if (known.remove(path)) out.change(path, ChangeKind.DELETED)
        val inside = known.filter { it.startsWith(path) }
        for (file in inside) {
            known.remove(file)
            out.change(file, ChangeKind.DELETED)
        }
    }

    /** Events were lost: rescan the targets concerned and rebuild their registrations and index. */
    private fun onOverflow(registration: Registration, out: Output) {
        val dir = registration.dir
        val related = targets.filter { target ->
            target.dir == dir ||
                (target.recursive && dir.startsWith(target.dir)) ||
                (registration.tree && target.dir.startsWith(dir))
        }
        for (target in related) {
            out.rescan(target.target)
            known.removeIf { target.matches(it) }
        }
        for (target in related) {
            if (target.dir !in pendingRoots) index(target, target.dir, report = null)
        }
    }

    /** A key stopped being valid: its directory was deleted, moved or became inaccessible. */
    private fun onInvalid(key: WatchKey, registration: Registration, out: Output) {
        registrations.remove(key)
        if (registeredDirs[registration.dir] == key) registeredDirs.remove(registration.dir)
        if (registration.dir !in roots) return // a subdirectory: its deletion arrives as an event on its parent
        pendingRoots.add(registration.dir)
        for (target in targets) {
            if (target.dir == registration.dir) out.rescan(target.target)
        }
        known.removeIf { it.startsWith(registration.dir) } // re-indexed (and reported created) when it returns
    }

    /**
     * Walks [start] for [target]: registers directories (per-directory mode) and indexes matched files, reporting
     * each as created to [report] when given.
     */
    private fun index(target: ResolvedTarget, start: Path, report: Output?) {
        target.walk(
            start = start,
            onDirectory = { dir -> if (!treeMode && target.recursive) registerSubdirectory(dir) },
            onFile = { file, _ ->
                known.add(file)
                report?.change(file, ChangeKind.CREATED)
            },
        )
    }

    /** Registers a target directory; false when it does not exist (yet). */
    private fun registerRoot(root: Path): Boolean = try {
        register(root, tree = roots.getValue(root))
        true
    } catch (e: NoSuchFileException) {
        false
    } catch (e: NotDirectoryException) {
        false
    } catch (e: IOException) {
        throw cannotWatch(root, e)
    }

    /** Registers a subdirectory found while walking (per-directory mode). */
    private fun registerSubdirectory(dir: Path) {
        if (dir in registeredDirs) return
        try {
            register(dir, tree = false)
        } catch (e: NoSuchFileException) {
            // Vanished while walking: its deletion is reported through its parent.
        } catch (e: NotDirectoryException) {
            // Replaced by a file while walking: likewise.
        } catch (e: AccessDeniedException) {
            // Unreadable: there is nothing we could read in it anyway.
        } catch (e: IOException) {
            throw cannotWatch(dir, e) // e.g. the inotify watch limit: silently missing changes would be worse
        }
    }

    private fun register(dir: Path, tree: Boolean) {
        val existing = registeredDirs[dir]
        if (existing != null && registrations[existing]?.tree == tree) return
        val key = backend.register(dir, tree)
        registrations[key] = Registration(dir, tree)
        registeredDirs[dir] = key
    }

    private fun cannotWatch(dir: Path, e: IOException) = SourceException(
        "Cannot watch $dir for changes (${e.message ?: e::class.simpleName}); polling may work instead",
        e,
    )

    private fun matchesAny(path: Path): Boolean = targets.any { it.matches(path) }

    private fun attributesOf(path: Path): BasicFileAttributes? = try {
        Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    } catch (e: IOException) {
        null
    }

    private class Output {
        private val changes = ArrayList<RawChange>()
        private val rescan = LinkedHashSet<WatchTarget>()

        fun change(path: Path, kind: ChangeKind) {
            changes += RawChange(path, kind)
        }

        fun rescan(target: WatchTarget) {
            rescan += target
        }

        fun build(): RawChanges = if (changes.isEmpty() && rescan.isEmpty()) RawChanges.NONE else RawChanges(changes, rescan)
    }
}
