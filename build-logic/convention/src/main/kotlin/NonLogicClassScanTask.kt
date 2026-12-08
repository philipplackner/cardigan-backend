import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.DataInputStream
import java.io.File

/**
 * Class annotations that mark a class as wiring, configuration or JPA persistence, not logic worth
 * mutating. `@Repository` marks the JPA adapters, which only persistence and E2E tests reach.
 */
internal val NON_LOGIC_CLASS_ANNOTATIONS =
    setOf(
        "org.springframework.context.annotation.Configuration",
        "org.springframework.boot.context.properties.ConfigurationProperties",
        "org.springframework.boot.autoconfigure.SpringBootApplication",
        "org.springframework.stereotype.Repository",
        "jakarta.persistence.Entity",
    )

/**
 * Writes one PIT class pattern per line for every compiled class directly annotated with one of
 * [NON_LOGIC_CLASS_ANNOTATIONS], plus a pattern for its nested classes.
 */
@CacheableTask
abstract class NonLogicClassScanTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classDirs: ConfigurableFileCollection

    @get:OutputFile
    abstract val patterns: RegularFileProperty

    @TaskAction
    fun scan() {
        val names =
            classDirs.files
                .filter { it.isDirectory }
                .flatMap { dir ->
                    dir
                        .walk()
                        .filter { it.isFile && it.name.endsWith(".class") }
                        .toList()
                }.mapNotNull { file -> readAnnotatedClassName(file) }
                .sorted()
        patterns
            .get()
            .asFile
            .writeText(names.flatMap { listOf(it, "$it$*") }.joinToString("\n"))
    }

    private fun readAnnotatedClassName(file: File): String? =
        DataInputStream(file.inputStream().buffered()).use { input ->
            val classFile = ClassFileHeader.read(input)
            val annotated = classFile.annotationTypes.any { it in NON_LOGIC_CLASS_ANNOTATIONS }
            if (annotated) classFile.name else null
        }
}

/**
 * Reads only the class name and the runtime-visible class annotations of a class file
 * (JVMS chapter 4). Avoids a bytecode library on the build-logic classpath.
 */
private class ClassFileHeader(
    val name: String,
    val annotationTypes: List<String>,
) {
    companion object {
        fun read(input: DataInputStream): ClassFileHeader {
            require(input.readInt() == 0xCAFEBABE.toInt()) { "Not a class file" }
            input.skipBytes(MINOR_AND_MAJOR_VERSION_BYTES)
            val pool = readConstantPool(input)
            val utf8 = pool.utf8
            input.skipBytes(2)
            val name = utf8.getValue(pool.classNameIndex.getValue(input.readUnsignedShort())).replace('/', '.')
            input.skipBytes(2)
            input.skipBytes(2 * input.readUnsignedShort())
            repeat(2) { skipMembers(input) }
            var annotationTypes = emptyList<String>()
            repeat(input.readUnsignedShort()) {
                val attributeName = utf8[input.readUnsignedShort()]
                val length = input.readInt()
                if (attributeName == "RuntimeVisibleAnnotations") {
                    annotationTypes = readAnnotationTypes(input, utf8)
                } else {
                    input.skipBytes(length)
                }
            }
            return ClassFileHeader(name, annotationTypes)
        }

        private class ConstantPool(
            val utf8: Map<Int, String>,
            val classNameIndex: Map<Int, Int>,
        )

        private fun readConstantPool(input: DataInputStream): ConstantPool {
            val utf8 = mutableMapOf<Int, String>()
            val classes = mutableMapOf<Int, Int>()
            val count = input.readUnsignedShort()
            var index = 1
            while (index < count) {
                when (val tag = input.readUnsignedByte()) {
                    CONSTANT_UTF8 -> {
                        utf8[index] = input.readUTF()
                    }

                    CONSTANT_CLASS -> {
                        classes[index] = input.readUnsignedShort()
                    }

                    CONSTANT_STRING, CONSTANT_METHOD_TYPE, CONSTANT_MODULE, CONSTANT_PACKAGE -> {
                        input.skipBytes(2)
                    }

                    CONSTANT_METHOD_HANDLE -> {
                        input.skipBytes(METHOD_HANDLE_INFO_BYTES)
                    }

                    CONSTANT_INTEGER, CONSTANT_FLOAT, CONSTANT_FIELD_REF, CONSTANT_METHOD_REF,
                    CONSTANT_INTERFACE_METHOD_REF, CONSTANT_NAME_AND_TYPE, CONSTANT_DYNAMIC, CONSTANT_INVOKE_DYNAMIC,
                    -> {
                        input.skipBytes(Int.SIZE_BYTES)
                    }

                    CONSTANT_LONG, CONSTANT_DOUBLE -> {
                        input.skipBytes(Long.SIZE_BYTES)
                        index++
                    }

                    else -> {
                        error("Unknown constant pool tag $tag")
                    }
                }
                index++
            }
            return ConstantPool(utf8, classes)
        }

        private fun skipMembers(input: DataInputStream) {
            repeat(input.readUnsignedShort()) {
                input.skipBytes(MEMBER_FLAGS_NAME_AND_DESCRIPTOR_BYTES)
                repeat(input.readUnsignedShort()) {
                    input.skipBytes(2)
                    input.skipBytes(input.readInt())
                }
            }
        }

        private fun readAnnotationTypes(
            input: DataInputStream,
            utf8: Map<Int, String>,
        ): List<String> = List(input.readUnsignedShort()) { readAnnotation(input, utf8) }

        private fun readAnnotation(
            input: DataInputStream,
            utf8: Map<Int, String>,
        ): String {
            val descriptor = utf8.getValue(input.readUnsignedShort())
            repeat(input.readUnsignedShort()) {
                input.skipBytes(2)
                skipElementValue(input, utf8)
            }
            return descriptor
                .removePrefix("L")
                .removeSuffix(";")
                .replace('/', '.')
        }

        private fun skipElementValue(
            input: DataInputStream,
            utf8: Map<Int, String>,
        ) {
            when (input.readUnsignedByte().toChar()) {
                'e' -> input.skipBytes(ENUM_TYPE_AND_CONST_NAME_BYTES)
                '@' -> readAnnotation(input, utf8)
                '[' -> repeat(input.readUnsignedShort()) { skipElementValue(input, utf8) }
                else -> input.skipBytes(2)
            }
        }
    }
}

// Constant pool tags and entry sizes from JVMS chapter 4.4.
private const val CONSTANT_UTF8 = 1
private const val CONSTANT_INTEGER = 3
private const val CONSTANT_FLOAT = 4
private const val CONSTANT_LONG = 5
private const val CONSTANT_DOUBLE = 6
private const val CONSTANT_CLASS = 7
private const val CONSTANT_STRING = 8
private const val CONSTANT_FIELD_REF = 9
private const val CONSTANT_METHOD_REF = 10
private const val CONSTANT_INTERFACE_METHOD_REF = 11
private const val CONSTANT_NAME_AND_TYPE = 12
private const val CONSTANT_METHOD_HANDLE = 15
private const val CONSTANT_METHOD_TYPE = 16
private const val CONSTANT_DYNAMIC = 17
private const val CONSTANT_INVOKE_DYNAMIC = 18
private const val CONSTANT_MODULE = 19
private const val CONSTANT_PACKAGE = 20

private const val MINOR_AND_MAJOR_VERSION_BYTES = 4
private const val METHOD_HANDLE_INFO_BYTES = 3
private const val MEMBER_FLAGS_NAME_AND_DESCRIPTOR_BYTES = 6
private const val ENUM_TYPE_AND_CONST_NAME_BYTES = 4
