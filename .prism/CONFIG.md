# `.prism/prism.yml`: the reference

*PRISM 1.0. This is every key `prism.yml` may hold. The validator,
`core/verify/lib/config.py`, rejects any key not listed here, and
`tools/verify-payload.sh` keeps this page and the validator identical.*

One file says what PRISM runs in a repository. It is shaped like a GitHub
Actions workflow: **gates** are the agent's moments, and each holds **steps**,
which are commands. PRISM ships no rules. Every command is the repository's own
tool, run the way a person would run it.

Check a file with `./prism config check` (`python3 .prism/verify/lib/config.py
check` runs the same check). Every problem is reported at once, one sentence
each, with its line:

```
prism.yml:14: `gates.turn[2]` ("unit tests") has no `run`; every step needs the command it runs.
prism.yml:21: `postur` is not a key PRISM knows; did you mean `posture`?
```

## The keys

| Key | Purpose | Required | Default |
|---|---|---|---|
| `modules` | Where the code lives | no | the whole repository is one module |
| `modules.find` | A marker file name. Every folder holding it is a module, found again on every run. | when `naming`, `ignore` or `dependents` is set | — |
| `modules.naming` | How commands name a module: `path` (`core/domain`) or `colon` (`:core:domain`) | no | `path` |
| `modules.ignore` | Folders that hold the marker but are not code to check, such as `build-logic`. Patterns; a folder below one is ignored too. | no | none |
| `modules.dependents` | A command, given `{modules}`, that prints the modules depending on them, so their checks run too | no | only changed modules run |
| `gates` | What runs at each moment. `gates: {}` is valid: every gate is in place with nothing to run yet, as the manual install writes it. | yes | — |
| `gates.edit` | Steps run after the agent edits a file. A gate that is present holds at least one step. | no | no steps |
| `gates.turn` | Steps run before the agent ends its turn. A gate that is present holds at least one step. | no | no steps |
| `gates.commit` | Steps run before the agent's `git commit`, on the files the commit will hold. A gate that is present holds at least one step. | no | no steps |
| `gates.push` | Steps run before the agent's `git push`. A gate that is present holds at least one step. | no | no steps |
| step `name` | What messages, `status` and `posture` call the step. Unique within a gate. | yes | — |
| step `run` | The command. Exit 0 passes; anything else fails, and its output goes to the agent. | yes | — |
| step `files` | A pattern or a list. The step runs only when a matching file changed; at `edit`, only for matching files. | no | every file |
| step `fix` | `edit` only: a command that repairs the file before `run` checks it. Its exit status is ignored; `run` is the verdict. | no | none |
| step `baseline` | `{record, files}`: the command that records today's findings in the tool's own baseline, and the pattern of the files it writes | no | none |
| step `proof` | `{file, content, expect[, clean]}`: a bad snippet the doctor plants, and text the step's output must then contain. `clean`, a snippet the step passes, is planted at the same path last, after the bad one is gone, so a tool that keeps a deleted file's last result keeps a passing one | no; recommended | none |
| `coverage` | Coverage floors, checked at `push` | no | coverage is not checked |
| `coverage.report` | Where a module's report is (JaCoCo XML, lcov or Cobertura) | with `coverage` | — |
| `coverage.produce` | The command `./prism coverage` runs to make the report | no | none |
| `coverage.floors` | **How much:** `default` and per-module `modules`, each 0–100. Seeded at install, raised by `./prism coverage --raise`. | no | no floors |
| `coverage.floors.default` | The floor for every module without its own | no | none |
| `coverage.floors.modules` | Per-module floors, by module name | no | none |
| `posture` | **What blocks.** `observe` reports only; `enforce` blocks. | no | everything enforces |
| `posture.default` | The posture of every step not named below | no | `enforce` |
| `posture.steps` | Per step name | no | none |
| `posture.modules` | Per module, then per step: `{":legacy": {detekt: observe}}`. Applies to per-module steps. | no | none |
| `baseBranch` | The branch the turn and push gates compare against | no | `main` |
| `harness` | Which agent harness the hooks are registered for: `claude-code`, `cursor`, `codex`, `copilot` or `antigravity` | written by the installer | none |
| `protect` | Files the agent must ask before editing. `.prism/prism.yml` and every step's `baseline.files` are always included. Written as ask rules on Claude Code only; the doctor reports other harnesses as unprotected (ADR 0022). | no | `.prism/prism.yml` and the baselines |

