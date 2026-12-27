package com.refinvest.core.tradingreview.adapter.reviewapi.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

// Samples of the public response schemas. The Metric values and the pair come from Context's result-integrity-v2 vector.
internal object AnalysisFixtures {
    val TRACE = "d".repeat(32)
    const val ENTRY = "ENTRY_WITHIN_WINDOW_AFTER_LOSS"
    const val EXPOSURE = "INITIAL_EXPOSURE_CHANGE_AFTER_LOSS"
    const val HOLDING = "WIN_LOSS_HOLDING_DURATION_DIFFERENCE"
    private const val GENERIC = "요청을 처리할 수 없습니다."

    val mapper: JsonMapper = JsonMapper.builder().build()
    private val samples = requireNotNull(javaClass.getResourceAsStream("/analysis-responses.json")).use(mapper::readTree)

    fun sample(name: String): ObjectNode = samples.get(name).deepCopy() as ObjectNode
    fun metric(id: String): ObjectNode = sample("review").get("metrics").single { it.get("id").asString() == id }.deepCopy() as ObjectNode
    val unitId: String = samples.get("unit").get("id").asString()

    fun page(items: List<JsonNode>, page: Int = 0, size: Int = 20, total: Long = items.size.toLong()): ObjectNode =
        mapper.createObjectNode().apply {
            putArray("items").apply { items.forEach { add(it) } }
            put("page", page).put("size", size).put("total", total)
        }

    val admit = AnalysisRequest.Admit("51", """{"analysisConfig":{}}""".toByteArray(), "Mixed.Key~1")

    /** Every operation with a success that Go can send for it. */
    val successes: List<Pair<AnalysisRequest, ObjectNode>> = listOf(
        admit to sample("runPending"),
        admit to sample("runCompleted"),
        admit to sample("runFailed"),
        AnalysisRequest.RunRead("71") to sample("runPending").put("status", "RUNNING").put("progressStage", "DISPATCHING").putNull("startedAt"),
        AnalysisRequest.RunRead("71") to sample("runCompleted"),
        AnalysisRequest.RunRead("71") to sample("runFailed"),
        AnalysisRequest.RunsList(31, 0, 20) to page(listOf(sample("runCompleted"), sample("runFailed"))),
        AnalysisRequest.RunsList(31, 7, 2) to page(emptyList(), 7, 2, 3),
        AnalysisRequest.ReviewRead("71") to sample("review"),
        AnalysisRequest.MetricRead("71", ENTRY) to metric(ENTRY),
        AnalysisRequest.MetricRead("71", EXPOSURE) to metric(EXPOSURE),
        AnalysisRequest.MetricRead("71", HOLDING) to metric(HOLDING),
        AnalysisRequest.MetricPairsList("71", EXPOSURE, 1, 1) to page(listOf(sample("pair")), 1, 1, 3),
        AnalysisRequest.ReviewUnitsList("71", 0, 20, ENTRY, "SUBJECT") to page(listOf(sample("unit"))),
        AnalysisRequest.ReviewUnitRead("71", unitId) to sample("unit"),
        AnalysisRequest.ReviewUnitEvidenceRead("71", unitId, 0, 2) to sample("evidence"),
        // A unit without an allocation has its evidence outside the items.
        AnalysisRequest.ReviewUnitEvidenceRead("71", unitId, 0, 2) to sample("evidence").apply { putArray("items") }.put("total", 0),
    )

    fun bytes(node: JsonNode): ByteArray = mapper.writeValueAsBytes(node)

    fun error(code: String, retryable: Boolean, message: String = GENERIC, trace: String = TRACE) =
        """{"code":"$code","message":"$message","traceId":"$trace","retryable":$retryable}"""
}
