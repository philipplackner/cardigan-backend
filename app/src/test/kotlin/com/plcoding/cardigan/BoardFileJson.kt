package com.plcoding.cardigan

import com.plcoding.cardigan.common.BOARD_FILE
import com.plcoding.cardigan.common.fileWith
import com.plcoding.cardigan.common.jsonArray

/** [BOARD_FILE] with an unknown field that fills it to exactly [size] bytes. */
fun fileOfSize(size: Int): ByteArray {
    val missing = size - fileWith("pad" to "\"\"").toByteArray().size
    return fileWith("pad" to "\"${"x".repeat(missing)}\"").toByteArray().also { check(it.size == size) }
}

fun cardJson(
    number: Int,
    title: String = "Card $number",
    labels: Iterable<String> = emptyList(),
): String = """{"number":$number,"title":"$title","description":"","labels":${jsonArray(labels.map { "\"$it\"" })}}"""
