package com.plcoding.cardigan.board.api.validation

import assertk.assertFailure
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import com.plcoding.cardigan.common.domain.exception.InvalidExportFileException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.util.RawValue

/** File F of the test plan, the valid file that every test changes in one place. */
internal const val BOARD_FILE =
    """
    {
      "format": "cardigan.board",
      "formatVersion": 1,
      "exportedAt": "2025-01-02T03:04:05.678Z",
      "board": {
        "name": "Roadmap",
        "key": "CRD",
        "labels": [{"name": "Bug", "color": "RED"}, {"name": "Docs", "color": "TEAL"}],
        "columns": [
          {
            "name": "To do",
            "cards": [
              {
                "number": 109, "title": "Ship it", "description": "", "labels": [],
                "createdAt": "2025-01-01T10:00:00.000Z", "updatedAt": "2025-01-01T11:00:00.000Z"
              },
              {
                "number": 3, "title": "Fix login", "description": "", "labels": ["Bug"],
                "createdAt": "2025-01-01T12:00:00.000Z", "updatedAt": "2025-01-01T13:00:00.000Z"
              }
            ]
          },
          {
            "name": "Done",
            "cards": [
              {
                "number": 7, "title": "Write docs", "description": "a\nb", "labels": ["Docs", "Bug"],
                "createdAt": "2025-01-01T14:00:00.000Z", "updatedAt": "2025-01-01T15:00:00.000Z"
              }
            ]
          }
        ]
      }
    }
    """

private val mapper = JsonMapper.shared()
private val pathSegment = Regex("""[^.\[\]]+""")

/**
 * [BOARD_FILE] with the value at each path replaced by the given JSON, which is written unchanged and
 * may be invalid. A path looks like `board.columns[1].cards[0].title`. A field that doesn't exist is
 * added, and so is an array entry right after the last one.
 */
internal fun fileWith(vararg changes: Pair<String, String>): String {
    val root = mapper.readTree(BOARD_FILE)
    changes.forEach { (path, json) ->
        val (parent, last) = root.locate(path)
        val value = JsonNodeFactory.instance.rawValueNode(RawValue(json))
        when (parent) {
            is ObjectNode -> parent.set(last, value)
            is ArrayNode -> if (last.toInt() == parent.size()) parent.add(value) else parent.set(last.toInt(), value)
            else -> error("nothing can be set at $path")
        }
    }
    return mapper.writeValueAsString(root)
}

/** [BOARD_FILE] without the field at [path]. */
internal fun fileWithout(path: String): String {
    val root = mapper.readTree(BOARD_FILE)
    val (parent, last) = root.locate(path)
    checkNotNull((parent as ObjectNode).remove(last)) { "no field at $path" }
    return mapper.writeValueAsString(root)
}

private fun JsonNode.locate(path: String): Pair<JsonNode, String> {
    val segments =
        pathSegment
            .findAll(path)
            .map { it.value }
            .toList()
    val parent =
        segments.dropLast(1).fold(this) { node, segment ->
            checkNotNull(if (node is ArrayNode) node.get(segment.toInt()) else node.get(segment)) { "no node at $path" }
        }
    return parent to segments.last()
}

internal fun jsonArray(entries: Iterable<String>): String = entries.joinToString(",", "[", "]")

internal fun labelJson(
    name: String,
    color: String = "SKY",
): String = """{"name":"$name","color":"$color"}"""

/** [labels] is a JSON array. */
internal fun cardJson(
    number: Int,
    title: String = "Card",
    labels: String = "[]",
): String = """{"number":$number,"title":"$title","description":"","labels":$labels}"""

internal fun columnJson(
    name: String,
    cards: Iterable<String> = emptyList(),
): String = """{"name":"$name","cards":${jsonArray(cards)}}"""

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
