# 0803. The cache never lives inside a Neo library

- Status: Proposed
- Date: 2026-12-01
- Workstream: INT

## Context
F28 and decision 0006 require Arbiter never to write into a Neo library. The default cache folder is `<project>/.arbiter/cache`, and a user may put `arbiter.yaml` inside the library or point `cache.dir` into it.

## Decision
- **Detection.** `NeoLibraryGuard.libraryContaining(path, knownRoots)` treats a folder as a library when:
  - it is one of the known roots: the configured Neo `source.path`, plus its parent when that is a `book-*` folder;
  - it holds `library.json`;
  - it holds a `book-*` child with `book.json`;
  - or it is itself such a book folder.

  It checks the path and every existing ancestor, and only reads directory entries.
- **Relocation.** When the resolved cache folder is inside a library, `ProjectLoader` moves it to `<fallback>/<folder-name>-<12 hex of SHA-256(project path)>` and adds a project warning containing "inside the Neo library". The project path is lower-cased on Windows. The fallback root is:
  - Windows: `%LOCALAPPDATA%\Arbiter\cache`;
  - macOS: `~/Library/Caches/Arbiter`;
  - elsewhere: `$XDG_CACHE_HOME/arbiter` or `~/.cache/arbiter`.
- **Caching off.** If even the fallback is inside a library, caching is turned off (`cacheDir = null`) with a warning.
- **Doctor** reports the relocation as a CONFIG warning.

## Alternatives considered
- **Refuse to load such a project.** Too strict: reading a library from a config stored inside it is harmless.
- **Relocate silently.** The user would not know where the cache went.

## Consequences
- The end-to-end tests snapshot a copied library (hash, size and mtime of every file) before and after verification and require it unchanged.
- `arbiter init` (CLI) should check `NeoLibraryGuard` before writing `arbiter.yaml`, and warn or refuse inside a library.
