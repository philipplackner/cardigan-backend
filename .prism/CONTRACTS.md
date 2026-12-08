# PRISM's contracts

PRISM runs your repository's own tools. It does not know how each tool behaves,
and it does not need to: it knows what a step, a fix, a baseline and a
coverage measurement must do to be trusted, and it **measures** that in your
repository, with your commands, at install and in the doctor (`./prism
doctor`, check D18). A manual install has no step yet, so it measures none:
once you add steps, the doctor measures them. These are the contracts. ADR 0031 records why.

A failed contract means different things depending on where the tool came
from:

- **A tool PRISM recommended** (it met every blocking contract where it was
  qualified, and you added it): a blocking contract that fails here is a fault
  in PRISM's qualification, and the doctor FAILs.
- **A tool you chose despite a downside** (PRISM offered it with its
  downsides, ADR 0032), and **a tool your project already had**: PRISM never
  blocks or replaces it. A failed contract becomes a **caveat**: you are told
  at an assisted install, it is listed in `.prism/INSTALL-RECORD.md` and
  `.prism/contracts.json` (origin `chosen` or `existing`), the doctor WARNs,
  and when a gate fails on that step its message names the caveat, because
  that is when it matters.

`.prism/contracts.json` is generated: the last measurement of the step
contracts (S1 to S4, S6, F1, B1, B2) for every step with a proof, and of V3.
S5 and V2 are reported but not recorded. Commit it with the rest of `.prism/`; do not edit it.

Every contract is measured with the step's `proof` (a bad sample the step must
report as `expect`, and an optional good sample, `clean`, it must pass), the
step's own command, and git. A contract that cannot be measured in your
repository says `skip` and why; it is never reported as passed.

## Steps

**S1. Deterministic.** The same files give the same verdict.
- Measured: the step runs twice with the bad sample planted. Both runs must
  give the same verdict, and both report the sample or neither.
- Why: a gate that blocks one run and not the next teaches everyone to retry.
- Blocking.

**S2. Current.** The result depends only on the files as they are now.
- Measured: run on the files as they are; plant the bad sample, run, remove
  it; run again. That last run must give the first run's verdict and must not
  report `expect` more often than the first run did. `skip` for an `edit`
  step, which only checks the file just written.
- Why: measured on ktlint-gradle 14.2.0 (a 26-module Android build, 2026-10-24), a deleted file
  was still reported on every later run, so turns blocked on a file that no
  longer existed.
- Blocking.

**S3. Owned files only.** A step reports nothing in files git ignores.
- Measured: (a) no baseline entry names a file git ignores; (b) the bad sample
  planted inside an ignored folder of its module (one that already exists,
  found with `git ls-files --others --ignored --exclude-standard --directory`)
  must not be reported. (b) is `skip` for an `edit` step, which only ever runs
  on the file written, and where the module has no ignored folder.
- Why: measured on a Kotlin Multiplatform app (2026-10-24), 15,828 of 19,445 baselined findings
  were in generated code under `build/`.
- Blocking.

**S4. Proven both ways.** The bad sample is reported, and the good one passes.
- Measured: the bad sample planted, the step must report `expect` (check D5);
  the good sample (`proof.clean`) planted at the same path, the step must
  pass that file.
- Why: a step that fails on everything proves nothing by failing on the
  proof.
- The bad sample is blocking (D5 has always failed without it). A step with no
  `clean` is `skip`: half proven.
- Every count of `expect` is taken against the step's run before anything was
  planted, so a finding the code already has is never taken for the sample.

**S5. Gates agree.** Steps with the same name at different gates (edit, turn,
commit, push) give the same verdict on the proof's two samples.
- Measured: from S4's runs of each gate's step of that name.
- Why: an edit check and a turn check that disagree send the agent back and
  forth (ktlint CLI 1.8.0 at edit checks a rule ktlint-gradle's engine 1.5.0
  at turn does not).
- WARN.

**S6. Every module.** A bad sample planted in each module is reported there.
- Measured: in a repository of several modules, the bad sample is planted in
  every module but the proof's own at once (at the proof's place inside the
  module, else beside a file of the same kind outside test folders), the step
  runs once for them all, and each module's sample must be reported on a line
  naming it. A module that run did not name is run again on its own before it
  counts as missed: one command over several modules can stop at the first
  that fails, or be refused whole when one module lacks the task. Measured on
  a 26-module Android build (2026-10-26, detekt 2.0.0-alpha.6): with detekt in every
  module S6 passes (25 s); with it taken out of the JVM convention plugin, S6
  names exactly the six JVM modules. A module with no file of that kind has nothing to check and is
  named, never failed. `skip` for an `edit` step and for one module.
- Why: measured on a Kotlin Multiplatform app (2026-10-25), detekt was added to
  one module's build file and checked 1 of 12 modules (5 findings where the
  other installs baselined 532), and nothing said so.
- WARN, naming each module it does not reach, for every origin: PRISM adds a
  tool to every module, and says which it could not and why. A module with no
  source files is not asked to take the tool at install (ADR 0033).

## Fixes

**F1. Idempotent.** A second `fix` over its own output changes nothing.
- Measured: the bad sample planted, the edit step's `fix` runs twice; the file
  after the second run must equal the file after the first.
- Why: a fix that keeps rewriting a file leaves a diff no one asked for after
  every edit.
- WARN.

## Baselines

**B1. Old quiet, new loud.** With the baseline recorded, the step passes on
the code as it is, and a new instance of a finding still fails.
- Measured: S2's first run passes while the step's baseline suppresses
  something; the bad sample, planted at the proof's path, is reported. `skip` when the step already fails on the code as it is (a
  new finding, or one a move took out from under a baseline keyed by path or
  line): that is the code's to fix, and the baseline cannot be judged until it
  is (measured on a single-module Android app, 2026-10-27).
- Why: that is the whole promise of a baseline.
- Blocking.

**B2. Survives an unrelated edit.** One empty line added at the top of a file
the baseline names still passes.
- Measured: a tracked file the baseline names, one empty line inserted at its
  top, the step run for that file, the file restored to its exact bytes. `skip`
  for a baseline that names no files, when no file it names is one the step
  runs for, or when the step already fails on the code as it is.
- Why: measured on a 26-module Android build (2026-10-24), ktlint matches a
  baselined finding by its line, so one added line brought back 7 findings at the turn.
- WARN. A step that fails it keeps its baseline; findings an edit moves come
  back, and are fixed in that file (ADR 0030).

## Coverage

**V1. Deterministic.** `coverage.produce` twice over the same files gives the
same percentage.
- Measured by the assisted install's on-ramp, on one measured module. A manual
  install does not measure it, and neither does the doctor.
- WARN.

**V2. Measurable where tested.** A module the steps pass on can be measured.
- Measured by the assisted install's on-ramp (not by the doctor): a module
  whose `coverage.produce` failed while every
  step that ran over it passed is a V2 failure, named with the command's
  output. Where a step failed over it, V2 is `skip`: the tests themselves are
  the problem.
- Why: measured on a Kotlin Multiplatform app (2026-10-24), `:androidApp`'s tests passed but its
  coverage command failed, and it was exempted without a word.
- WARN.

**V3. No silent exemption.** A module with a floor of 0 is named, every time
coverage is checked.
- Measured: the doctor lists every module with floor 0; the push names each
  one it changed and skipped; `./prism status` gives the way to measure it.
- WARN.
