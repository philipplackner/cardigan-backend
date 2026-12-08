# PRISM install record

Written by `install.py record` on 2026-12-08, from what the installer did and saw. PRISM 1.2.0+7bf4e08258d0.
It is the answer to "why is it set up like this?" six months from now: every value below was detected, answered by a person, or measured. Nothing here was guessed.

## What was detected

Project type: **spring-boot**

- `base_branch`: {"chosen": "master", "current": "22-prism-setup", "local_candidates": ["master"], "origin_head": null, "other_local": ["01-supabase-mcp-setup", "02-1pw-secret-management", "03-skills-and-system-prompt", "04-openspec-init", "05-openspec-store-link", "06-openspec-config-setup", "07-openspec-careful-planning-schema", "08-scaffolding-and-architecture", "09-openspec-parallel-changes", "10-backend-common-utilities", "11-labels-boards-auth", "12-kover-setup", "13-pitest-setup", "14-test-suite-improvements", "15-unbiased-testing", "16-static-analysis-setup", "17-duplication-rules", "18-architectural-rules", "19-utility-code-rules", "20-documentation-rules", "21-function-complexity-rules", "22-prism-setup", "be-auth", "be-boards", "be-detekt-konsist", "be-ktlint", "be-labels", "experiment-testing", "experiment-testing-v2", "user-tests-wt", "worktree-agent-a7df0599d299273b0", "worktree-agent-ab9f09c039b1542fe"], "seen_in": "refs/heads/master"}
- `every_module`: [{"have": [":app", ":common", ":user", ":board"], "missing": [":tooling"], "tool": "Kover"}]
- `gradle`: {"catalog": "gradle/libs.versions.toml", "catalog_min_sdk": null, "convention_dirs": ["build-logic"], "convention_plugins": {"cardigan.detekt": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt", "cardigan.duplication": "build-logic/convention/src/main/kotlin/DuplicationConventionPlugin.kt", "cardigan.kotlin.jvm": "build-logic/convention/src/main/kotlin/KotlinJvmConventionPlugin.kt", "cardigan.kover": "build-logic/convention/src/main/kotlin/KoverConventionPlugin.kt", "cardigan.kover.report": "build-logic/convention/src/main/kotlin/KoverReportConventionPlugin.kt", "cardigan.ktlint": "build-logic/convention/src/main/kotlin/KtlintConventionPlugin.kt", "cardigan.pitest": "build-logic/convention/src/main/kotlin/PitestConventionPlugin.kt", "cardigan.pitest.report": "build-logic/convention/src/main/kotlin/PitestReportConventionPlugin.kt", "cardigan.spring.application": "build-logic/convention/src/main/kotlin/SpringApplicationConventionPlugin.kt", "cardigan.spring.jpa": "build-logic/convention/src/main/kotlin/SpringJpaConventionPlugin.kt", "cardigan.spring.module": "build-logic/convention/src/main/kotlin/SpringModuleConventionPlugin.kt"}, "detekt_baselines": [], "detekt_configs": ["config/detekt/detekt.yml"], "editorconfigs": [".editorconfig"], "included_without_build_file": [], "ktlint_baselines": [], "ktlint_cli": false, "marker": "build.gradle.kts", "modules": [{"agp_device_test_coverage": null, "agp_unit_test_coverage": null, "build_file": "app/build.gradle.kts", "detekt": {"plugin": "dev.detekt", "seen_in": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt"}, "detekt_baseline_setting": null, "detekt_build_upon_default_config": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt", "detekt_source_src": null, "device_tests": false, "has_sources": true, "jacoco": null, "jacoco_xml": null, "kind": "jvm", "kmp_targets": null, "konsist": null, "kotlin": true, "kover": {"plugin": "org.jetbrains.kotlinx.kover", "seen_in": "build-logic/convention/src/main/kotlin/KoverConventionPlugin.kt"}, "ktlint": {"plugin": "org.jlleitschuh.gradle.ktlint", "seen_in": "build-logic/convention/src/main/kotlin/KtlintConventionPlugin.kt"}, "min_sdk": null, "name": ":app", "path": "app", "source_sets": ["main", "test"], "spotless_ktlint": null, "spring_boot": {"plugin": "org.springframework.boot", "seen_in": "build-logic/convention/src/main/kotlin/SpringApplicationConventionPlugin.kt"}, "testcontainers": "app/build.gradle.kts", "unit_tests": true}, {"agp_device_test_coverage": null, "agp_unit_test_coverage": null, "build_file": "common/build.gradle.kts", "detekt": {"plugin": "dev.detekt", "seen_in": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt"}, "detekt_baseline_setting": null, "detekt_build_upon_default_config": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt", "detekt_source_src": null, "device_tests": false, "has_sources": true, "jacoco": null, "jacoco_xml": null, "kind": "jvm", "kmp_targets": null, "konsist": null, "kotlin": true, "kover": {"plugin": "org.jetbrains.kotlinx.kover", "seen_in": "build-logic/convention/src/main/kotlin/KoverConventionPlugin.kt"}, "ktlint": {"plugin": "org.jlleitschuh.gradle.ktlint", "seen_in": "build-logic/convention/src/main/kotlin/KtlintConventionPlugin.kt"}, "min_sdk": null, "name": ":common", "path": "common", "source_sets": ["main", "test", "testFixtures"], "spotless_ktlint": null, "spring_boot": null, "testcontainers": "common/build.gradle.kts", "unit_tests": true}, {"agp_device_test_coverage": null, "agp_unit_test_coverage": null, "build_file": "user/build.gradle.kts", "detekt": {"plugin": "dev.detekt", "seen_in": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt"}, "detekt_baseline_setting": null, "detekt_build_upon_default_config": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt", "detekt_source_src": null, "device_tests": false, "has_sources": true, "jacoco": null, "jacoco_xml": null, "kind": "jvm", "kmp_targets": null, "konsist": null, "kotlin": true, "kover": {"plugin": "org.jetbrains.kotlinx.kover", "seen_in": "build-logic/convention/src/main/kotlin/KoverConventionPlugin.kt"}, "ktlint": {"plugin": "org.jlleitschuh.gradle.ktlint", "seen_in": "build-logic/convention/src/main/kotlin/KtlintConventionPlugin.kt"}, "min_sdk": null, "name": ":user", "path": "user", "source_sets": ["main", "test", "testFixtures"], "spotless_ktlint": null, "spring_boot": null, "testcontainers": null, "unit_tests": true}, {"agp_device_test_coverage": null, "agp_unit_test_coverage": null, "build_file": "board/build.gradle.kts", "detekt": {"plugin": "dev.detekt", "seen_in": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt"}, "detekt_baseline_setting": null, "detekt_build_upon_default_config": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt", "detekt_source_src": null, "device_tests": false, "has_sources": true, "jacoco": null, "jacoco_xml": null, "kind": "jvm", "kmp_targets": null, "konsist": null, "kotlin": true, "kover": {"plugin": "org.jetbrains.kotlinx.kover", "seen_in": "build-logic/convention/src/main/kotlin/KoverConventionPlugin.kt"}, "ktlint": {"plugin": "org.jlleitschuh.gradle.ktlint", "seen_in": "build-logic/convention/src/main/kotlin/KtlintConventionPlugin.kt"}, "min_sdk": null, "name": ":board", "path": "board", "source_sets": ["main", "test"], "spotless_ktlint": null, "spring_boot": null, "testcontainers": null, "unit_tests": true}, {"agp_device_test_coverage": null, "agp_unit_test_coverage": null, "build_file": "tooling/build.gradle.kts", "detekt": {"plugin": "dev.detekt", "seen_in": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt"}, "detekt_baseline_setting": null, "detekt_build_upon_default_config": "build-logic/convention/src/main/kotlin/DetektConventionPlugin.kt", "detekt_source_src": null, "device_tests": false, "has_sources": true, "jacoco": null, "jacoco_xml": null, "kind": "jvm", "kmp_targets": null, "konsist": "tooling/build.gradle.kts", "kotlin": true, "kover": null, "ktlint": {"plugin": "org.jlleitschuh.gradle.ktlint", "seen_in": "build-logic/convention/src/main/kotlin/KtlintConventionPlugin.kt"}, "min_sdk": null, "name": ":tooling", "path": "tooling", "source_sets": ["main", "test"], "spotless_ktlint": null, "spring_boot": null, "testcontainers": null, "unit_tests": true}], "not_included": [], "root_build_file": "build.gradle.kts", "settings": "settings.gradle.kts", "wrapper": true}
- `harness`: {"by": "launcher", "chosen": "claude-code"}
- `notes`: ["Konsist is set up (tooling/build.gradle.kts); its tests run in the build and unit tests step, so they need no step of their own.", ":tooling apply no kover, so their floor is 0 (exempt) until they do.", ":app uses Testcontainers in its tests (app/build.gradle.kts): they start Docker containers, so the build and unit tests step needs Docker running wherever the gate runs.", ":common uses Testcontainers in its tests (common/build.gradle.kts): they start Docker containers, so the build and unit tests step needs Docker running wherever the gate runs."]

## Every question, and who answered it

No question was open: detection answered everything.

## What landed

PRISM's, under `.prism/` and `./prism`, `./prism.cmd`: 44 placed.
Yours, changed only by appending lines that were absent: `.gitignore`, `.gitattributes`.

## The harness

Harness: **claude-code**

- MERGED `.claude/settings.json`
- PLACED `.prism/adapters/README.md`
- PLACED `.claude/skills/prism-burndown/SKILL.md`
- harness: claude-code `.prism/prism.yml`

## The on-ramp: what blocks from today

Manual install: no steps yet, so nothing was run and nothing blocks. Every gate is in place.

## Caveats

None: every proven step met every contract (`.prism/CONTRACTS.md`) it could be measured on.

## The doctor

Its last line: `PASS — 11 checks, 3 warnings.` (exit 0)

## What nothing checks

- No steps yet: no gate checks anything. Add steps in `.prism/prism.yml`.
- Coverage: prism.yml has no `coverage` section, so no floor is checked at push.

Every key of `.prism/prism.yml` is described in `.prism/CONFIG.md`.
