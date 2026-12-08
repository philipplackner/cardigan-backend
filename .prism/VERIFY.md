# Verifying a PRISM install

The doctor answers "is PRISM wired?". This procedure answers the questions it
does not: **does `prism.yml` describe this repository**, does what blocks behave
the way the install says, and the one check nothing else makes: **does a new
finding still block?**

Run it after the install, and again after any change to `.prism/prism.yml`.
Every command runs from the repository root. It takes about ten minutes, most
of it your own checks running.

After a manual install with no steps yet, there is nothing to test past the
doctor: `./prism status` reads `posture: everything enforces.` and every gate
passes at once. Add a step first
([Adding a check](INSTALL-GREENFIELD.md#adding-a-check-later)), then come back
to this page.

---

## The doctor's verdict

```sh
./prism doctor
```

The verdict is the line that starts `PASS`, `FAIL` or `UNDETERMINED`:

| Verdict | Exit | Means |
|---|---|---|
| `PASS — N checks.`, or `PASS — N checks, W warnings.` | 0 | continue |
| `FAIL — ...` | 1 | something is broken, and the line above it says what |
| `UNDETERMINED — ...` | 2 | something could not be checked. **Not a pass.** |

On Codex the verdict is always `UNDETERMINED`: its trust grant lives outside
the repository and cannot be observed. Grant it, then confirm a gate fires in a
Codex session.

Read the `WARN` lines too. Two matter here:

- **not proven live:** a check with no `proof` in `prism.yml`. Nothing shows it
  catches anything; a check that checks nothing and exits 0 looks exactly like a
  clean repository. The negative test below covers one such check by hand.
- **protected files are NOT protected:** on every agent except Claude Code,
  nothing asks before the agent edits `prism.yml` or a baseline.

## Does `prism.yml` describe this repository?

```sh
./prism config check
./prism config show
```

`check` must say the file is valid. `show` lists the modules PRISM found and
the commands each moment runs. Compare it with what you know of the repository:

- **Every module is listed**, and nothing that is not code is (a `build-logic`
  folder belongs under `modules.ignore`).
- **Every tool your team relies on is a step.** A linter configured in the
  build and missing from `prism.yml` is not checked by PRISM.
- **`baseBranch`** in `prism.yml` is the branch your work merges into.
- **`protect`** in `prism.yml` names your linters' configuration files.

`.prism/INSTALL-RECORD.md` says where each value came from: detected (with the
file that showed it), answered by a person, or measured.

## Does what blocks match what the install said?

```sh
./prism status
```

After an assisted install, it must agree with the on-ramp tables in
`.prism/INSTALL-RECORD.md`:

- every step listed there as `observe` reads `observe`; everything else
  `enforce`. `posture: everything enforces.` when nothing observes;
- `suppressed by baselines` names the baseline files the on-ramp recorded,
  and they are committed (`git status` shows them as tracked);
- each module's coverage floor is the one the record shows.

An observing step still runs. Its failure reaches the agent, and never blocks.

## The negative test: two halves, and you need both

Pick a step that **enforces**, preferably one with a baseline (detekt, say).
Write a new file in a module's main sources with something that step's tool
flags. Use a rule that is already in the baseline if there is one: that is the
case a baseline must not swallow.

With detekt's default rules, an empty function is one:

```kotlin
package prism.verify

fun verifyCanary() {
}
```

### The finding must be REPORTED

```sh
./prism run turn
```

The step's output must name the finding in your new file. If it passes, the
step does not check what you think it checks: stop here, and look at its `run`
command in `prism.yml`.

### And it must BLOCK

The same command must exit non-zero:

```sh
./prism run turn; echo "exit $?"
```

Then the half that involves your agent: ask it to finish its turn with the file
in place. On Claude Code, Cursor and Codex (trusted), the turn gate stops it and
names the finding. On Copilot CLI and Antigravity nothing stops it; that is the
expected result there, and why those agents' installs say no gate runs
automatically.

A step that reports and does not block is observing. That is right for a step
the record lists as `observe`, and a defect for any other.

### Clean up

Delete the file, and confirm the tree is clean again:

```sh
./prism run turn
```

## Coverage, if `prism.yml` has a coverage section

```sh
./prism coverage
./prism status
```

Every module must read `pass`, or be exempt with a floor of 0 for a reason the
record gives. A module reading `no-report` after `./prism coverage` means the
`coverage.report` path does not match where the tool writes; check it against
your build.

## Summary

```sh
./prism doctor                  # PASS, or every ???? explained
./prism config check            # valid
./prism config show             # modules and steps match the repository
./prism status                  # matches INSTALL-RECORD.md
# plant a new finding in an enforcing step
./prism run turn; echo $?       # names it, and exits non-zero
# ask the agent to end its turn: it is stopped (tier 1 agents)
# delete the file
./prism run turn                # clean again
./prism coverage                # when coverage is configured
```

Quote `./prism version` in anything you report.
