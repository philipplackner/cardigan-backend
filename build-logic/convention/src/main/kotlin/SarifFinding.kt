/** One result of a SARIF report, with its effective level. */
internal data class SarifFinding(
    val ruleId: String,
    val level: String,
    val location: String,
    val message: String,
) {
    val isError: Boolean get() = level == ERROR_LEVEL

    companion object {
        private const val ERROR_LEVEL = "error"
        private const val DEFAULT_LEVEL = "warning"

        /**
         * Reads every result of a parsed SARIF document. A result without its own `level` takes the
         * `defaultConfiguration.level` of its rule, and `warning` when the rule has none, as the SARIF spec says.
         */
        fun of(sarif: Map<*, *>): List<SarifFinding> =
            (sarif["runs"] as? List<*>)
                .orEmpty()
                .filterIsInstance<Map<*, *>>()
                .flatMap(::runFindings)

        private fun runFindings(run: Map<*, *>): List<SarifFinding> {
            val tool = run["tool"] as? Map<*, *>
            val components =
                listOfNotNull(tool?.get("driver") as? Map<*, *>) +
                    (tool?.get("extensions") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            val ruleLevels =
                components
                    .flatMap { (it["rules"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>() }
                    .mapNotNull { rule ->
                        val level = (rule["defaultConfiguration"] as? Map<*, *>)?.get("level") as? String
                        (rule["id"] as? String)?.let { id -> level?.let { id to it } }
                    }.toMap()
            return (run["results"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { result ->
                val ruleId = (result["ruleId"] as? String).orEmpty()
                SarifFinding(
                    ruleId = ruleId,
                    level = result["level"] as? String ?: ruleLevels[ruleId] ?: DEFAULT_LEVEL,
                    location = location(result),
                    message = ((result["message"] as? Map<*, *>)?.get("text") as? String).orEmpty(),
                )
            }
        }

        private fun location(result: Map<*, *>): String {
            val physical =
                ((result["locations"] as? List<*>)?.firstOrNull() as? Map<*, *>)?.get("physicalLocation") as? Map<*, *>
            val uri = ((physical?.get("artifactLocation") as? Map<*, *>)?.get("uri") as? String).orEmpty()
            val line = (physical?.get("region") as? Map<*, *>)?.get("startLine")
            return if (line == null) uri else "$uri:$line"
        }
    }
}
