# Installing PRISM

PRISM is a **verification** framework for repositories that AI coding agents
work in. It runs **your repository's own commands** (its linter, build, tests
and coverage) at three moments of the agent's work:

- **edit:** after the agent edits a file;
- **turn:** before the agent ends its turn;
- **push:** before the agent runs `git push`.

And, only when you list steps for it, a fourth: **commit**, before the agent
runs `git commit` (`gates.commit` in `.prism/CONFIG.md`).

A failing check stops the agent until it is fixed. PRISM ships no rules. One
file, `.prism/prism.yml`, says which commands run, and `.prism/CONFIG.md`
describes every key in it.

With `--assisted`, the installer recognises Gradle builds with Kotlin (JVM,
Android, Kotlin Multiplatform, Spring Boot) and React projects. For each tool
your repository is missing (a formatter, a linter, an architecture check, coverage) it explains
what the tool would catch and asks whether to add it, one at a time. For any
other repository the agent suggests each moment's steps from the tools your
project has, explains each, and you decide.

The manual install takes seconds. **Budget 10–15 minutes** of your agent's
time for `--assisted`. Most of it is your build and tests, run once.

---

## One command

```sh
./prism-verify
```

No subcommand. It checks that PRISM can install here **before writing
anything**, unpacks, finds which agent runs your gates (it asks when several
are installed, uses the only one without asking, and stops when it finds none:
name one, or `none`), and installs PRISM with
every gate in place and **no step yet**: the manual install. It takes seconds
and needs no agent session. You then say what each gate runs in
`.prism/prism.yml` ([Adding a check](INSTALL-GREENFIELD.md#adding-a-check-later)).

```sh
./prism-verify --assisted
```

The assisted install: the same checks, then an agent sets up the tools. It
installs that agent's setup command and opens the install session in the
terminal you are already in, and the agent finds your build's tools, asks you
what it cannot know, and decides what blocks from today. You can run it later,
with a fresh copy of `prism-verify` (the install removes its own), over a
manual install that has no steps yet.

If `./prism-verify` does not run at all, name the interpreter yourself:
`python prism-verify`. On Windows that is the normal way in: the file carries a
`#!/usr/bin/env python3` line that Windows does not read, and the python.org
installer provides `python` and `py` and no `python3`. If no Python runs, use
[the archive](#the-archive-without-the-launcher) below.

**On Windows, read [INSTALL-WINDOWS.md](INSTALL-WINDOWS.md) first.** Everything
here applies, and a few things differ.

| Options | |
|---|---|
| `./prism-verify claude-code` | name the agent instead of being asked: `claude-code`, `cursor`, `codex`, `copilot`, `antigravity`, or `none` (you run the gates with `./prism run`) |
| `./prism-verify --base <branch>` | the branch changes merge into, when it cannot be detected (no `origin/HEAD`, and not exactly one of `main`, `master`, `develop`) |
| `./prism-verify --assisted` | an agent sets up the tools (above) |
| `./prism-verify --assisted --no-launch` | install the setup command and print the invocation, without opening the session; it also prints the command that opens the session yourself, with and without permission prompts |
| `./prism-verify --assisted --skip-permissions` | open the install session without its permission prompts: `--dangerously-skip-permissions` for Claude Code and Antigravity, `--yolo` for Cursor, `--dangerously-bypass-approvals-and-sandbox --dangerously-bypass-hook-trust` for Codex, `--allow-all` for Copilot. The agent then runs every command the install needs without asking you first. Without the option, `./prism-verify` asks before it opens the session (Enter keeps the prompts) |
| `./prism-verify --version` | the build stamp; quote it in any bug report |

Off a terminal (a CI job, a `-p` session), when several agents are installed
it **refuses rather than guessing** which one should run your gates, names the
ones it found, and exits 2. Name the harness to proceed. It also exits 2 when
the base branch cannot be detected: pass `--base`.

**When the install finishes and the doctor passes, the installer removes
itself.** From then on the repository has `./prism` and `.prism/`. On Codex the
doctor ends `UNDETERMINED` until you grant trust, so the installer stays until
`./prism doctor` passes.

> **Creating a new project?** Read [Starting fresh](INSTALL-GREENFIELD.md).
>
> **Adding PRISM to a codebase that already has history?** Read
> [Installing into a codebase that already exists](INSTALL-BROWNFIELD.md).

---

## What the install does

**The manual install** (`./prism-verify`) detects your base branch and
modules, places the gates and `./prism`, registers your agent's hooks, runs the
doctor and writes `.prism/INSTALL-RECORD.md`. It sets up no tool, so nothing is
checked until you add a step; the doctor says so.

**The assisted install** (`./prism-verify --assisted`): the agent runs PRISM's
installer, which does every mechanical step, and talks to you about what the
installer cannot know.

1. It checks Python 3.8+ and git, and that your build configures (for Gradle,
   `./gradlew help`, which compiles nothing).
2. It reads your build files. It runs nothing and edits nothing.
3. It asks you what it could not find out.
4. It writes `.prism/prism.yml` from what it found and what you answered.
5. It places the gates and `./prism`, and registers your agent's hooks.
6. **The on-ramp** runs every check once and decides what blocks from today.
7. **The doctor** checks the install. Its verdict is final, not the agent's.
8. It writes `.prism/INSTALL-RECORD.md` and removes the installer.

## The questions you may be asked (assisted install)

The manual install asks only which agent runs the gates and, when it cannot
detect it, the base branch. The agent asks each one in the installer's own words, and does not answer any
of them for you. Only the questions the installer could not answer from your
files are asked.

**Which agent runs the gates day to day?** It decides which hook registration
is written. `./prism-verify` asks it once (or takes the one you name); the
install session uses that answer and does not ask again.

| Answer | Gates run during the agent's work? | What is written |
|---|---|---|
| `claude-code` | yes | hooks merged into `.claude/settings.json` |
| `cursor` | yes | `.cursor/hooks.json` |
| `codex` | yes, **once you trust the project's hooks** | `.codex/hooks.json` |
| `copilot` | **no**: ships inert | `.github/hooks/prism.json` |
| `antigravity` | **no**: ships inert | `.agents/hooks.json` |
| `none` | no | nothing |

**The gates run while your agent runs, and only then.** PRISM installs no git
hook, so a push you type yourself is never gated. On Copilot CLI and
Antigravity, whose hooks do not fire from a repository, **nothing runs
automatically**: `./prism run turn` and `./prism run push` run the same checks
by hand. Their registration is still written, marked inert, so the wiring is in
place if that changes.

Codex asks for trust again on every install **and every upgrade**: its grant is
tied to the hook file's contents.

**The rest depend on what your repository has.** The tool questions
(formatter, linter, architecture, tests, coverage) come first, one at a time: for
each, the agent says what the tool would catch, with an example, and where it
would run. A tool of your own is accepted once the agent has checked that it
runs here and reports a finding the way its role needs.

| Question | Asked when | Answers |
|---|---|---|
| Which branch do the gates compare against? | `origin/HEAD` is not set, and there is not exactly one of `main`, `master`, `develop` | a branch name |
| Add a formatter? | Gradle: no ktlint-gradle, and spotless has no ktlint; Node: no Prettier | add ktlint-gradle at turn and push, or at push only (the agent applies a snippet and shows you the diff), or Prettier at edit (it formats each file as the agent writes it); a tool of your own; or none |
| Add a linter? | no linter is set up (Gradle: no detekt, whatever else is there; Node: no ESLint or oxlint) | add detekt or ESLint, at every gate it fits or at push only; a tool of your own; or none |
| Add an architecture check? | Gradle: no Konsist; Node: no dependency-cruiser with a config | add Konsist (an empty test that checks nothing until you write a rule) or dependency-cruiser; a tool of your own; or none |
| Check each edited Kotlin file with ktlint? | ktlint is on this machine but the repository does not set it up | yes, or no (its fix rewrites each edited file to ktlint's default style) |
| Add a test runner? | Node: no package declares Vitest, Jest or react-scripts (create-vite's template has none) | add Vitest with one placeholder test, at turn and push or at push only; a test command of your own; or none. Coverage is asked next, once Vitest is there |
| Add a coverage tool? | no coverage report PRISM can read | add Kover or Vitest's coverage provider (same way); your own report and command, which the agent checks PRISM can read; or none |
| Measure coverage on a device too? | Android modules with instrumented tests and device coverage turned on | no (the default offered), yes |
| Make detekt read a Kotlin Multiplatform module? | detekt is applied to a KMP module, which as configured it does not read | add the `source` line (same way as adding a tool), or leave detekt out |
| Run slow tests at turn end, or only before a push? | tests use Testcontainers | turn, or push (the turn then only compiles) |
| Run the Playwright tests before every push? | the repository has Playwright tests | push, or none |
| No formatter, linter, architecture check, test runner or coverage tool is set up (no recipe) | PRISM has no recipe for this repository, and the project fills no such role | one question per role, the same as with a recipe: one tool (Python: ruff, import-linter, pytest, coverage.py; any other stack: the one the agent names), your own, or none. On yes the agent installs it |
| Measure coverage? (no recipe) | PRISM has no recipe for this repository | your report and the command that writes it, once the agent has checked PRISM can read it; or none |
| What coverage floor? | a coverage section is written | a whole percent; 80 is offered |
| Which tools are missing, and which steps check an edited file, end a turn, guard a push? | PRISM has no recipe for this repository | first each missing role, asked above: on your yes the agent installs it as a project dependency with a minimal config and checks it runs and catches a planted finding. Then it suggests each gate's steps, one gate at a time, and says what each one checks, which files it runs on and how long it took; you keep, change or drop each. It drafts a proof for each lint or architecture step, which you approve |

## What lands in your repository

```
./prism              runs every PRISM command; commit it
./prism.cmd          the same, for Windows' cmd.exe
.prism/prism.yml     YOURS: what runs at each moment, what blocks, the floors
.prism/CONFIG.md     every key prism.yml may hold
.prism/CONTRACTS.md  what every step, baseline and coverage report must do
.prism/*.md          these guides: INSTALL, INSTALL-GREENFIELD, INSTALL-BROWNFIELD, INSTALL-WINDOWS, VERIFY
.prism/VERSION       the PRISM version installed
.prism/INSTALL-RECORD.md  what was detected, asked, measured and decided
.prism/verify/       the gates and the doctor
.prism/adapters/     the hook dispatcher, and README.md: what fires on your agent
.prism/recipes/      helper scripts prism.yml calls, if any; yours once placed
```

Plus your agent's hook registration, the burn-down workflow for your agent,
and lines appended to `.gitignore` and
`.gitattributes`. In the assisted install, if you choose to add detekt or
Kover, the agent edits your build files and shows you the diff. Nothing else in your build is touched.

## What blocks on day one (assisted install)

The manual install runs no on-ramp: with no step, nothing blocks until you add
one. In the assisted install the on-ramp runs every check once, over every
module:

| What happened | Posture | Means |
|---|---|---|
| the check passed | **enforce** | it blocks from now on |
| it failed, and its tool keeps a baseline | **enforce**, baselined | today's findings are recorded in the tool's own file, which you commit; a **new** finding still blocks |
| it failed, and has no baseline | **observe** | it runs and reports, and never blocks, until you promote it |

Coverage is measured for every module. A module measured below the floor you
chose gets its own floor at what it measured today, so nothing blocks on the
first day. A module nothing can measure gets a floor of 0, which exempts it.

If a check at the end of a turn took more than two minutes over every module,
the on-ramp says so and suggests running the tests only before a push. It
changes nothing itself.

**Kotlin Multiplatform:** the build check compiles iOS sources without
linking them. Where Kotlin/Native does not run (measured: Linux on ARM),
Gradle skips that compile and the check passes without it, so iOS-only code is
checked only on a machine where Kotlin/Native runs.

The agent shows you both tables the on-ramp prints. `.prism/INSTALL-RECORD.md`
keeps them, with the last lines of every failing check's output.

## When the install finishes

The doctor verifies the install rather than performing it. For each check
with a `proof`, it plants a bad snippet, runs the check exactly as the gate
would, and requires the finding. A check that runs and catches nothing looks
just like a clean repository, and this is how the two are told apart. Re-run it
any time:

```sh
./prism doctor
```

`PASS` is a pass. `UNDETERMINED` is not: something could not be checked, and it
says what. On Codex it always ends `UNDETERMINED`, because the trust grant
cannot be observed from the repository; grant it, then watch a gate fire.

[Verifying an install](VERIFY.md) goes further: it plants a new finding and
watches it block.

## Where you stand, and what is left

```sh
./prism status
```

One screen: what blocks, what the baselines suppress, and what the coverage
check at push would say right now.

Working the recorded findings down:

```sh
./prism baseline count    # how many are left
./prism baseline group    # by rule, the largest first
```

The burn-down workflow installed for your agent walks through them. When a
check has nothing left to hide, promote it:

```sh
./prism promote --step lint      # one check, every module
./prism promote :core:domain     # one module, every check; drops its baselines
./prism promote --all            # everything blocks
```

`./prism baseline` refuses to record over a baseline that already exists. That
refusal is the point: recording again would absorb every finding written since
the install, and nothing would report it.

## Every command

`./prism` is the whole interface after the install:

```
./prism status                    what blocks, what is suppressed, what coverage says
./prism baseline                  record what each check's tool finds today
./prism baseline count|group|list|drop
                                  read and burn down the recorded findings
./prism coverage [modules]        produce and record coverage
./prism coverage --raise [modules]
                                  and raise each module's own floor to it
./prism promote <module>          one module blocks on every check
./prism promote --step <name>     one check blocks in every module
./prism promote --all             everything blocks
./prism run edit|turn|push        run a moment's checks now (edit takes --file <path>, and applies its fix to that file)
./prism config check|show         check prism.yml, or show what it resolves to
./prism lock <name> -- <command>  run a command holding a named lock
./prism doctor                    check this install
./prism version                   the PRISM version installed here
```

`./prism` on its own is `./prism status`. No verb makes anything block **less**:
stepping back is an edit to `posture` in `.prism/prism.yml`, so it leaves a diff
somebody can see.

## Requirements

`git`, a POSIX shell, and Python 3.8 or newer under any of the names `python3`,
`python` or `py -3`. PRISM finds whichever your machine has. Your build's own
tools, which PRISM runs and does not ship.

**On Windows the POSIX shell is Git for Windows', and it is not an extra
requirement**: `git` is already on this list, and `./prism` and every gate are
shell scripts. See [INSTALL-WINDOWS.md](INSTALL-WINDOWS.md).

---

## The archive, without the launcher

`prism-verify-<version>.zip` is the same payload without the Python entry
point:

```sh
unzip prism-verify-<version>.zip                  # produces prism-setup/
sh prism-setup/core/verify/prism-doctor --preflight
sh prism-setup/setup/bootstrap.sh                 # the manual install
sh prism-setup/setup/bootstrap.sh --assisted      # installs your agent's command
```

`bootstrap.sh` takes the same options as `./prism-verify` except `--version`.
It lists the agent CLIs on your machine; if several are installed it asks, and
off a terminal it refuses and names them. With `--assisted` it then installs
the setup command for that agent. Then invoke it. The command it prints is the one to
use, because it is **not the same on every agent**: `/prism-setup` on Claude
Code, Cursor and Antigravity, `$prism-setup` on Codex, and on Copilot a sentence
naming the skill.

If your agent has no such command, point at the procedure yourself:

> Read `prism-setup/setup/SETUP.md` and follow it.

That works on every agent, with no file installed at all.

On this path the preflight runs **after** unpacking, so a repository that fails
it already has `prism-setup/` in it. Delete it if you stop there.
