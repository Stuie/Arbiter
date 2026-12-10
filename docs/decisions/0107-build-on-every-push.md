# 0107. Every push is built and tested on Linux and Windows

- Status: Proposed
- Date: 2026-12-10
- Workstream: FND

## Context
Nothing ran the tests when a branch was pushed to GitHub, and they had only ever run on the owner's Windows machine. Arbiter has to work on Windows, macOS and Linux (decision 0106). GitHub Actions minutes on a private repository are limited, so the workflow has to be cheap.

## Decision
`.github/workflows/build.yml` runs `./gradlew build --continue --no-daemon` on `ubuntu-latest` and `windows-latest` on every push, and on demand (`workflow_dispatch`).
- **Java:** Temurin 21 through `actions/setup-java`. It is the Kotlin toolchain, and Gradle runs on it.
- **Cache:** `gradle/actions/setup-gradle` with `cache-provider: basic`, the open-source cache on the GitHub Actions cache. Only `main` and `v2` write to it; other branches only read.
  - A cache's key is a hash of the build files (`*.gradle*`, the wrapper properties), with no fallback to an older entry. So a push that changes a build file starts cold.
  - The cache holds Gradle's build cache too, so a test task whose inputs have not changed is not rerun. Files a test reads from outside its module must be declared as inputs of its `test` task: `eval/corpus` for both modules, and the README and user guide for `app`.
  - The build runs without the Gradle daemon. On the first run, the daemon that stayed alive on Windows still held Gradle's lock files, so tar could not read them and the cache was not saved. Linux's locks don't block reading, so its cache saved (about 620 MB).
- **Saving minutes:**
  - a newer push to a branch cancels that branch's run still in progress;
  - pushes that change only `CLAUDE.md`, `docs/decisions/`, `docs/plan/`, `docs/eval/` or `.idea/` are not built, because no test reads them;
  - each job stops after 30 minutes.
- **One push, both results:** `fail-fast: false` and `--continue` let both systems and both modules finish. When something fails, the test reports are kept as an artifact for 7 days.
- **No secrets:** the tests never call a model.
- `gradlew` is now stored as executable, which the Linux runner needs.

## Alternatives considered
- **macOS in the matrix:** a macOS minute costs ten Linux minutes on a private repository. It can be added when the macOS bundles need testing (decision 0106).
- **Also running on `pull_request`:** every pull request here comes from a branch in this repository, so its pushes are already built. Running on both would double the minutes.
- **The `enhanced` cache provider** (the action's default): it is a commercial caching service with its own terms. The basic cache is enough for one Gradle build.
- **Linux only:** half the cost, but Windows is where the path, line-ending and console problems show up (CLAUDE.md).

## Consequences
- A Windows minute counts as two on a private repository, so each push costs roughly the Linux run plus twice the Windows run. Measured on 2026-12-10 (each job is rounded up to a whole minute):
  - with no cache, 3m 56s to 4m 16s on Linux and 5m 28s to 7m 51s on Windows, 16 to 21 billed minutes;
  - with the cache and nothing changed for the tests, 45 s on Linux.
- The checks are not required by any branch protection. That is left to the owner.
- Building the bundles, and a CI setup across macOS as well, stay with decision 0106's next steps.
