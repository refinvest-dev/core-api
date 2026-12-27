package com.refinvest.core.tradingreview.adapter.reviewapi.analysis

import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.ENTRY
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.EXPOSURE
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.TRACE
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.bytes
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.error
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.mapper
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.metric
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.page
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.sample
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.successes
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.unitId
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode

class AnalysisResponseDecoderTest {
    @Test
    fun `every success is relayed as the bytes it came in`() {
        assertEquals(AnalysisOperation.entries.toSet(), successes.map { it.first.operation }.toSet())
        for ((request, node) in successes) {
            val body = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(node)
            val relay = assertIs<AnalysisRelayResult.Relay>(decode(request, body), "${request.operation}")
            assertSame(body, relay.body)
            assertEquals(success(request), relay.status)
        }
    }

    @Test
    fun `a missing field an unknown field and an unexpected null are refused everywhere`() {
        // Counts by a name are the only objects with free names.
        val maps = setOf("excludedReasonCounts", "rowCountsByArtifactRole", "ignoredNonTradingRowCounts", "reconciliationStatusCounts")
        val optional = setOf("startedAt", "lineage", "exclusionReason", "sourceRowNumber", "field", "openedAt", "closedAt",
            "initialQuantity", "initialNotional", "netTradingPnl")
        // The same names are not optional everywhere: a membership of the evidence always says its reason, and a row its number.
        val evidenceOptional = setOf("occurredAt", "openedAt", "closedAt", "price", "allocatedFee", "allocatedReportedPnl", "maskedTradeId",
            "maskedOrderId")
        val evidenceNullable = evidenceOptional + "exclusionReason"
        val nullable = optional + setOf(
            "entryWithinWindowRate", "elapsedTimeDistribution", "medianNextEntryVsLossEpisodeRatio", "ratioDistribution",
            "percentageDeltaDistribution", "winDistribution", "lossDistribution", "medianDifferenceMicroseconds", "medianRatio",
            "medianRatioReason", "minimum", "p25", "median", "p75", "maximum", "mean", "baselineMedian", "baselineRatio",
            "baselineDelta", "baselineReason",
        )
        var mutations = 0
        for ((request, node) in successes) {
            val evidence = request.operation == AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ
            for (path in objects(node)) {
                val name = path.lastOrNull { it is String }
                if (name in maps) continue
                fun check(expected: Boolean, change: String, mutate: (ObjectNode) -> Unit) {
                    val changed = node.deepCopy()
                    mutate(at(changed, path) as ObjectNode)
                    val relayed = decode(request, bytes(changed)) is AnalysisRelayResult.Relay
                    assertEquals(expected, relayed, "${request.operation} $path $change")
                    mutations++
                }
                check(false, "+unknown") { it.put("unknown", 1) }
                for (field in at(node, path).propertyNames().toList()) {
                    check(field in if (evidence) evidenceOptional else optional, "-$field") { it.remove(field) }
                    check(field in if (evidence) evidenceNullable else nullable, "$field=null") { it.putNull(field) }
                    // No field of any response is an array of arrays.
                    check(false, "$field=[[]]") { it.putArray(field).addArray() }
                }
            }
        }
        assertTrue(mutations > 1000, "$mutations")
    }

    @Test
    fun `a success names the resource that was asked for`() {
        val review = sample("review")
        fun refused(request: AnalysisRequest, node: JsonNode) = assertIs<AnalysisRelayResult.Failure>(decode(request, bytes(node)), "$node")

        refused(AnalysisFixtures.admit, sample("runPending").put("ledgerRevisionId", "52"))
        refused(AnalysisRequest.RunRead("72"), sample("runPending"))
        refused(AnalysisRequest.RunsList(32, 0, 20), page(listOf(sample("runPending"))))
        refused(AnalysisRequest.ReviewRead("72"), review)
        refused(AnalysisRequest.MetricRead("72", ENTRY), metric(ENTRY))
        refused(AnalysisRequest.MetricRead("71", ENTRY), metric(EXPOSURE))
        refused(AnalysisRequest.MetricRead("71", ENTRY), metric(ENTRY).put("definitionId", EXPOSURE))
        refused(AnalysisRequest.MetricRead("71", "UNKNOWN"), metric(ENTRY).put("id", "UNKNOWN").put("definitionId", "UNKNOWN"))
        refused(AnalysisRequest.ReviewUnitsList("72", 0, 20, null, null), page(listOf(sample("unit"))))
        refused(AnalysisRequest.ReviewUnitRead("71", "other"), sample("unit"))
        refused(AnalysisRequest.ReviewUnitEvidenceRead("72", unitId, 0, 2), sample("evidence"))
        refused(AnalysisRequest.ReviewUnitEvidenceRead("71", "other", 0, 2), sample("evidence"))
        // One Metric of another Run inside an otherwise correct Review.
        refused(AnalysisRequest.ReviewRead("71"), review.deepCopy().apply { (get("metrics").get(1) as ObjectNode).put("analysisRunId", "72") })
    }

