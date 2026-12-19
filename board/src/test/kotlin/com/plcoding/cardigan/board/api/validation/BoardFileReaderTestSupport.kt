package com.plcoding.cardigan.board.api.validation

import assertk.assertFailure
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException

/** [labels] is a JSON array. */
internal fun cardJson(
    number: Int,
    title: String = "Card",
    labels: String = "[]",
): String = """{"number":$number,"title":"$title","description":"","labels":$labels}"""

internal fun BoardFileReader.read(
    json: String,
    key: String? = null,
) = read(json.toByteArray(), key)

internal fun BoardFileReader.assertRejected(
    json: String,
    path: String,
    rule: String,
    key: String? = null,
) {
    assertFailure { read(json, key) }
        .isInstanceOf<InvalidExportFileException>()
        .transform { it.path to it.rule }
        .isEqualTo(path to rule)
}
