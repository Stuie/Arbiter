# 0107. Every push is built and tested on Linux and Windows, and main takes only passing commits

- Status: Proposed
- Date: 2026-12-10
- Workstream: FND

## Context
Nothing ran the tests when a branch was pushed to GitHub, and they had only ever run on the owner's Windows machine. Arbiter has to work on Windows, macOS and Linux (decision 0106). The owner wants nothing merged into `main` unless the tests pass.

GitHub offers no branch protection or rulesets for a private repository on a free personal account. The owner chose to make the repository public on 2026-12-10, which also makes Actions minutes on GitHub's standard runners free. The history was checked first: no keys or secrets, no real Neo data, and no personal paths.

## Decision
`.github/workflows/build.yml` runs `./gradlew build --continue --no-daemon` on `ubuntu-latest` and `windows-latest` on every push, and on demand (`workflow_dispatch`).
- **Java:** Temurin 21 through `actions/setup-java`. It is the Kotlin toolchain, and Gradle runs on it.
- **Cache:** `gradle/actions/setup-gradle` with `cache-provider: basic`, the open-source cache on the GitHub Actions cache. Only `main` and `v2` write to it; other branches only read.
  - A cache's key is a hash of the build files (`*.gradle*`, the wrapper properties), with no fallback to an older entry. So a push that changes a build file starts cold.
  - The cache holds Gradle's build cache too, so a test task whose inputs have not changed is not rerun. Files a test reads from outside its module must be declared as inputs of its `test` task: `eval/corpus` for both modules, and the README and user guide for `app`.
  - The build runs without the Gradle daemon. On the first run, the daemon that stayed alive on Windows still held Gradle's lock files, so tar could not read them and the cache was not saved. Linux's locks don't block reading, so its cache saved (about 620 MB).
- **No path filter.** Every push is built, even one that changes only docs. A push that started no run would leave its commit without checks, and `main` would refuse it. Unchanged tests come from the cache, so such a run is short.
- **A newer push** to a branch cancels that branch's run still in progress. Each job stops after 30 minutes.
- **One push, both results:** `fail-fast: false` and `--continue` let both systems and both modules finish. When something fails, the test reports are kept as an artifact for 7 days.
- **No secrets:** the tests never call a model.
- `gradlew` is now stored as executable, which the Linux runner needs.

**`main` is protected** (classic branch protection):
- the checks `Build and test (ubuntu-latest)` and `Build and test (windows-latest)`, from GitHub Actions, must have passed on the commit;
- a pull request's branch must be up to date with `main`, so the commit tested is the one merged;
- the rule applies to admins too;
- `main` cannot be force-pushed or deleted.

`main` changes through a pull request, or by fast-forwarding it to a commit that already passed. A merge commit made locally is refused, because no run has checked it.

## Alternatives considered
- **GitHub Pro** ($4 a month) for protection on a private repository. The owner preferred to make the repository public.
- **A local pre-push hook** that refuses a push to `main` without passing checks. It protects only one clone, and `--no-verify` skips it.
- **A path filter** for docs-only pushes, as in this workflow's first version. With required checks it blocks merges, unless a separate job reports for skipped runs, which costs minutes on every push.
- **macOS in the matrix:** it can be added when the macOS bundles need testing (decision 0106).
- **Also running on `pull_request`:** pull requests come from branches in this repository, whose pushes are already built. Running on both would double the runs.
- **The `enhanced` cache provider** (the action's default): it is a commercial caching service with its own terms. The basic cache is enough for one Gradle build.
- **Linux only:** half the time, but Windows is where the path, line-ending and console problems show up (CLAUDE.md).

## Consequences
- Measured on 2026-12-10:
  - with no cache, 3m 56s to 4m 16s on Linux and 5m 28s to 7m 51s on Windows;
  - with the cache and no test inputs changed, 36 s on Linux and 66 s on Windows.
- A pull request from a fork gets no checks, because the workflow does not run on `pull_request`, so it cannot be merged as it is. Add that trigger if outside contributions start.
- The repository has no licence yet, so its code is "all rights reserved" until the owner picks one.
- Building the bundles, and a CI setup across macOS as well, stay with decision 0106's next steps.