    @Test
    fun `a Run has the fields of its status and no other`() {
        val request = AnalysisRequest.RunRead("71")
        val refused = listOf(
            sample("runPending").put("status", "COMPLETED"), sample("runPending").put("status", "FAILED"),
            sample("runCompleted").put("status", "RUNNING"), sample("runCompleted").put("status", "FAILED"),
            sample("runFailed").put("status", "COMPLETED"), sample("runPending").put("status", "CANCELLED"),
            sample("runPending").put("completedAt", "2026-12-01T00:00:00Z"), sample("runPending").put("id", 71),
            sample("runPending").put("createdAt", "2026-12-01 00:00:00"), sample("runPending").put("analysisConfigHash", "A".repeat(64)),
        )
        for (node in refused) assertIs<AnalysisRelayResult.Failure>(decode(request, bytes(node)), "$node")
    }

    @Test
    fun `the three Metrics come once each in their order`() {
        val request = AnalysisRequest.ReviewRead("71")
        fun metrics(change: (ArrayNode) -> Unit) = sample("review").apply { change(get("metrics") as ArrayNode) }
        val refused = listOf(
            metrics { it.remove(2) }, metrics { it.removeAll() }, metrics { it.add(it.get(0)) },
            metrics { val first = it.remove(0); it.add(first) }, metrics { it.set(1, it.get(0)) },
        )
        for (node in refused) assertIs<AnalysisRelayResult.Failure>(decode(request, bytes(node)))
    }

    @Test
    fun `a membership preview holds twenty items or all of them`() {
        val request = AnalysisRequest.MetricRead("71", ENTRY)
        fun preview(items: Int, total: Long) = metric(ENTRY).apply {
            val memberships = putObject("memberships")
            val array = memberships.putArray("items")
            repeat(items) { array.addObject().put("reviewUnitId", "unit-$it").put("role", "SUBJECT").putNull("exclusionReason") }
            memberships.put("total", total)
        }
        for ((items, total) in listOf(0 to 0L, 1 to 1L, 20 to 20L, 20 to 21L, 20 to 4_000L)) {
            assertIs<AnalysisRelayResult.Relay>(decode(request, bytes(preview(items, total))), "$items of $total")
        }
        for ((items, total) in listOf(0 to 1L, 1 to 0L, 19 to 20L, 21 to 21L, 1 to -1L)) {
            assertIs<AnalysisRelayResult.Failure>(decode(request, bytes(preview(items, total))), "$items of $total")
        }
        val reason = preview(1, 1).apply { (at("/memberships/items/0") as ObjectNode).put("exclusionReason", "OUTCOME_NOT_LOSS") }
        assertIs<AnalysisRelayResult.Failure>(decode(request, bytes(reason)))
    }

