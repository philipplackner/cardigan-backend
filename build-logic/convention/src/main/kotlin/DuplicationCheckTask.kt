import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import javax.inject.Inject

/**
 * Runs the jscpd installed on the machine over the project root with the root `.jscpd.json`.
 * Clones fail the task when [failOnFindings] is `true` and are only reported otherwise.
 * Any other jscpd failure always fails the task.
 */
@DisableCachingByDefault(because = "Runs an external tool on the whole working tree")
abstract class DuplicationCheckTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask() {
        @get:Internal
        abstract val projectDir: DirectoryProperty

        @get:Input
        abstract val failOnFindings: Property<Boolean>

        @TaskAction
        fun run() {
            val root = projectDir.get().asFile
            val jscpd = findUsableJscpd()

            val result =
                execOperations.exec {
                    workingDir = root
                    commandLine(
                        jscpd.absolutePath,
                        "-c",
                        root.resolve(CONFIG_FILE).absolutePath,
                        "--exit-code",
                        CLONES_EXIT_CODE.toString(),
                        root.absolutePath,
                    )
                    isIgnoreExitValue = true
                }

            when (val exitCode = result.exitValue) {
                0 -> {
                    Unit
                }

                CLONES_EXIT_CODE -> {
                    logger.warn(GUIDANCE)
                    if (failOnFindings.get()) {
                        throw GradleException(
                            "$DUPLICATION_CHECK_TASK found duplicated code. See the clones and guidance above.",
                        )
                    }
                }

                else -> {
                    throw GradleException("jscpd failed with exit code $exitCode. Its output is above.")
                }
            }
        }

        private fun findUsableJscpd(): File =
            findOnPath(JSCPD)?.takeIf { execOperations.versionSucceeds(it.absolutePath) }
                ?: throw GradleException(INSTALL_MESSAGE)

        private companion object {
            const val JSCPD = "jscpd"
            const val CONFIG_FILE = ".jscpd.json"

            // jscpd uses 1 for every error, and a Rust panic exits with 101.
            const val CLONES_EXIT_CODE = 42

            const val INSTALL_MESSAGE =
                "$DUPLICATION_CHECK_TASK needs jscpd on the PATH of the process running Gradle, " +
                    "and 'jscpd --version' must succeed. " +
                    "Install it with: curl -fsSL https://jscpd.dev/install.sh | bash"

            val GUIDANCE =
                """
                jscpd found duplicated code. Check each clone above and decide:
                1. Real duplication: a code smell or architectural problem. A future change to this code would have to be made in every copy, and someone would have to remember all of them. Remove it: extract the shared code and use it from every place.
                2. Intentional duplication: the copies only look alike and are expected to change independently. Only treat a clone as intentional once you and the user agree on it, or you are certain and say so in your summary. Then add the files of every copy to the "ignore" list in .jscpd.json so jscpd skips them from now on, and state why the duplication is intentional in your summary and in the commit message.
                Before writing a new helper, look for existing utilities and shared files in the project that already cover this code, and use them instead. Shared code lives in :common, test helpers that several modules use live in :common testFixtures, and shared build code lives in build-logic. Code that a second module needs moves to :common instead of being copied.
                """.trimIndent()
        }
    }

internal const val DUPLICATION_CHECK_TASK = "duplicationCheck"
