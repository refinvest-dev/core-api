package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.env.Environment

/** The public route of each operation, the setting that selects it and the controller that serves it. */
enum class AnalysisProxyRoute(
    val operation: AnalysisOperation, val flag: String, val method: String, val path: String, val controller: Class<*>,
) {
    ADMIT(AnalysisOperation.ADMIT, "analysis-admit-proxy", "POST",
        "/ledger-revisions/{ledgerRevisionId}/analyses", AnalysisAdmitProxyController::class.java),
    RUN_READ(AnalysisOperation.RUN_READ, "analysis-run-read-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}", AnalysisRunReadProxyController::class.java),
    RUNS_LIST(AnalysisOperation.RUNS_LIST, "analysis-runs-list-proxy", "GET",
        "/trading-books/{tradingBookId}/analysis-runs", AnalysisRunsListProxyController::class.java),
    REVIEW_READ(AnalysisOperation.REVIEW_READ, "analysis-review-read-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}/review", AnalysisReviewReadProxyController::class.java),
    METRIC_READ(AnalysisOperation.METRIC_READ, "analysis-metric-read-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}/metrics/{metricId}", AnalysisMetricReadProxyController::class.java),
    METRIC_PAIRS_LIST(AnalysisOperation.METRIC_PAIRS_LIST, "analysis-metric-pairs-list-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}/metrics/{metricId}/pairs", AnalysisMetricPairsListProxyController::class.java),
    REVIEW_UNITS_LIST(AnalysisOperation.REVIEW_UNITS_LIST, "analysis-review-units-list-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}/review-units", AnalysisReviewUnitsListProxyController::class.java),
    REVIEW_UNIT_READ(AnalysisOperation.REVIEW_UNIT_READ, "analysis-review-unit-read-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}/review-units/{reviewUnitId}", AnalysisReviewUnitReadProxyController::class.java),
    REVIEW_UNIT_EVIDENCE_READ(AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ, "analysis-review-unit-evidence-read-proxy", "GET",
        "/trading-analysis-runs/{analysisRunId}/review-units/{reviewUnitId}/evidence",
        AnalysisReviewUnitEvidenceReadProxyController::class.java);

    private val pattern = Regex(path.replace(Regex("\\{[A-Za-z]+}"), "([^/]+)"))

    /** The IDs of the path as the browser wrote them, or null when the path is spelled differently. */
    internal fun ids(request: HttpServletRequest): List<String>? =
        pattern.matchEntire(request.requestURI.removePrefix(request.contextPath))?.groupValues?.drop(1)

    fun matches(request: HttpServletRequest): Boolean = request.method == method && ids(request) != null

    fun isSelected(environment: Environment): Boolean =
        environment.getProperty("trading-review.$flag.enabled").equals("true", ignoreCase = true)
}
