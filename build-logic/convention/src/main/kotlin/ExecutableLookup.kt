import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File

/** Returns the first executable file named [executable] in a directory of the `PATH`, or `null`. */
internal fun findOnPath(executable: String): File? =
    System
        .getenv("PATH")
        .orEmpty()
        .split(File.pathSeparator)
        .filter { it.isNotBlank() }
        .map { File(it, executable) }
        .firstOrNull { it.isFile && it.canExecute() }

/** Returns whether `[executable] --version` exits with 0, and `false` when the process can't start. */
internal fun ExecOperations.versionSucceeds(executable: String): Boolean =
    try {
        exec {
            commandLine(executable, "--version")
            standardOutput = ByteArrayOutputStream()
            errorOutput = ByteArrayOutputStream()
            isIgnoreExitValue = true
        }.exitValue == 0
    } catch (_: Exception) {
        false
    }
