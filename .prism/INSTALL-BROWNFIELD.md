# Installing into a codebase that already exists

A codebase with history meets its own linter, build and tests the day PRISM
arrives, and some of it will not pass. PRISM does not lower your standard to
fit. It records what already exists, blocks what is new, and gives you the
commands to close the gap one piece at a time.

This page is the adoption path: what the install decides, how to land it, and
how to promote until everything blocks. It follows the **assisted install**
(`./prism-verify --assisted`), where an agent sets up your tools and the
on-ramp decides what blocks from today. The plain `./prism-verify` is the
manual install: it places every gate with no step, runs nothing and records no
baseline, so nothing here applies until you add steps
([Adding a check](INSTALL-GREENFIELD.md#adding-a-check-later)).

---

## Before you install

- **The project builds on this machine.** The assisted install builds it once,
  and the on-ramp runs every check. A build that fails for a local reason (a missing
  JDK or SDK) would be read as findings, and every check would start out
  observing.
- **The base branch is clear.** It is the branch your work merges into. The
  installer reads it from `origin/HEAD`, or asks.
- **Your linter's configuration is where you want it.** PRISM runs your tools
  with your configuration. It ships no rules and changes none.
- **You have time for one full run of your checks.** The on-ramp runs every
  check over every module once. On a large build that is the longest part of
  the install.

## What the install decides: the on-ramp

The on-ramp runs every check once, over every module, and decides what blocks
from today:

| What happened | Posture | What it means for you |
|---|---|---|
| the check passed | **enforce** | it blocks from now on |
| it failed, and its tool keeps a baseline | **enforce**, baselined | today's findings go into the tool's own baseline file, which you commit. They stop failing; a **new** finding of the same rule still fails |
| it failed, and has no baseline | **observe** | it runs, reports to the agent, and never blocks, until you promote it |
| it failed, and a baseline already existed | **observe** | your existing baseline is kept, not recorded over. Recording over it would absorb whatever it misses |

The rule is fixed (ADR 0023 in PRISM's own records): a failing check with a
baseline is baselined, and any other failing check observes. You change the
outcome afterwards with `./prism promote`, never by re-running the on-ramp,
which refuses a second run.

**Coverage.** Every module is measured. A module below the floor you chose gets
its own floor at what it measured today, so no push is refused on day one for
code written before anyone measured it. A module nothing can measure gets a
floor of 0, which exempts it; `.prism/INSTALL-RECORD.md` names each one.

**What a baseline is, and is not.** It is a list of findings you already had,
in your tool's own format. It is not a switch: the rule still runs on every
file, and a new instance of it still fails. A rule turned off in your linter's
configuration, by contrast, checks nothing at all.

> A rule switched off never comes back. A baselined finding should.

**Not every baseline survives an edit.** Some tools match a baselined finding
by its line, so an edit that adds or removes lines in a legacy file brings back
the findings below it. PRISM measures this for each step (contract B2,
`.prism/CONTRACTS.md`) and says which steps it affects: at install, in
`.prism/INSTALL-RECORD.md` under "Caveats", and in the gate's message when it
happens. Those findings are fixed in that file (ADR 0030); a formatter's own
`fix` repairs most of them.

**Your own tools are never replaced.** A tool your project already has that
fails one of PRISM's contracts stays as it is, with the contract named as a
caveat. PRISM tells you each one at install, one at a time, so you can decide
whether to change the tool's setup.

## The install, in order

```sh
./prism-verify --assisted
```

[Installing PRISM](INSTALL.md) lists the questions and what lands. At the end
the agent shows you the on-ramp's two tables. For example:

```
STEP                   POSTURE   WHY
detekt                 enforce   baselined 312 findings, then passes
build and unit tests   enforce   passes today

MODULE        COVERAGE  FLOOR  WHY
:app              41.3     41  measured below the default 80; starting floor
:core:domain      86.0 default  at or above the default 80
```

## Landing the install

### Land it as its own pull request

```sh
git checkout -b chore/install-prism
# run the install
git add -A && git commit -m "Install PRISM"
git push -u origin chore/install-prism
```

Commit everything the install wrote: `./prism`, `./prism.cmd`, `.prism/` (git
already ignores its working state), the lines it appended to `.gitignore` and
`.gitattributes`, the hook registration, and **every baseline file**. A
baseline that is not committed does not exist for your teammates: their first
turn meets every finding you agreed to defer.

Your reviewer sees `prism.yml`, the baselines and the record as one diff, which
is the only time they are legible as a set.

### Do not push it straight onto the base branch

A branch with no upstream is compared with `baseBranch`. On the base branch
itself that range is empty, so the push gate runs, finds nothing to judge, and
allows the push. It looks exactly like a clean pass. **Branch, push, merge**,
for the install and for every promotion after it.

### Prove the gate is live

Do not take a green push as evidence. Add a finding of a rule that is already
in a baseline, in a new file, and ask your agent to finish its turn, or run:

```sh
./prism run turn
```

It must fail and name the finding, while the baselined instances of the same
rule stay quiet. Remove the file. [Verifying an install](VERIFY.md) is the full
procedure. The doctor does the same for every check with a `proof`:

```sh
./prism doctor
```

## Where you stand, at any time

```sh
./prism status
```

For example:

```
posture: enforce by default.
  architecture             observe
  build and unit tests     enforce
  coverage                 enforce
  detekt                   enforce
Observing steps report and never block. Promote with ./prism promote --step <name>.

suppressed by baselines: suppressed=312 files=4 unreadable=0

MODULE         STATE      COVERAGE  FLOOR
:app           pass           41.3     41
:core:domain   stale          86.0     80
```

A coverage state of `stale` means the code changed since it was measured;
`./prism coverage` refreshes it.

## Burning the baselines down

```sh
./prism baseline count                 # how many are suppressed, per file
./prism baseline group                 # per rule, the largest first
./prism baseline list --rule MagicNumber   # where one rule's findings are
```

Fix a rule's findings, then stop suppressing it:

```sh
./prism baseline drop --rule MagicNumber
```

`drop` only ever subtracts. The burn-down workflow installed for your agent
walks through this rule by rule.

**Do not record the baseline again to bring it "up to date".**
`./prism baseline` refuses while any baseline file exists, and has no `--force`.
Recording again would absorb every finding written since the install, and
nothing would report that it happened.

## Promoting

Promotion is the only way the CLI changes what blocks, and it only ever makes
more of it block.

### A check that observes: `--step`

```sh
./prism promote --step architecture
```

The check now enforces by default. A module whose own `posture.modules` line
says it observes keeps that, and the command names it; promote it with
`./prism promote <module>`. Do it once the check passes: `./prism run turn`
shows whether it does.

### A module: `<module>`

```sh
./prism promote :feature:login
```

It does two things for that module:

1. every check that observes enforces there;
2. its baseline files are retired, so the findings they suppressed block again.

So fix that module's baselined findings first. The procedure:

1. **Pick a module**, small and with tests if you can.
2. **Read its findings**: `./prism baseline list --rule <rule>` for each rule
   `./prism baseline group` shows.
3. **Fix them** on a branch, until `./prism run turn` passes with the module's
   baseline entries removed.
4. **Measure coverage** for it: `./prism coverage :feature:login`.
5. **Promote**, commit, push the branch, merge.

A module promoted this way keeps its own `posture.modules` line, which wins
over the defaults.

### Everything: `--all`

```sh
./prism promote --all
```

The `posture` section is removed; absent means every check enforces in every
module. It does not clear the baselines: findings they suppress stay suppressed,
and the command says so.

## Coverage floors

A floor never moves by itself. When a module's tests improve, record it and
ratchet its own floor up to the measurement:

```sh
./prism coverage --raise :app
```

It never raises a module above the default, removes a module's own entry once
it reaches the default, and never lowers anything. To raise the default for
every module, edit `coverage.floors.default` in `.prism/prism.yml`.

On Android, device coverage runs on an emulator. The assisted install wraps it
in a lock, so two runs never share one device. A step you write yourself takes
the same lock:

```sh
./prism lock device -- ./gradlew :app:connectedDebugAndroidTest
```

## Stepping back

There is no CLI verb that makes anything block less. Stepping back is an edit
to `posture` in `.prism/prism.yml`, for example:

```yaml
posture:
  default: enforce
  modules: {":legacy": {detekt: observe}}
```

so the diff says plainly what protection is given up. On Claude Code, the agent
is asked before it edits `prism.yml`, a baseline or a `protect:` file. On other
agents nothing asks, and the doctor says so; review is the remaining defence.

Then confirm the file is valid:

```sh
./prism config check
```

## Two things that will tempt you

**"This rule reports everywhere; I'll turn it off."** Turning it off in your
linter's configuration stops the check for good. Leave it on: keep the
findings in the baseline, or let the check observe for a while.

**"I'll record the baseline again; it is out of date."** That absorbs every
finding written since, and nothing reports it. `drop` is the workday
operation.

## Knowing when you are done

You are done adopting when `./prism status` says `posture: everything
enforces.` and `suppressed by baselines: nothing.` At that point the install is
indistinguishable from one made into a repository that was already clean.
There is no deadline on it; `./prism status` keeps "observe" from becoming
permanent by inattention.

```sh
./prism version     # quote it with anything you report
```

---

**See also:** [Verifying an install](VERIFY.md), and `.prism/CONFIG.md` for
every key of `prism.yml`.