**Which sections the CLI writes.** Only `baseBranch`, `harness`, `posture` and
`coverage.floors`. Everything else is yours, and the CLI never changes it.

## Placeholders

| Placeholder | Becomes | The step runs |
|---|---|---|
| `{file}` | the edited file (`edit` only) | once per changed file that matches `files` |
| `{module}` | a module's name | once per module in scope |
| `{path}` | a module's folder | once per module in scope |
| `{modules}` | every module in scope: `:a :b` | once |
| `{modules:<task>}` | `:a:<task> :b:<task>` | once |
| none | — | once for the repository, when any matching file changed |

- Every value is shell-quoted, so a file name with spaces or `;` is one
  argument.
- `{file}` cannot be combined with a module placeholder, and `{modules}` cannot
  be combined with `{module}` or `{path}`.
- Braces that are not a placeholder are left alone: `*.{ts,tsx}`, `${HOME}`,
  `awk '{ print $1 }'`. A misspelt placeholder such as `{modlues}` is an error.
- `{modules:<task>}` is meant for `naming: colon`. At a colon-named root it
  becomes `:<task>`.

## Rules with no key

- **Commands run with `sh -c` from the repository root**, on every OS (Git
  Bash's `sh` on Windows). Each sees `PRISM_ROOT`, `PRISM_GATE` and
  `PRISM_STEP`.
- **Steps run in order, and the first failure stops the gate.** The steps after
  it are reported as not run.
- **Each command has a time limit:** 60 seconds at `edit`, 30 minutes at
  `turn`, 10 minutes at `commit`, 60 minutes at `push`. A command past its
  limit is stopped, together with everything it started, and fails.
- **Modules come from git's view of the tree:** tracked files, plus untracked
  files that are not ignored. A `package.json` under `node_modules/` or a
  build file under `build/` is never a module.
- **The root is a module only when it is the only one.** With submodules, the
  root's own marker (a Gradle root build file, a monorepo `package.json`) is the
  build around them.
- **A changed file in no submodule re-checks every module.** This covers files
  at the root and under an ignored folder such as `build-logic`. A version
  catalog or a convention plugin changes how every module builds while
  belonging to none of them. Only files that match the step's `files` count.
- **The modules a step runs for** are those owning a changed file that matches
  its `files`, widened by `modules.dependents` at `turn` and `push`. The `edit`
  gate never widens: it answers for one file, in seconds.
- **Patterns** (`files`, `ignore`, `protect`) are relative to the repository
  root and use `/`. `*` stays within one folder, `**` crosses folders, `?` is
  one character, `{a,b}` is either, and `[...]` is a character class.
  `**/*.kt` is every Kotlin file; `src/**` is everything under `src`.
- **A repository-wide step has one posture.** A per-module step can have one
  per module.

## What each gate does with the steps

| Gate | Runs | Changed files | Scope widening | On failure |
|---|---|---|---|---|
| `turn` (Stop) | `gates.turn` | the branch since it left `baseBranch`, plus uncommitted and untracked work | outside-every-submodule rule, then `modules.dependents` | blocks, at most 3 times per turn; then lets the turn end, reported as UNVERIFIED |
| subagent (SubagentStop) | the per-module steps of `gates.turn` (all of them when the repository is one module) | uncommitted and untracked work | none: no dependents, and a file in no submodule is passed over | blocks once, then reports it as still broken |
| subagent in its own worktree (SubagentStop, Claude Code) | `gates.turn`, as the turn gate | the worktree's branch since it left `baseBranch`, plus its uncommitted and untracked work | as the turn gate | as the turn gate, with a budget per worktree |
| `commit` (the agent's `git commit`) | `gates.commit` | the files the commit will hold, worked out before it runs; every uncommitted change when that cannot be worked out | outside-every-submodule rule only | denies the commit |
| `push` (the agent's `git push`) | `gates.push` | the range the push sends | outside-every-submodule rule, then `modules.dependents` | denies the push |

- **A step that observes** (`posture`) still runs. Its failure is reported to
  the agent and never blocks.
- **The turn gate skips itself** when the tree is exactly as it was at its last
  verdict, or exactly as it was when it last passed. The comparison is git's
  tree id of the whole working tree, plus `prism.yml`.
- **One run at a time per checkout.** Each gate holds a lock while its
  commands run, because two builds writing the same output folders corrupt
  each other. A lock left by a killed run is broken. A lock held by a live run
  is waited for, and after 10 minutes the gate blocks and says so.
- **The edit gate** runs the `gates.edit` steps for the file just written:
  `fix` first, then `run`. It ignores posture and baselines (the file was just
  written), never widens, and takes no lock. A finding stops the agent there.
- **The commit gate** runs only when `gates.commit` has steps; with none, a
  commit runs nothing at all. It never changes what is staged: it works out
  what `git commit` would hold, and refuses a file that was staged and then
  changed again (stage it again, or undo the change). A command that commits
  and pushes runs the commit gate, then the push gate. On Codex PRISM stops at
  570 seconds and denies, because Codex lets the command through when its hook
  runs out of time: keep commit steps fast. Without a harness, run it yourself:
  `./prism run commit` (or `-a`, for `git commit -a`).
- **Coverage at push.** When `coverage.floors` is set and every push step has
  passed, every changed module (never its dependents) needs a current coverage
  record at or above its floor. Current means recorded by `./prism coverage`
  for exactly the module's content now, and the report unchanged since. A
  record that is missing or stale is measured by the push gate itself, with
  `coverage.produce`, when one is set. The posture of the pseudo-step
  `coverage` decides whether a shortfall blocks.
  A floor of 0 exempts a module that nothing can measure.

## Baselines

A step with `baseline: {record, files}` keeps today's findings in its tool's
own baseline file, so they stop blocking while new ones still do. The tool
enforces it; PRISM only records, counts and burns it down:

- `./prism baseline` runs each `record` command once, and refuses to run at
  all while any baseline file already exists. There is no `--force`.
- `./prism baseline count`, `group`, `list --rule <r>` and `drop --rule <r>`
  read and edit the files. They can read detekt and ktlint XML and ESLint
  suppressions JSON; any other format is counted as present.
- `./prism promote <module>` retires that module's baseline files. An emptied
  ktlint baseline is kept as an empty file, because ktlint would silently
  record a new one in its place. A baseline other modules share (one for the
  whole repository) loses that module's entries, found by the files they name;
  a format that names no files is kept, and promote says so.
  `./prism baseline count` lists such a file's entries per module.

## Locks

`./prism lock <name> -- <command>` runs a command while holding a named lock,
machine-wide for the user. Use it for things one machine has only one of, like
`produce: ./prism lock device -- ./gradlew {module}:connectedDebugAndroidTest`.

## Protected files

`protect`, `.prism/prism.yml`, and every step's `baseline.files` are protected.
On Claude Code the installer writes `permissions.ask` `Edit(...)` rules for
them into `.claude/settings.json`, plus a hook that asks before a shell command
writes one. No other harness has a per-path ask rule, so nothing is written
there, and the doctor warns that those files are not protected (ADR 0022).

## The YAML PRISM reads

The gates read `prism.yml` with PRISM's own reader, which needs no package. It
accepts a strict subset of YAML that means the same to every YAML reader:

- mappings, lists, `[flow, lists]` and `{flow: mappings}`, which may span lines;
- plain, `'single'` and `"double"` quoted values;
- `|` and `|-` blocks, for a long command;
- `# comments`.

It refuses, with a sentence:
- tabs;
- anchors and aliases;
- tags;
- folded `>` blocks;
- a plain value continued on the next line;
- more than one document;
- a bare `yes`, `no`, `on` or `off`. YAML 1.1 reads these as true/false and
  YAML 1.2 as text, so write `true`/`false`, or quote them.

Inside `[ ]` or `{ }`, a value with braces or commas must be quoted:
`{name: eslint, run: "node_modules/.bin/eslint {file}"}`.

## Example: an Android multi-module project

```yaml
# PRISM checks for this repository. See .prism/CONFIG.md for every key.

modules:                       # multi-module repo: only changed modules are checked
  find: build.gradle.kts       # every folder with this file is a module (re-scanned each run)
  naming: colon                # commands see :core:domain instead of core/domain
  ignore: [build-logic]        # has a build.gradle.kts, but it's build tooling
  dependents: '"$PRISM_PY" .prism/recipes/gradle-deps.py dependents --root . {modules}'   # also test what depends on a change

gates:
  edit:                        # right after the agent edits a file
    - name: ktlint
      files: "**/*.kt"
      fix: ktlint --format {file}
      run: ktlint {file}

  turn:                        # before the agent hands its turn back
    - name: detekt
      run: ./gradlew detekt
      baseline: {record: ./gradlew detektBaseline, files: "**/detekt-baseline.xml"}
      proof: {file: core/domain/src/main/kotlin/PrismProof.kt,
              content: 'fun proof() { println("x") }', expect: ForbiddenMethodCall}
    - name: architecture
      run: ./gradlew :konsist:test
    - name: unit tests
      run: ./gradlew {modules:testDebugUnitTest}

  push:                        # before code leaves the machine
    - name: detekt
      run: ./gradlew detekt
    - name: unit tests
      run: ./gradlew {modules:testDebugUnitTest}
                               # coverage is checked here automatically when `coverage` is set

coverage:
  report: "{path}/build/reports/kover/report.xml"   # where the report is
  produce: ./gradlew {module}:koverXmlReport --rerun   # --rerun: an UP-TO-DATE report was not written by this run
  floors: {default: 80, modules: {":core:crypto": 100}}   # seeded at install, raised by the CLI

posture:                       # what blocks; set by the on-ramp, changed by ./prism promote
  default: enforce
  steps: {architecture: observe}   # new architecture rules report only until the code is clean

protect: ["**/detekt.yml", "**/.editorconfig", "**/detekt-baseline.xml"]
```

## Example: a Vite React app

A single package, so `modules` is left out and the whole repository is one
module. A monorepo would add `modules: {find: package.json}`.

Tools run as `node_modules/.bin/<tool>`, not `npx <tool>`: measured 2026-10-20,
`npx eslint` in a project without ESLint installed fetched ESLint 10.13.0 and
passed.

```yaml
gates:
  edit:
    - {name: prettier, files: "src/**", fix: "node_modules/.bin/prettier --write {file}", run: "node_modules/.bin/prettier --check {file}"}
    - {name: eslint, files: "src/**/*.{ts,tsx}", run: "node_modules/.bin/eslint {file}"}
  turn:
    - name: eslint
      run: node_modules/.bin/eslint src
      baseline: {record: node_modules/.bin/eslint src --suppress-all, files: eslint-suppressions.json}
    - {name: types, run: node_modules/.bin/tsc --noEmit}
    - {name: architecture, run: node_modules/.bin/depcruise src --config .dependency-cruiser.cjs}
    - {name: unit tests, run: node_modules/.bin/vitest run}
  push:
    - {name: types, run: node_modules/.bin/tsc --noEmit}
    - {name: unit tests, run: node_modules/.bin/vitest run}
    - {name: e2e, run: node_modules/.bin/playwright test}
coverage: {report: coverage/lcov.info, produce: node_modules/.bin/vitest run --coverage --coverage.reporter=lcov}
protect: [eslint.config.js, "tsconfig*.json", package.json]
```

## How it is proven

- `core/verify/tests/test_yamlite.py`, `test_config.py`, `test_modules.py` and
  `test_runner.py` (the gate suite) test each rule above. `test_config.py`
  holds 50 bad files and `test_yamlite.py` 19, each refused with its line and a
  sentence.
- `tools/golden-scope.py` checks that `tools/golden/gradle.prism.yml`
  reproduces 0.8.1's module scope and Gradle tasks on PRISM's own Gradle test builds.
  The expectation was recorded from the real 0.8.1 gates. The differences that
  remain are listed with their reasons in `tools/golden/differences.json`.