    @Test
    fun `a page is the requested one and complete`() {
        fun units(count: Int) = List(count) { sample("unit").put("id", "unit-$it") }
        fun request(page: Int, size: Int) = AnalysisRequest.ReviewUnitsList("71", page, size, null, null)
        for ((request, node) in listOf(
            request(0, 3) to page(units(3), 0, 3, 9), request(2, 4) to page(units(1), 2, 4, 9), request(3, 4) to page(units(0), 3, 4, 9),
            request(Int.MAX_VALUE, 100) to page(units(0), Int.MAX_VALUE, 100, 9), request(0, 20) to page(units(0)),
        )) assertIs<AnalysisRelayResult.Relay>(decode(request, bytes(node)), "$node")
        for ((request, node) in listOf(
            request(0, 3) to page(units(2), 0, 3, 9), request(0, 3) to page(units(4), 0, 3, 9), request(2, 4) to page(units(0), 2, 4, 9),
            request(3, 4) to page(units(1), 3, 4, 9), request(1, 3) to page(units(3), 0, 3, 9), request(0, 3) to page(units(3), 0, 4, 9),
            request(0, 3) to page(units(0), 0, 3, -1),
        )) assertIs<AnalysisRelayResult.Failure>(decode(request, bytes(node)), "$node")
    }

    @Test
    fun `evidence is complete and each record names a row beside it`() {
        fun relayed(page: Int = 0, size: Int = 2, change: (ObjectNode) -> Unit) =
            decode(AnalysisRequest.ReviewUnitEvidenceRead("71", unitId, page, size), bytes(sample("evidence").also(change))) is AnalysisRelayResult.Relay
        fun ObjectNode.item(index: Int) = get("items").get(index) as ObjectNode
        fun ObjectNode.array(name: String) = get(name) as ArrayNode
        fun ObjectNode.row(item: Int, index: Int = 0) = item(item).array("sourceEvidence").get(index) as ObjectNode
        fun ObjectNode.direct() = array("directEvidence").get(0) as ObjectNode

        val accepted = listOf<(ObjectNode) -> Unit>(
            { it.array("directEvidence").removeAll() },
            { it.put("total", 2) },
            { it.row(0).put("rawAvailability", "DELETED").put("rawReparseAvailable", false) },
            { it.row(0).put("rawReparseAvailable", false) },
            { it.row(0).array("allowlistedFields").removeAll() },
            { it.row(0).put("maskedTradeId", "tra_-_9") },
            { (it.item(0).get("allocation") as ObjectNode).put("action", "REVERSAL_OPEN") },
        )
        accepted.forEachIndexed { index, change -> assertTrue(relayed(change = change), "accepted $index") }

        val refused = listOf<(ObjectNode) -> Unit>(
            // A page that is short, too long, unordered or repeats an allocation.
            { it.array("items").remove(1) },
            { it.put("total", 1) },
            { it.array("items").apply { add(remove(0)) } },
            { it.item(1).put("allocationId", "allocation_1") },
            // Three records in their order.
            { it.item(0).array("records").remove(2) },
            { it.item(0).array("records").apply { add(remove(0)) } },
            { it.item(0).array("records").apply { add(get(2).deepCopy()) } },
            { (it.item(0).array("records").get(1) as ObjectNode).put("recordType", "VENUE_POSITION_SUMMARY") },
            // The rows are exactly the ones the records name.
            { it.item(0).array("sourceEvidence").removeAll() },
            { it.item(1).array("sourceEvidence").remove(0) },
            { it.item(0).array("sourceEvidence").add(it.row(1)) },
            { it.item(0).array("sourceEvidence").add(it.row(0).deepCopy()) },
            { it.item(1).array("sourceEvidence").apply { add(remove(0)) } },
            { it.row(0).put("id", "row_8") },
            // Direct evidence is one position summary with its own row.
            { it.array("directEvidence").add(it.direct().deepCopy()) },
            { (it.direct().get("tradingRecord") as ObjectNode).put("recordType", "EXECUTION") },
            { (it.direct().get("sourceEvidence") as ObjectNode).put("id", "row_1") },
            { it.array("memberships").removeAll() },
            { (it.array("memberships").get(0) as ObjectNode).put("exclusionReason", "OUTCOME_UNAVAILABLE") },
            { (it.array("memberships").get(0) as ObjectNode).put("metricId", "UNKNOWN") },
            { (it.array("memberships").get(0) as ObjectNode).put("role", "OTHER") },
            // The retained copy never carries an original number, and a deleted file cannot be read again.
            { it.row(0).put("maskedTradeId", "123456") },
            { it.row(0).put("maskedTradeId", "tid_abc") },
            { it.row(0).put("maskedOrderId", "tra_abc") },
            { it.row(0).put("rawAvailability", "DELETED") },
            { it.row(0).put("evidenceKind", "RAW") },
            { it.row(0).put("sourceRowNumber", 0) },
            { it.row(0).put("fileName", "trades.csv") },
            { (it.item(0).get("allocation") as ObjectNode).put("action", "BUY") },
            { it.put("evidenceHash", "a".repeat(64)) },
        )
        refused.forEachIndexed { index, change -> assertTrue(!relayed(change = change), "refused $index") }

        assertTrue(relayed(1, 2) { it.put("page", 1).array("items").remove(0) })
        assertTrue(relayed(2, 2) { it.put("page", 2).array("items").removeAll() })
        assertTrue(!relayed(1, 2) { it.array("items").remove(0) })
        assertTrue(!relayed(0, 3) {})
    }

