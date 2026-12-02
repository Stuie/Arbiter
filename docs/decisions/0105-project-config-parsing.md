# 0105. arbiter.yaml parsing and validation rules

- Status: Proposed
- Date: 2026-12-01
- Workstream: FND

## Context
Plan §3 gives the schema of `arbiter.yaml`. It leaves open strictness, required keys, how `auto` and `off` are represented, and which mistakes are caught at load time instead of halfway through a run.

## Decision
- `ProjectConfigParser.parse(text, file = "arbiter.yaml")` is pure: no file system and no environment access. INT's `ProjectLoader` reads the file and resolves paths with `SourceConfig.resolvePath`, `ContractsConfig.resolveDir` and `CacheConfig.resolveDir`, all relative to the directory holding `arbiter.yaml`.
- **Strict keys.** An unknown key is a `ConfigException` naming the file, line, key and valid keys. A key that looks like an API key (`api_key`, `apikey`, `api_token`, `key`, `token`, `secret`) gets a message pointing to `api_key_env`, and its value is never echoed (decision 0010).
- **`source` is required**; every other section has defaults equivalent to the §3 example (`llm.model` and `llm.base_url` default to null, meaning the backend default, e.g. `gpt-oss:20b` at `http://127.0.0.1:11434` for Ollama). An empty file is an error.
- **Ingest rules** are polymorphic on `type`: `drop-elements`, `drop-blocks-matching`, `drop-between`, `replace`. An unknown type is an error.
  - `replace` writes its replacement as `with:` and defaults to empty.
  - `drop-blocks-matching` uses find semantics, so a pattern can match anywhere in a block unless anchored.
  - `drop-between` markers are literal strings. A start marker with no end marker removes nothing and produces a warning.
- **`auto` and `off`:**
  - `context_tokens: auto` (or null) becomes `contextTokens = null`, meaning the backend sizes the window.
  - `reasoning: off` becomes `ReasoningSetting.OFF`, which `toVerifyOptions()` maps to `reasoningOff = true`.
  - `temperature: null` or `seed: null` means "do not send".
- **Split:**
  - `split` is allowed only for `markdown` and `docx` sources. `effectiveSplit` defaults to `auto` for those and `none` otherwise.
  - `split: pattern` requires `split_pattern`, and `split_pattern` is allowed only with `split: pattern`.
- **Semantic validation** reports every problem at once, in file order, each with a line number where one can be found. The exception's `line` is the earliest. Checks:
  - `source.path` is non-blank, and `book` is used only with `neo`;
  - regexes compile, and CSS selectors parse with jsoup;
  - `drop-between` markers are non-empty;
  - `contracts.dir`, `llm.model` (when set) and `cache.dir` are non-blank;
  - `base_url` is http(s) with a host;
  - `api_key_env` looks like an environment variable name;
  - `temperature` is 0–2, `context_tokens` ≥ 1024, `timeout_seconds` 1–86400, and `max_batch` 1–100.
- `IngestPreset.AUTO.resolveFor(source)`:
  - `neo` → NEO and `docx` → DOCX;
  - `.txt` files → PLAIN;
  - everything else → MARKDOWN.
- `FailOn`: `never` triggers on nothing; `violated` on VIOLATED and ERROR; `problems` on any status other than SATISFIED.

## Alternatives considered
- Lenient keys (ignore unknown): a typo such as `splitt:` would silently do nothing.
- Validating paths exist at parse time: makes the parser impure. The loader reports missing paths instead.

## Consequences
Bad configs fail fast with a line number. Adding a key later requires a code change, which is intended.
