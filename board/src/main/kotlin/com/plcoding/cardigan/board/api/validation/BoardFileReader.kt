package com.plcoding.cardigan.board.api.validation

import com.plcoding.cardigan.board.api.dto.ImportedBoardFileDto
import com.plcoding.cardigan.board.domain.model.BoardImport
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException
import org.springframework.stereotype.Component
import tools.jackson.core.JacksonException
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.cfg.CoercionAction
import tools.jackson.databind.cfg.CoercionInputShape
import tools.jackson.databind.type.LogicalType
import tools.jackson.module.kotlin.jacksonMapperBuilder
import java.util.BitSet

/** Reads and checks the content of an export file. */
@Component
class BoardFileReader {
    private val mapper =
        jacksonMapperBuilder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Reported as a wrong type otherwise. [scan] checks for trailing content itself.
            .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .withCoercionConfig(LogicalType.Textual) { config ->
                config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
            }.withCoercionConfigDefaults { config ->
                config.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
            }.build()

    /**
     * The normalized content of the file. [key] is the normalized key part, or null to use the
     * file's key. Throws [InvalidExportFileException] at the first violation.
     */
    fun read(
        content: ByteArray,
        key: String?,
    ): BoardImport = BoardFileChecker(key).check(parse(content))

    // why: the parser exceptions aren't kept as the cause, because their messages quote the file.
    @Suppress("SwallowedException")
    private fun parse(content: ByteArray): ImportedBoardFileDto? =
        try {
            // why: read twice, because only the rest of the file shows that a field is sent again. The last
            // one counts, so a wrong type in an earlier one must not fail the file.
            val overridden = scan(content)
            LastFieldsParser(mapper.createParser(content), overridden).use { parser ->
                mapper.readValue(parser, ImportedBoardFileDto::class.java)
            }
        } catch (e: DatabindException) {
            reject(e.toJsonPath(), BoardFileRule.WRONG_TYPE)
        } catch (e: JacksonException) {
            reject(ROOT_PATH, BoardFileRule.NOT_JSON)
        }

    private fun scan(content: ByteArray): BitSet =
        mapper.createParser(content).use { parser ->
            if (parser.nextToken() == null) reject(ROOT_PATH, BoardFileRule.NOT_JSON)
            val overridden = parser.findOverriddenFields()
            if (parser.nextToken() != null) reject(ROOT_PATH, BoardFileRule.NOT_JSON)
            overridden
        }

    // Only declared fields can have a wrong type, so no unknown field name from the file gets in here.
    private fun JacksonException.toJsonPath(): String =
        path
            .joinToString("") { if (it.propertyName == null) "[${it.index}]" else ".${it.propertyName}" }
            .removePrefix(".")
            .ifEmpty { ROOT_PATH }
}
