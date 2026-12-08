# PRISM on Windows

Everything in [INSTALL.md](INSTALL.md), [INSTALL-GREENFIELD.md](INSTALL-GREENFIELD.md)
and [INSTALL-BROWNFIELD.md](INSTALL-BROWNFIELD.md) applies here unchanged. This
chapter is the short list of things that are **different**, and the shorter list
of things that will **bite**.

Every claim below was measured on Windows 11 ARM under Git Bash, with a native
Windows Python 3.14, on PRISM 0.x. PRISM 1.0 runs the same shell engine and is
measured on Windows again before its release. Where something was not measured,
it says so.

---

## What you need

| | |
|---|---|
| **Git for Windows** | ships the `sh.exe` the engine runs under. **Not an extra requirement:** everything PRISM runs — the `./prism` command and every gate — is `#!/bin/sh`, and `git` is already required, so a machine that can use PRISM already has the shell. |
| **A Python 3.8+** | under **any** of `python3`, `python`, or `py -3`. The python.org installer provides `python` and `py` and no `python3`; that is fine. PRISM resolves whichever name works. |
| **Your build's own tools** | PRISM runs them and ships none: for a Gradle build, the JDK Android Studio or your build already uses. |

There is no PowerShell module, no MSI, and nothing to add to PATH.

---

## Installing

Work in **Git Bash**, not PowerShell. Put `prism-verify` in the repository root:

```bash
./prism-verify
```

If that does not run, name the interpreter — this is the ordinary Windows case,
because the file's `#!/usr/bin/env python3` line is a POSIX convention Windows
does not read:

```bash
python prism-verify
```

Everything else is the same as any other platform: preflight, unpack, choose the
agent, install every gate, run the doctor.

**If it says `no POSIX shell found`**, it searched four places and none had
`sh.exe`. Point it at yours and tell us where it was:

```bash
PRISM_SH=/c/Program\ Files/Git/bin/sh.exe ./prism-verify
```

---

## Running it afterwards

All three of these work, and all three run the same engine:

```
Git Bash     $ ./prism status
PowerShell   PS> .\prism status
cmd          > prism.cmd status
```

`.\prism` from PowerShell resolves to `prism.cmd`, a shim that finds `sh.exe` and
re-execs the same script macOS and Linux run. It contains no logic of its own —
there is one implementation of every verb, so the platforms cannot drift.

**Exit statuses survive the shim.** `prism doctor` answers `2` for an
undetermined verdict, and `$LASTEXITCODE` carries it back. Anything scripting
PRISM on Windows can rely on that.

The commands in `.prism/prism.yml` run under `sh` on every platform, so a step
written `./gradlew assemble` works here too. Only when you type Gradle yourself
does the form differ, because `./gradlew` is a POSIX script and cmd cannot run
it:

```
Git Bash     $ ./gradlew assemble
PowerShell   PS> .\gradlew.bat assemble
```

---

## What differs, and what will bite

### Kotlin Multiplatform: the iOS compile, unmeasured

The build check of a KMP module compiles its iOS sources once, without
linking. On Linux x86_64 that compile runs; on Linux on ARM, where
Kotlin/Native does not run, Gradle skips it and the check passes without it.
Windows was not measured. If it is skipped there too, iOS-only code is checked
only on a machine where the compile runs.

### There is no `prism.ps1`, and that is deliberate

PowerShell resolves `.\prism` to a `.ps1` **ahead of** a `.cmd`. A PowerShell
shim therefore *shadowed* the working one, and the default `Restricted`
execution policy then refused it:

```
.\prism : File ...\prism.ps1 cannot be loaded because running scripts is
disabled on this system.
```

Shipping it turned the shortest, most obvious command into a security exception.
Removing it made `.\prism status` work with nothing configured. If you want
PowerShell scripts generally, that is your own `Set-ExecutionPolicy` decision and
PRISM does not need it.

### Line endings, pinned twice

`core.autocrlf=true` is what several Windows git installers set, and it rewrites
LF to CRLF on checkout. A `#!/bin/sh` whose first line ends `\r` is not a
shebang — the kernel looks for an interpreter named `/bin/sh\r`:

```
bad interpreter: /bin/sh^M
```

The files most exposed are `./prism` and everything under `.prism/verify/`, so
the failure would land on the engine itself and on every gate your agent
invokes. The install appends a `.gitattributes` fragment pinning `eol=lf` on
everything PRISM executes, and PRISM writes those files with LF itself. You do
not need to change your git config.

### `git push` is not gated at all

**PRISM installs no git hook.** A push you type yourself — from PowerShell, cmd,
Git Bash or an IDE — runs no gate, on Windows as everywhere else. The gates are
hooks your agent's harness fires, so they run only while your agent is running.

Through 0.6.3 a `pre-push` hook run by git's own bundled `sh` gated every push
here, and it was confirmed on Windows: a planted violation was refused at
`VERIFICATION GATE 0`. That measurement is of a mechanism PRISM no longer
installs. Read the next section knowing there is nothing behind it.

### Agent hooks during a turn — unmeasured

The turn gate and the edit gate are registered as
`sh "$..." --harness … --gate …`, which requires your agent to run hook commands
through a POSIX shell. **`sh` is not on PATH from PowerShell or cmd** — that was
measured — so a harness using either cannot start the hook.

Whether any given harness does is not yet known. The framework's harness
capability matrix records it as **unprobed** rather than guessing — that document
lives in the source repository rather than in your install, because it is about
the five agents rather than about your project.

**What this costs if it turns out badly:** nothing would run automatically at
all. Through 0.6.3 the answer here was that you would meet violations at
`git push` instead of at the edit that caused them — "later, and louder, but
never absent" — because the git hook caught what the in-turn hooks could not.
With no git hook, a Windows harness that cannot start a hook command leaves this
repository **ungated**, and the only thing that will tell you so is
`./prism doctor`.

So on Windows, until a harness is probed, treat `./prism run turn` and
`./prism run push` as a step before every push rather than as a diagnostic.

### The executable bit does not exist on NTFS

`chmod +x` is accepted and changes nothing. This mattered through 0.6.3, when a
non-executable git hook was an install that looked wired and enforced nothing;
PRISM installs no git hook now, so the case is gone. The test suite still skips
the filesystem-dependent assertions by name rather than asserting something
impossible.

---

## Verifying the install

```bash
./prism doctor
```

The doctor reports the Python version it runs and the interpreter's full path,
whichever name your machine has it under.

To test PRISM itself on this machine, run its own suite from the payload,
before the install removes `prism-setup/` or from the extracted archive:

```bash
sh prism-setup/core/verify/tests/run-tests.sh
```

It needs no build tool. On Windows 0.x it reported one skipped assertion, the
executable-bit case above. **`0 failed` is what matters**, not the count. The
suite is not placed into `.prism/`: it tests the payload's own layout.

---

## If something is wrong

| Symptom | Cause |
|---|---|
| `bad interpreter: /bin/sh^M` | a file reached you with CRLF. `.gitattributes` should prevent it; if it did not, tell us which file. |
| `no POSIX shell found` | `sh.exe` is somewhere the four-step search missed. `PRISM_SH` points at it. |
| `python3: command not found` | you are on a build older than 0.6.3. Every interpreter name is resolved from this release on. |
| `prism: no folder holds …` | `modules.find` in `.prism/prism.yml` matched no folder git knows about. It means what it says. |
| `.ps1 cannot be loaded` | you are invoking a PowerShell script PRISM does not ship. Use `.\prism` or `.\prism.cmd`. |

Quote `./prism version` in anything you report (`./prism-verify --version`
before the install finishes).
