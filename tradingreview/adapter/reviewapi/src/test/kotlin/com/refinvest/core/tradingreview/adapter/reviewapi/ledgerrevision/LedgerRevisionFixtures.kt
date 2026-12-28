package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

// The synthetic example of Context's trading-review-ledger.yaml, with the field set Go sends.
internal object LedgerRevisionFixtures {
    const val ID = "3f2a9c10-5b7e-4d21-9a44-0c1d2e3f4a5b"
    const val BOOK = 201L
    val TRACE = "d".repeat(32)
    val mapper: JsonMapper = JsonMapper.builder().build()
    private val sample = requireNotNull(javaClass.getResourceAsStream("/ledger-revision.json")).use(mapper::readTree)

    fun revision(number: Long = 7): ObjectNode = (sample.deepCopy() as ObjectNode).apply {
        if (number != 7L) put("id", "3f2a9c10-5b7e-4d21-9a44-" + number.toString().padStart(12, '0')).put("revisionNumber", number)
    }

    fun page(items: List<JsonNode>, page: Int = 0, size: Int = 20, total: Long = items.size.toLong()): ObjectNode =
        mapper.createObjectNode().apply {
            putArray("items").apply { items.forEach { add(it) } }
            put("page", page).put("size", size).put("total", total)
        }

    fun bytes(node: JsonNode): ByteArray = mapper.writeValueAsBytes(node)

    fun error(code: String, retryable: Boolean, trace: String = TRACE) =
        """{"code":"$code","message":"요청을 처리할 수 없습니다.","traceId":"$trace","retryable":$retryable}""".toByteArray()

    /** Every way in which one Revision breaks the contract. */
    val broken: Map<String, ObjectNode.() -> Unit> = mapOf(
        "upper case ID" to { put("id", ID.uppercase()) },
        "zero revision number" to { put("revisionNumber", 0) },
        "text revision number" to { put("revisionNumber", "7") },
        "short hash" to { put("inputSetHash", "a".repeat(63)) },
        "other hash specification" to { put("hashSpecificationVersion", "TRADING_INPUT_SET_HASH_V2") },
        "one artifact" to { (get("sourceArtifacts") as tools.jackson.databind.node.ArrayNode).remove(1) },
        "one role twice" to { (get("sourceArtifacts").get(1) as ObjectNode).put("role", "TRADE_HISTORY") },
        "object key of an artifact" to { (get("sourceArtifacts").get(0) as ObjectNode).put("objectKey", "raw/1") },
        "other position mode" to { put("declaredPositionMode", "HEDGE") },
        "two sessions" to { (get("sourceImportSessionIds") as tools.jackson.databind.node.ArrayNode).add("102") },
        "empty coverage" to { (get("coverage") as ObjectNode).put("endExclusive", "2026-01-02T03:04:05Z") },
        "unknown completeness" to { put("coverageCompleteness", "NOT_PROVEN") },
        "negative count" to { put("episodeCount", -1) },
        "guessed base asset" to { (get("instrumentDescriptors").get(0) as ObjectNode).put("baseAsset", "BTC") },
        "instrument twice" to { (get("instrumentDescriptors") as tools.jackson.databind.node.ArrayNode).add(get("instrumentDescriptors").get(0).deepCopy()) },
        "missing version" to { (get("normalizerVersionSet") as ObjectNode).remove("adapterVersion") },
        "extra version" to { (get("reconstructionVersionSet") as ObjectNode).put("extra", "v1") },
        "unknown capability" to { (get("capability") as tools.jackson.databind.node.ArrayNode).add("OTHER") },
        "unknown quality" to { (get("qualitySummary") as ObjectNode).put("qualityStatus", "GOOD") },
        "a parent" to { (get("parentLedgerRevisionIds") as tools.jackson.databind.node.ArrayNode).add(ID) },
        "a lineage" to { putObject("lineage") },
        "missing field" to { remove("publishedAt") },
        "unknown field" to { put("ownerId", "42") },
        "local time" to { put("createdAt", "2026-01-04T00:00:00") },
    )
}
