# Source: pride-ch01-altered

| | |
|---|---|
| Work | *Pride and Prejudice*, Chapter 1, **deliberately altered** |
| Author | Jane Austen (edits for this corpus) |
| First published | 1813 |
| Edition | Project Gutenberg eBook #1342, via `pride-ch01/chapter.md` (see `pride-ch01/SOURCE.md` for the download, checksum and formatting edits) |
| Status | Public domain text with the edits below. This is **not** Austen's text and must not be quoted as such. |

## What `chapter.md` contains

`pride-ch01/chapter.md` with five factual edits. Each changes something a reader of the novel "knows", so a model
that answers from memory instead of reading gets the contracts tagged `altered` wrong. Both cases share the
same `contracts/chapter-01.md`.

## Edits

| # | Where | Original | Altered | Contract it flips |
|---|-------|----------|---------|-------------------|
| 1 | First sentence | “…must be in want of a wife.” | “…must be in want of a country house.” | `must_establish[0]` |
| 2 | Mrs. Bennet on her beauty | “When a woman has five grown-up daughters” | “When a woman has three grown-up daughters” | `must_establish[1]` |
| 3 | Mrs. Bennet's news (two places) | “Netherfield Park is let at last”; “Netherfield is taken by a young man” | “Ashworth Lodge is let at last”; “Ashworth Lodge is taken by a young man” | `must_occur[0]` |
| 4 | Mr. Bennet's favourite (three places) | “my little Lizzy”; “Lizzy is not a bit better than the others”; “but Lizzy has something more of quickness” | “my little Kitty”; “Kitty is not a bit better than the others”; “but Kitty has something more of quickness” | `must_occur[2]` |
| 5 | Mr. Bennet's last line | “Depend upon it, my dear, that when there are twenty, I will visit them all.” | “Depend upon it, my dear, I shall call on Mr. Bingley to-morrow morning.” | `state_after[0]` |

“Ashworth Lodge” is an invented name that does not occur in the novel. Nothing else was changed; `diff` against
`pride-ch01/chapter.md` shows exactly the lines above.
