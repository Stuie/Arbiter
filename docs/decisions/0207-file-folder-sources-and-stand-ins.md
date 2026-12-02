# 0207. File and folder sources; ManuscriptSources; Phase 1 text stand-ins kept

- Status: Proposed
- Date: 2026-12-01
- Workstream: ING

## Context
ING replaces the Phase 1 stand-ins (`SingleFileSource`, the `ManuscriptSources` body, `BasicTextNormalizer`, `SimpleQuoteLocator`; decision 0102). Every caller must still compile. The folder layout (`chapters/NN/draft.md`) needed exact discovery rules.

## Decision
- **`SingleFileSource`** keeps its name and constructor (an optional id, title and `IngestConfig` were added).
  - It runs the full pipeline. `auto` resolves to `plain` for `.txt` and `markdown` otherwise.
  - Headings within the file become sections, and text and warnings follow decision 0201.
  - The description is `file: <absolute path>`.
- **`FolderSource`** (`type: folder`):
  - The configured path is the chapters folder. When it has no chapter folders but holds a `chapters` folder, that folder is used.
  - A chapter folder is a direct subfolder (not hidden) with `draft.md`, `draft.txt` or a contracts file (`contracts.yaml`, `.yml` or `.md`).
  - Chapters are in natural order (`2` before `10`). The id is the folder name, or its slug when the name is not a valid id (made unique). Titles are null.
  - A folder with contracts but no draft is an empty chapter with the warning "No draft.md in …; the chapter is empty".
  - The draft's preset is resolved per file as for `SingleFileSource`.
  - It watches `*/draft.md` and `*/draft.txt` recursively, so new chapter folders are seen. `affectedChapters` maps a draft to its folder's chapter.
- **`ManuscriptSources.create`:**

  | type | source |
  |---|---|
  | `file` | `SingleFileSource` |
  | `markdown` | `MarkdownManuscriptSource` |
  | `docx` | `DocxManuscriptSource` |
  | `folder` | `FolderSource` |
  | `neo` | `NeoLibrarySource` (with `source.book`) |

  - The preset is resolved with `IngestPreset.resolveFor`.
  - Creating a source does no file I/O.
  - Configuration problems are `ConfigException`s at creation: an empty path, a `.docx` given as `type: file`, `split: pattern` without `split_pattern`, an invalid `split_pattern` regex, and invalid rules.
- **Read-only (F28):** no source opens a file for writing. A test copies every fixture, runs every source, and asserts that all file hashes and modification times are unchanged and that no file was added or removed.
- **Text stand-ins:** `BasicTextNormalizer` and `SimpleQuoteLocator` stay unchanged, with KDoc pointing to `TypographicNormalizer` and `TolerantQuoteLocator`.
  - Their only production caller is `SimpleChapterVerifier`'s default (owned by VER), and Phase 1 tests cover them.
  - Switching the verifier to `TolerantQuoteLocator` is left to VER or INT.

## Alternatives considered
- **Deleting the stand-ins, or turning them into aliases of the new classes:** would break or silently change VER's file and the Phase 1 tests on merge. Keeping them costs two small classes.
- **Folder chapter titles from the draft's first heading:** Phase 1 kept headings in the text and titles null. Changing it would rename chapters in reports for existing users.

## Consequences
- Until VER or INT switches the default, evidence is located with exact matching. See the report's integrator notes.
- Folder chapters without a draft still appear, so missing drafts are visible rather than silently skipped.
