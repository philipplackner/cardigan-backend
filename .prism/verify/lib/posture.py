#!/usr/bin/env python3
"""What blocks, and the one way to make more of it block: `./prism promote`.

    posture.py show    [--root <repo>]
    posture.py promote --module <name> [--root <repo>]
    posture.py promote --step <name>   [--root <repo>]
    posture.py promote --all           [--root <repo>]

POSTURE LIVES IN prism.yml (`posture:`), and this file changes it only through
yamledit.py, which may touch nothing else and never writes an invalid file.

PROMOTION ONLY. There is deliberately no verb that demotes: observing is chosen
once, by the installer's on-ramp, for findings that already existed; after that
the only CLI move is towards blocking. A person can still edit prism.yml by
hand -- it is theirs, and asking before an agent edits it is what the harness
permission rules are for (ADR 0011).

  --module m   every step that observes in m enforces there. The module's
               baseline files are the CLI's to drop (baseline.py drop --module);
               this file changes posture only.
  --step s     s enforces by default. A module that names s itself keeps its
               own setting: the most specific line wins, as everywhere in
               posture.
  --all        the posture section is removed, and absent means enforce.
"""
import argparse
import os
import sys

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import config as config_lib  # noqa: E402
import modules as modules_lib  # noqa: E402
import yamledit  # noqa: E402


def _names(config):
    names = config.step_names()
    if config.coverage_report and "coverage" not in names:
        names.append("coverage")
    return sorted(names)


def show(config, found):
    """Lines describing what blocks, for `./prism status`."""
    lines = []
    observing = [n for n in _names(config) if config.posture_for(n) == "observe"]
    if not config.posture_steps and not config.posture_modules and config.posture_default == "enforce":
        lines.append("posture: everything enforces.")
        return lines
    lines.append("posture: %s by default." % ("enforce" if config.posture_default == "enforce" else "OBSERVE"))
    for name in _names(config):
        lines.append("  %-24s %s" % (name, config.posture_for(name)))
    for module, steps in sorted(config.posture_modules.items()):
        known = found.named(module) is not None
        for step, value in sorted(steps.items()):
            lines.append("  %-24s %s in %s%s" % (step, value, module, "" if known else "  (no such module)"))
    if observing:
        lines.append("Observing steps report and never block. Promote with ./prism promote --step <name>.")
    return lines


def _caveats(root, names):
    """Each promoted step's caveats (.prism/contracts.json): said before it starts to block."""
    import contracts
    lines = []
    for name in names:
        for line in contracts.caveats(root, "turn", name):
            lines.append("`%s` will now block, and it has a %s" % (name, line))
    return lines


def promote(root, config, found, module=None, step=None, everything=False):
    """Change prism.yml; returns (messages, warnings)."""
    path = os.path.join(root, config_lib.DEFAULT_PATH)
    messages, warnings = [], []

    def apply(keys, value=None, delete=False):
        result = yamledit.edit_file(path, keys, value, delete)
        if result.warning and result.warning not in warnings:
            warnings.append(result.warning)
        return result.changed

    if everything:
        warnings += _caveats(root, _names(config))
        if apply(["posture"], delete=True):
            messages.append("Every step now enforces in every module: the posture section is gone.")
        else:
            messages.append("Everything already enforces; nothing to change.")
        return messages, warnings
    if step is not None:
        if step not in _names(config):
            raise yamledit.EditError("prism: there is no step called `%s`; the steps are %s."
                                     % (step, ", ".join(_names(config))))
        if config.posture_for(step) == "enforce" and step in config.posture_steps:
            messages.append("`%s` already enforces." % step)
            return messages, warnings
        warnings += _caveats(root, [step])
        apply(["posture", "steps", step], "enforce")
        messages.append("`%s` now enforces by default." % step)
        kept = sorted(m for m, steps in config.posture_modules.items() if steps.get(step) == "observe")
        if kept:
            messages.append("It still observes in %s, which name it themselves; promote those with "
                            "./prism promote <module>." % ", ".join(kept))
        return messages, warnings
    target = found.named(module)
    if target is None:
        raise yamledit.EditError("prism: there is no module called `%s`; ./prism config show lists them." % module)
    observing = [n for n in _names(config) if config.posture_for(n, target.name) == "observe"]
    if not observing:
        messages.append("Every step already enforces in %s." % target.name)
        return messages, warnings
    warnings += _caveats(root, observing)
    for name in observing:
        apply(["posture", "modules", target.name, name], "enforce")
    messages.append("%s now enforces %s." % (target.name, ", ".join(observing)))
    return messages, warnings


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    show_cmd = sub.add_parser("show")
    show_cmd.add_argument("--root", default=os.getcwd())
    promote_cmd = sub.add_parser("promote")
    promote_cmd.add_argument("--root", default=os.getcwd())
    which = promote_cmd.add_mutually_exclusive_group(required=True)
    which.add_argument("--module")
    which.add_argument("--step")
    which.add_argument("--all", action="store_true")
    args = parser.parse_args(argv)
    root = os.path.abspath(args.root)
    try:
        config = config_lib.load(root=root)
        found = modules_lib.discover(root, config)
    except (config_lib.ConfigError, modules_lib.ModuleError) as error:
        sys.stderr.write("%s\n" % error)
        return 1
    if args.cmd == "show":
        print("\n".join(show(config, found)))
        return 0
    try:
        messages, warnings = promote(root, config, found, args.module, args.step, args.all)
    except yamledit.EditError as error:
        sys.stderr.write("%s\n" % error)
        return 1
    for line in messages:
        print(line)
    for line in warnings:
        sys.stderr.write(line + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
