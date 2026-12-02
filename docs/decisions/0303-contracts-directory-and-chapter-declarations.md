# 0303. Contracts directory and chapter declarations

- Status: Proposed
- Date: 2026-12-01
- Workstream: CON

## Context
In project mode, contracts live in `contracts.dir`, and each file declares its chapter by id, order number or exact title (finding F27). `ContractSource.contractsFor` sees only the one chapter it is asked about, while `lint` and `affectedChapters` see the whole list. Sources must never throw for file problems, and a broken file must not make a chapter's results look complete.

## Decision
- **Files:**
  - Every `.yaml`, `.yml` and `.md` file (extension case ignored) directly in the directory is a contract file. Subdirectories are not scanned.
  - Hidden files, `README.md` and `arbiter.yaml` are skipped.
  - Files are re-read on every call, in file-name order (case-insensitive).
  - A missing directory means no contracts; `lint` gives an INFO unless the source is a `folder`. A path that is a file, or a directory that cannot be listed, is an ERROR.
- **Matching** (`ChapterDeclaration`): the value matches a chapter when it equals:
  - the id (exact);
  - the order number, when the value is all digits (`3` or `03`);
  - the title, meaning `ChapterRef.displayName`, exact after trimming. Untitled chapters therefore match `Chapter 3`, `Prologue` or `Epilogue`.
  Each chapter is matched on its own, so one value can name several chapters (id `2` of one, order 2 of another). The file then applies to all of them, and `lint` reports the ambiguity with how each one matched.
- **Attribution of each file:**
  - **Declared:** the file goes to every chapter it names. For a malformed or unreadable file, the declaration is guessed from a `chapter:` line, inside front matter for Markdown, so the ERROR lands on the right chapter.
  - **No chapter, but contracts or errors:** the file's ERRORs, plus "declares no chapter" when it has contracts, go into **every** chapter's set. Any chapter may be missing contracts, so no chapter's results should look complete (`ContractSet.hasErrors`).
  - **No chapter and nothing in it:** the file is ignored, and `lint` gives a WARNING.
- **Merging:** all files for a chapter merge in file-name order. Duplicate paths are handled per decision 0300.
- **`lint`** reports:
  - unknown chapter references, as a WARNING with "did you mean" (case-insensitive equality, or a small edit distance on ids and titles);
  - ambiguous references, as a WARNING;
  - files that declare no chapter;
  - unreadable or malformed files, as an ERROR.
  Problems inside a file that belong to its chapter (unknown keys, empty leaves, duplicates) come from `contractsFor`, not `lint`.
- **Display paths:** files inside the project directory are shown relative to it with `/` (`contracts/ch01.md`) in origins, warnings and `ContractSet.sources`, and absolute otherwise.
- **`affectedChapters`:** returns the chapters the file named when last read (remembered per file) plus the chapters it names now. The result is null (all chapters) for files attributed to every chapter, and for deleted files that were never read.

## Alternatives considered
- Precedence (id, then order, then title) across chapters: `contractsFor` cannot see the other chapters, and keeping a hidden chapter list would make results depend on call order.
- Case-insensitive title matching: the plan says exact. Case near-misses are suggested by `lint` instead.
- Reporting unattributable files only in `lint`: verification of the chapter they were meant for would look complete.

## Consequences
One broken file without a recognizable `chapter:` line marks every chapter with an ERROR (CLI exit 2) until it is fixed. This is loud on purpose. `lint` and `contractsFor` can both report the same unreadable-file ERROR. Front ends that show both should `distinct()` them; `ContractWarning` is a data class.
