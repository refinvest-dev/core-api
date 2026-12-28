package com.refinvest.core.tradingreview.adapter.reviewapi

// The parts of the public response schemas that more than one resource uses.
internal object TradingShapes {
    val sha256 = text(Regex("[a-f0-9]{64}"))
    val version = text { it.length in 1..200 }
    val id = text(Regex("[1-9][0-9]{0,18}"))
    val count = integer(0..Long.MAX_VALUE)
    val minimum = integer(1..Long.MAX_VALUE)
    val counts = entriesOf(count)
    val quality = oneOf("PENDING", "ACCEPTABLE", "ACCEPTABLE_WITH_EXCLUSIONS", "REJECTED")
    val capability = oneOf(
        "CLOSED_OUTCOME", "INITIAL_EXPOSURE", "MAX_EXPOSURE", "POSITION_INCREASES", "FEES", "FUNDING_PAYMENTS", "MARKET_PRICE_PATH",
        "VENUE_REPORTED_PNL", "POSITION_MODE_USER_DECLARED", "POSITION_MODE_OBSERVED_COMPATIBLE", "VENUE_POSITION_SUMMARY",
        "EXECUTION_ORIGIN_KNOWN", "STABLE_EPISODE_TIME",
    )
    val artifactRole = oneOf("TRADE_HISTORY", "POSITION_HISTORY")

    val qualitySummary = objectOf(mapOf(
        "qualityStatus" to quality, "rowCountsByArtifactRole" to counts, "ignoredNonTradingRowCounts" to counts,
        "validationIssues" to listOfShape(objectOf(
            mapOf("code" to text, "severity" to oneOf("WARNING", "ERROR"), "artifactRole" to artifactRole),
            mapOf("sourceRowNumber" to nullable(minimum), "field" to nullable(text)),
        )),
        "reconciliationStatusCounts" to counts, "capability" to listOfShape(capability, unique = true), "excludedReasonCounts" to counts,
    ))

    // A page is the one that was asked for and holds every item its total leaves for it.
    fun page(
        item: JsonShape, page: Int, size: Int, around: Map<String, JsonShape> = emptyMap(), check: (items: List<Any?>) -> Unit = {},
    ) = objectOf(around + mapOf(
        "items" to valuesOf(item, 0..size), "page" to integer(page.toLong()..page.toLong()), "size" to integer(size.toLong()..size.toLong()),
        "total" to count,
    )) {
        val items = it["items"] as List<Any?>
        val left = (it["total"] as Long - page.toLong() * size).coerceAtLeast(0)
        require(items.size.toLong() == minOf(left, size.toLong()))
        check(items)
    }
}
