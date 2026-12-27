package com.refinvest.core.tradingreview.port.common.analysis

/**
 * One request of an analysis operation. Core checks only that a value can be sent as it was received; whether an ID names
 * a resource is decided by Go. The constructors throw [IllegalArgumentException] for a value that cannot be relayed.
 */
sealed interface AnalysisRequest {
    val operation: AnalysisOperation

    class Admit(val ledgerRevisionId: String, val body: ByteArray, val idempotencyKey: String) : AnalysisRequest {
        override val operation = AnalysisOperation.ADMIT

        init {
            requireSegment(ledgerRevisionId)
            require(body.size in 2..MAX_BODY_BYTES && keyPattern.matches(idempotencyKey))
        }

        override fun toString() = "AnalysisRequest.Admit(redacted)"
    }

    class RunRead(val analysisRunId: String) : AnalysisRequest {
        override val operation = AnalysisOperation.RUN_READ

        init { requireSegment(analysisRunId) }
    }

    class RunsList(val tradingBookId: Long, val page: Int, val size: Int) : AnalysisRequest {
        override val operation = AnalysisOperation.RUNS_LIST

        init {
            require(tradingBookId > 0)
            requirePage(page, size)
        }
    }

    class ReviewRead(val analysisRunId: String) : AnalysisRequest {
        override val operation = AnalysisOperation.REVIEW_READ

        init { requireSegment(analysisRunId) }
    }

    class MetricRead(val analysisRunId: String, val metricId: String) : AnalysisRequest {
        override val operation = AnalysisOperation.METRIC_READ

        init {
            requireSegment(analysisRunId)
            requireSegment(metricId)
        }
    }

    class MetricPairsList(val analysisRunId: String, val metricId: String, val page: Int, val size: Int) : AnalysisRequest {
        override val operation = AnalysisOperation.METRIC_PAIRS_LIST

        init {
            requireSegment(analysisRunId)
            requireSegment(metricId)
            requirePage(page, size)
        }
    }

    class ReviewUnitsList(
        val analysisRunId: String, val page: Int, val size: Int, val metricId: String?, val membershipRole: String?,
    ) : AnalysisRequest {
        override val operation = AnalysisOperation.REVIEW_UNITS_LIST

        init {
            requireSegment(analysisRunId)
            requirePage(page, size)
            // Both filters are enumerations. Any other text names none of their values.
            require(listOfNotNull(metricId, membershipRole).all(filterPattern::matches))
        }
    }

    /** [reviewUnitId] is an opaque text of Compute, decoded from the path. */
    class ReviewUnitRead(val analysisRunId: String, val reviewUnitId: String) : AnalysisRequest {
        override val operation = AnalysisOperation.REVIEW_UNIT_READ

        init {
            requireSegment(analysisRunId)
            requireUnitId(reviewUnitId)
        }
    }

    /** [size] counts the allocations of the unit; the evidence of one is never split between pages (ADR-108). */
    class ReviewUnitEvidenceRead(val analysisRunId: String, val reviewUnitId: String, val page: Int, val size: Int) : AnalysisRequest {
        override val operation = AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ

        init {
            requireSegment(analysisRunId)
            requireUnitId(reviewUnitId)
            requirePage(page, size)
        }
    }

    companion object {
        /** Go reads at most 16 KiB: one analysisConfig and at most one analyticsVersionSet. */
        const val MAX_BODY_BYTES = 16 * 1024
        private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
        private val filterPattern = Regex("[A-Z][A-Z0-9_]{0,63}")

        // The characters a path segment carries without an escape (RFC 3986 pchar).
        private val segmentPattern = Regex("[A-Za-z0-9._~!$&'()*+,=:@-]+")
        private val dots = setOf(".", "..")

        private fun requireSegment(value: String) = require(segmentPattern.matches(value) && value !in dots)

        private fun requireUnitId(value: String) =
            require(value.isNotEmpty() && value !in dots && value.none(Char::isISOControl))

        private fun requirePage(page: Int, size: Int) = require(page >= 0 && size in 1..100)
    }
}