    @Test
    fun `text that is not one strict JSON value is refused`() {
        val request = AnalysisRequest.RunRead("71")
        val valid = String(bytes(sample("runPending")))
        val bad = listOf("", " ", "null", "[]", "[$valid]", "$valid{}", "$valid x", valid.dropLast(1), valid.replaceFirst("{", "{\"id\":\"71\","),
            valid.replace("Asia/Seoul", "\\ud800"), valid.replace("Asia/Seoul", "\\u0000"), valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1.0"),
            valid.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""))
        for (text in bad) assertIs<AnalysisRelayResult.Failure>(decode(request, text.toByteArray()), text.take(80))
        assertIs<AnalysisRelayResult.Failure>(decode(request, valid.replace("Asia/Seoul", "\u00e9").toByteArray(Charsets.ISO_8859_1)))
        assertIs<AnalysisRelayResult.Failure>(decode(request, valid.toByteArray(), cancelled = true))
        // The body of another operation is not a success of this one.
        assertIs<AnalysisRelayResult.Failure>(AnalysisResponseDecoder(AnalysisOperation.RUNS_LIST).decode(200, valid.toByteArray(), TRACE, request) { false })
    }

    @Test
    fun `the largest page of units passes and a body over two mebibytes does not`() {
        val long = "u".repeat(12_000)
        val request = AnalysisRequest.ReviewUnitsList("71", 0, 100, null, null)
        val large = bytes(page(List(100) { sample("unit").put("id", "$long$it") }, 0, 100))
        assertTrue(large.size > 1024 * 1024)
        assertContentEquals(large, assertIs<AnalysisRelayResult.Relay>(decode(request, large)).body)

        val run = AnalysisRequest.RunRead("71")
        val body = bytes(sample("runPending"))
        fun padded(size: Int) = body + ByteArray(size - body.size) { ' '.code.toByte() }
        assertIs<AnalysisRelayResult.Relay>(decode(run, padded(AnalysisResponseDecoder.MAX_BYTES)))
        assertIs<AnalysisRelayResult.Failure>(decode(run, padded(AnalysisResponseDecoder.MAX_BYTES + 1)))
    }

    @Test
    fun `each operation relays exactly its registered errors`() {
        val unknown = "분석 접수 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요."
        val noInput = "이 거래 원장 버전에는 분석 입력 근거가 없습니다."
        val tooMany = "분석 기간의 거래가 2001건으로 한도 2000건을 넘습니다. 기간을 줄여 다시 요청하세요."
        val common = setOf(
            400 to error("REQUEST_INVALID", false), 403 to error("MEMBER_ACCESS_DENIED", false), 404 to error("RESOURCE_NOT_FOUND", false),
            410 to error("RESOURCE_DELETED", false), 500 to error("INTERNAL_ERROR", false), 503 to error("AUTHORITY_UNAVAILABLE", true),
            503 to error("TRADING_REVIEW_UNAVAILABLE", true), 504 to error("REQUEST_DEADLINE_EXCEEDED", true),
        )
        val result = setOf(409 to error("RESULT_NOT_AVAILABLE", true), 409 to error("RESULT_NOT_AVAILABLE", false))
        val admission = setOf(
            400 to error("IDEMPOTENCY_KEY_INVALID", false), 409 to error("IDEMPOTENCY_PAYLOAD_CONFLICT", false),
            409 to error("RESOURCE_STATE_CONFLICT", false), 409 to error("CONCURRENT_MODIFICATION", true),
            422 to error("VERSION_UNAVAILABLE", false), 422 to error("INVALID_ANALYSIS_CONFIG", false),
            422 to error("ANALYTICS_INPUT_UNAVAILABLE", false, noInput), 422 to error("ANALYSIS_TRADE_COUNT_EXCEEDED", false, tooMany),
            503 to error("RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN", true, unknown),
        )
        // Never public: internal authentication, a wrong flag, message, trace or status, and an extra field.
        val never = setOf(
            401 to error("SERVICE_AUTHENTICATION_FAILED", false), 401 to error("USER_DELEGATION_INVALID", false),
            403 to error("CALLER_NOT_ALLOWED", false), 403 to error("CSRF_VALIDATION_FAILED", false),
            409 to error("CONCURRENT_MODIFICATION", false), 409 to error("RESOURCE_STATE_CONFLICT", true),
            422 to error("ANALYTICS_INPUT_UNAVAILABLE", false), 422 to error("ANALYSIS_TRADE_COUNT_EXCEEDED", false),
            422 to error("ANALYSIS_TRADE_COUNT_EXCEEDED", false, tooMany.replace("2001", "x")),
            422 to error("VERSION_UNAVAILABLE", false, noInput), 503 to error("RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN", true),
            503 to error("AUTHORITY_UNAVAILABLE", false), 404 to error("RESOURCE_NOT_FOUND", false, "Run 71을 찾을 수 없습니다."),
            404 to error("RESOURCE_NOT_FOUND", false, trace = "f".repeat(32)), 404 to error("REQUEST_INVALID", false),
            404 to error("RESOURCE_NOT_FOUND", false).replaceFirst("{", "{\"detail\":\"x\","), 429 to error("REQUEST_INVALID", true),
            204 to error("REQUEST_INVALID", false), 302 to error("REQUEST_INVALID", false),
        )
        for (request in successes.map { it.first }.distinctBy { it.operation }) {
            val allowed = common + when (request.operation) {
                AnalysisOperation.ADMIT -> admission
                AnalysisOperation.RUN_READ, AnalysisOperation.RUNS_LIST -> emptySet()
                else -> result
            }
            for ((status, body) in common + result + admission + never) {
                val bytes = body.toByteArray()
                val decoded = decoder(request).decode(status, bytes, TRACE, request) { false }
                if ((status to body) in allowed) {
                    val relay = assertIs<AnalysisRelayResult.Relay>(decoded, "${request.operation} $status $body")
                    assertEquals(status, relay.status)
                    assertSame(bytes, relay.body)
                } else {
                    assertIs<AnalysisRelayResult.Failure>(decoded, "${request.operation} $status $body")
                }
            }
            // The other operations' success status is not a success here.
            val node = successes.first { it.first.operation == request.operation }.second
            for (status in listOf(200, 201, 202) - success(request)) {
                assertIs<AnalysisRelayResult.Failure>(decoder(request).decode(status, bytes(node), TRACE, request) { false })
            }
        }
    }

    private fun success(request: AnalysisRequest) = if (request.operation == AnalysisOperation.ADMIT) 202 else 200

    private fun decoder(request: AnalysisRequest) = AnalysisResponseDecoder(request.operation)

    private fun decode(request: AnalysisRequest, body: ByteArray, cancelled: Boolean = false) =
        decoder(request).decode(success(request), body, TRACE, request) { cancelled }.also {
            if (it is AnalysisRelayResult.Failure) assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, it.kind)
        }

    /** The path of every object of [node]. */
    private fun objects(node: JsonNode, path: List<Any> = emptyList()): List<List<Any>> = when (node) {
        is ObjectNode -> listOf(path) + node.propertyNames().flatMap { objects(node.get(it), path + it) }
        is ArrayNode -> (0 until node.size()).flatMap { objects(node.get(it), path + it) }
        else -> emptyList()
    }

    private fun at(node: JsonNode, path: List<Any>): JsonNode =
        path.fold(node) { current, step -> if (step is Int) current.get(step) else current.get(step as String) }
}
