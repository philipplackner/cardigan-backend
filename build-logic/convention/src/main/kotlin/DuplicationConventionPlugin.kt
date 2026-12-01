import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.register

/**
 * Root plugin for `duplicationCheck`, which runs the locally installed jscpd over the project.
 * `duplication.failOnFindings` (default `true`) decides whether clones fail the task.
 */
class DuplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            check(this == rootProject) { "cardigan.duplication must be applied to the root project" }

            tasks.register<DuplicationCheckTask>(DUPLICATION_CHECK_TASK) {
                group = "verification"
                description = "Runs jscpd on the project root with the root .jscpd.json."
                doNotTrackState("jscpd scans the whole working tree on every run.")
                projectDir.set(layout.projectDirectory)
                failOnFindings.set(
                    providers
                        .gradleProperty(FAIL_ON_FINDINGS_PROPERTY)
                        .map(::parseFailOnFindings)
                        .orElse(true),
                )
            }
        }
    }

    private fun parseFailOnFindings(raw: String): Boolean =
        when (raw.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> throw GradleException("$FAIL_ON_FINDINGS_PROPERTY must be 'true' or 'false', got '$raw'.")
        }

    private companion object {
        const val FAIL_ON_FINDINGS_PROPERTY = "duplication.failOnFindings"
    }
}
