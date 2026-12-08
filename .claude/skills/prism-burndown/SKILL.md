---
name: prism-burndown
description: Work the repository's baselines down to zero, one rule at a time, and switch PRISM from report-only to enforcing when they are clear. Use when the user asks about their PRISM baseline, remaining findings, burning down technical debt recorded at install, or turning enforcement on.
user-invocable: true
---

# Burn the baseline down

When PRISM was installed, the findings that already existed were recorded in
each tool's own baseline file, the files a step's `baseline.files` names in
`.prism/prism.yml`, so day one was not a red build. The tool still enforces
every rule: a **new** violation still fails. What is left in those files is
the list of problems this repository already had.

This workflow makes that list shorter. **It reads files and runs no build
until step 4.**

## 1. Read the state, run nothing

```sh
./prism baseline count
```

The first line is `suppressed=<N> files=<F> unreadable=<U>`. If it says
`suppressed=0` or `(no baseline)`, and `unreadable=0`, there is nothing to burn
down. Tell them so and stop, with one line:

> Nothing is suppressed. Turning enforcement on is step 5 below.

If `unreadable` is not zero, a baseline file exists in a format PRISM cannot
read. The lines under the first one say which file it is. That file is still
suppressing findings. PRISM cannot count them or drop them for you, so say
that out loud, and work it down with that tool's own commands.

## 2. Group what is left, highest first

```sh
./prism baseline group
```

There is one line per rule, `<count> <rule>`, worst first. **Show the top five
and stop.** A wall of seventy rules is the raw tool output this workflow
exists to replace. One decision about the top rule retires the most entries.

## 3. Take the top rule, and force one of three decisions

Do not fix anything yet. First look at what the top rule actually caught:

```sh
./prism baseline list --rule <rule>
```

Read two or three of those files. Then put **exactly one** of these choices to
the human. Say which one you think it is and why. Do not present all three
neutrally.

**a. The code is wrong.** The rule is right, and this repository should
change. Fix the files. This is the common case.

**b. The tool's configuration is pointed at the wrong place.** Some rules
exempt one file or one folder that legitimately does what the rule forbids.
If this repository keeps that file somewhere else, the exemption matches
nothing, and the rule reports the very file it was written to exempt. **Edit
the path in the tool's own configuration file.** That keeps the check and
costs one line.

**c. The rule does not apply to this repository.** This splits into two
answers that are easy to confuse:

**c1. It does not apply, and it never will.** Turn that one rule off in the
tool's own configuration, and **write down why, in the same commit**. Turning
a rule off is the only way to stop it *checking*. A rule switched off with no
reason next to it is illegible six months later. Keep this for a rule about
something the repository does not use at all.

**c2. It applies, but not today.** This is far more common. Leave the rule on
and stop it *blocking*: set that step to `observe` under `posture` in
`.prism/prism.yml`, or leave the findings in the baseline. Either way the
finding stays visible, and a **new** violation still fails.

That last clause is the whole difference, and it is worth saying out loud
while the human chooses:

> **A rule switched off never comes back. A baselined finding does.**

## 4. Retire the entries, and let the tool check you

Only ever subtract:

```sh
./prism baseline drop --rule <rule>
```

Then run the step's own command, the `run` line of that step in
`.prism/prism.yml`, exactly as written there.

Green means those findings are really gone. Red means they are not, and the
output names what is left. The only way to put them back is to fix the code.

**Drop after fixing, not only before.** Some tools fail on a baseline entry that
no longer matches anything. ESLint does: it exits 2 on an unused suppression
until it is removed, which was measured on ESLint 10.13.0. So when you fix the
code first, the step stays red until `./prism baseline drop --rule <rule>`
removes the entry the fix made stale. That is the same command, run after the
fix instead of before it.

**Never re-record a baseline to hide what is left.** Recording again absorbs
every violation written since the install, permanently, and nothing reports
that it happened. `./prism baseline record` refuses while any baseline file
exists, for exactly this reason. Do not delete the file to get past that
refusal.

## 5. Repeat, then turn enforcement on

Go back to step 2. When `count` reaches zero, turn enforcement on and get the
verdict:

```sh
./prism promote --all
./prism doctor
```

`promote` writes the `posture` in `.prism/prism.yml` that makes every step
block. The doctor gives the verdict, as it always does. You do not.

## What this workflow does not do

It does not decide whether a rule is right for this repository. That is a
judgement about someone's codebase, and it belongs to the person who owns it.
Your job is to put the choice clearly, with the files in front of them, one
rule at a time, in the order that clears the most work.
