# Lessons

Patterns that came up in review and how they are enforced now. Written by
/never-again. Check here before adding a rule.

| Date | Pattern | Why | Enforced by | Runs at |
|---|---|---|---|---|
| 2026-12-20 | No test class or comment named after the adversary pass | A test's name says what it tests. Who wrote it belongs in the git history | detekt `ForbiddenClassName` and `ForbiddenComment` | PRISM turn |
