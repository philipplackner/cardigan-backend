# Starting fresh: a new project that blocks from day one

This is for a project you are creating now. A new project has little or no code
for a check to complain about, so the install usually ends with **every check
enforcing**. This page is the short path there, and what to do in the first
week.

"Usually" is the honest word. A project generator can produce code that your
own linter flags before you write a line. The install does not argue with that:
it measures it, and the [on-ramp](#what-the-on-ramp-decides) decides.

---

## Before you install

### Put it under git, and know your branch name

A generator rarely creates a repository:

```sh
git init
git add -A
git commit -m "generated project"
git branch --show-current
```

That branch is the one your work will merge into. PRISM calls it `baseBranch`,
and every gate measures "what changed" against it. The installer reads it from
`origin/HEAD` when there is a remote, or takes the one of `main`, `master` and
`develop` that exists. If it cannot tell, it asks you.

If you add a remote first, that decides it:

```sh
git remote add origin <url>
git push -u origin main
```

### Make sure it builds

The assisted install checks that the build configures before writing anything,
and the on-ramp runs your build and tests. Run your build yourself first (for Gradle,
`./gradlew help`, which configures every module and compiles nothing) so a
missing SDK is found now, not read as findings.

### Decide which tools you want

PRISM ships no rules: it runs your project's own tools, so **a project with no
linter gets a PRISM that blocks very little.** A compile error and a failing
test always block; an empty function, a 200-line method or a layering mistake
blocks only when a tool you have checks for it.

So the assisted install suggests every tool your project is missing, **one at
a time**, by role. For a Kotlin or Android project:

| Role | Tool | Catches, for example | Runs at |
|---|---|---|---|
| formatter | ktlint-gradle | `import java.util.*` (wildcard import) | turn, push |
| linter | detekt | `fun scratch() {}` (EmptyFunctionBlock) | turn, push |
| architecture | Konsist | rules you write: "ViewModels live in a viewmodel package" | with the unit tests |
| coverage | Kover | a module below its floor | push |

For each, the agent explains what it catches and where it would run, and you
answer: add it (at every gate it fits, or at push only), use a tool of your
own, or go without. On yes, the agent adds it to your build with a measured
snippet and shows you the diff. A tool of your own is checked first: it must
run here, report a finding the way its role needs, and pass the configuration
check.

Konsist has no rules of its own. It is added with an empty test class and
checks nothing until you write a rule; the install record lists that as a
to-do.

A React project gets the same roles (ESLint, dependency-cruiser, Vitest
coverage), and a stack PRISM has no recipe for gets the same explanations;
there you add the tools yourself.

Adding them now costs least: there is no history for them to complain about.
Then the **coverage floor**: the percentage every module must keep at push; 80
is offered.

## Install

```sh
./prism-verify --assisted
```

[Installing PRISM](INSTALL.md) lists everything it asks and everything it
writes. Plain `./prism-verify` is the manual install: every gate with no step,
no tool added and no on-ramp; continue at
[Adding a check later](#adding-a-check-later).

## What the on-ramp decides

The on-ramp runs every check once over the whole project:

- **passes:** it enforces from now on;
- **fails, and its tool keeps a baseline** (detekt, ktlint): today's findings
  are recorded in the tool's own file, and the check enforces. A new finding of
  the same rule still blocks;
- **fails, with no baseline:** it observes. It reports and never blocks until
  you promote it.

Coverage is measured. If a module is below the floor you chose, its own floor
is set at what it measured, so the first push is not refused for code nobody has
written tests for yet.

The agent shows you the result as two tables. On a new project the usual
result is the line `Everything enforces: no posture was written.`

### Baselines in a new project

Usually there are none: nothing old exists to record. A baseline appears only
when a tool you add already finds something in the generated code. Measured
on 2026-10-21 on Android Studio's empty-activity template: detekt's defaults
find 19 (7 of them `FunctionNaming` on the capitalised `@Composable`
functions) and ktlint 171 (the template indents with two spaces). The on-ramp
records them in `app/detekt-baseline.xml` and `app/config/ktlint/baseline.xml`;
commit those files. From the first turn a new finding blocks, and

```sh
./prism baseline count
```

shows what the template left you to burn down. A build or test step never has
a baseline: its failure is never accepted as old. To add a tool after the
install, add it to the build, add its step to `prism.yml` (`.prism/CONFIG.md`
shows each key), then run `./prism baseline`.

Check where you stand at any time:

```sh
./prism status
```

## Proving it, in one change

Do not take the install's word for it. Add something **your linter** flags:
what blocks is what your tools check, so the example depends on them. With
detekt and its default rules, an empty function is one (without detekt it
passes: the compiler accepts it, and a pass prints `PASS — ...`):

```kotlin
fun scratch() {
}
```

Then run what the agent's turn would run:

```sh
./prism run turn
```

It fails and names the finding. Delete the file and run it again: it passes.
If a template's findings were baselined, note what this proves: they stayed
quiet while the one you just wrote blocked. **History recorded, new code
blocked.**

If your project has no linter at all, prove it with what does block, a
compile error such as `fun broken(): Int = "x"`.

The doctor does the same thing for every check with a `proof` in `prism.yml`:

```sh
./prism doctor
```

## Your first push

### Put the base branch on a remote

```sh
git remote add origin <url>
git push -u origin main
```

### Then work on a branch

```sh
git checkout -b feature/first
```

The turn gate checks what your branch changed since it left `baseBranch`, plus
anything uncommitted. On the base branch itself that is only uncommitted work, so
work you committed there is not looked at again before the turn ends.

### What the push gate runs

When your agent runs `git push`, the push gate runs the `push` checks for
everything the push sends, and the modules that depend on it. Then, when
`prism.yml` has a coverage section, every changed module needs a **current**
coverage record at or above its floor:

```sh
./prism coverage
```

produces and records it. Current means recorded for exactly the code as it is
now: change a file and the record is stale until you run it again. A report
that does not match the code is refused, so a stale number cannot be made to
look current.

> **`--no-verify` does not get you past the push gate.** The gate is a hook on
> the agent's shell command, so it decides on the whole command before git runs.
> A chained `add && commit && push` is judged in full. Put the push in its own
> command.

**A push you type yourself is not gated.** PRISM installs no git hook. It
exists to stop unverified agent work reaching a remote.

## Raising the coverage floor

A floor never goes down by itself. As your tests catch up, lift each module's
own floor to what it measures now:

```sh
./prism coverage --raise
```

It raises a module's floor to its measurement, never above the default, and
removes the module's own entry once it reaches the default. It never lowers
anything. To raise the default itself, edit `coverage.floors.default` in
`.prism/prism.yml`.

## Adding a check later

This is also where the manual install (`./prism-verify`) leaves you: every gate
is in place with `gates: {}`, and passes at once until it has a step.

A check is a step in `.prism/prism.yml`: a name and a command. To add one,
add a step under the moment it belongs to (`edit`, after the agent writes a
file; `turn`, before it hands its turn back; `push`, before code leaves the
machine), then confirm the file:

```yaml
gates:
  turn:
    - name: lint
      run: ./gradlew lint
      files: "**/*.kt"
```

The next time the agent ends a turn with that command failing, the turn is
blocked. No reinstall: every gate reads `prism.yml` each time it runs.

```sh
./prism config check
./prism config show
```

Give it a `proof` (a bad snippet, and text the check must print for it) so the
doctor can show it is live. If it fails on today's code and its tool has a
baseline, add `baseline: {record, files}` and record it:

```sh
./prism baseline
```

`./prism baseline` refuses while any baseline file already exists. `.prism/CONFIG.md`
describes every key.

If a check fails today and you cannot fix it yet, set it to observe under
`posture` in `prism.yml`, and promote it when it passes:

```sh
./prism promote --step architecture
```

## If something is not yet observed

`.prism/INSTALL-RECORD.md` ends with **what nothing checks**: steps that observe,
modules exempt from coverage, and whether your agent can protect PRISM's files.
Read it once. When it says nothing, everything enforces:

```sh
./prism promote --all
```

makes that true if anything still observes.

## When the project grows past one module

A Gradle build whose settings file includes at least one module (Android's
`:app`, say) already has a `modules` section and
`.prism/recipes/gradle-deps.py`, so a new module is found on its own. A
project with no `modules` section is one module: the whole repository. When it
gets a second, add one, as `.prism/CONFIG.md` describes, so only the modules a
change touches are checked. For a Gradle build:

```yaml
modules:
  find: build.gradle.kts
  naming: colon
  dependents: '"$PRISM_PY" .prism/recipes/gradle-deps.py dependents --root . {modules}'
```

The `dependents` line needs `.prism/recipes/gradle-deps.py`, which the
installer places only for a Gradle build that included a module at install.
Re-running the install from a fresh payload places it.

Then [Installing into a codebase that already exists](INSTALL-BROWNFIELD.md)
applies: promoting module by module, and burning a baseline down.

---

**Next:** [Installing PRISM](INSTALL.md), or [Installing into a codebase that
already exists](INSTALL-BROWNFIELD.md).
