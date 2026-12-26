package com.refinvest.core.tradingreview.adapter.reviewapi.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest

// The public response schemas of the analysis operations. Fields ADR-106 says are not sent are not accepted either.
internal object AnalysisShapes {
    private const val REENTRY = "ENTRY_WITHIN_WINDOW_AFTER_LOSS"
    private const val EXPOSURE = "INITIAL_EXPOSURE_CHANGE_AFTER_LOSS"
    private const val HOLDING = "WIN_LOSS_HOLDING_DURATION_DIFFERENCE"
    private const val MEMBERSHIP_PREVIEW = 20L

    /** What a success of [request] looks like. It names the resource that was asked for. */
    fun response(request: AnalysisRequest): JsonShape = when (request) {
        is AnalysisRequest.Admit -> analysisRun { require(it["ledgerRevisionId"] == request.ledgerRevisionId) }
        is AnalysisRequest.RunRead -> analysisRun { require(it["id"] == request.analysisRunId) }
        is AnalysisRequest.RunsList -> page(analysisRun { require(it["tradingBookId"] == request.tradingBookId.toString()) }, request.page, request.size)
        is AnalysisRequest.ReviewRead -> review(request.analysisRunId)
        is AnalysisRequest.MetricRead -> metric(request.analysisRunId, request.metricId)
        is AnalysisRequest.MetricPairsList -> page(pair, request.page, request.size)
        is AnalysisRequest.ReviewUnitsList -> page(unit(request.analysisRunId), request.page, request.size)
        is AnalysisRequest.ReviewUnitRead -> unit(request.analysisRunId, request.reviewUnitId)
    }

    private val sha256 = text(Regex("[a-f0-9]{64}"))
    private val version = text { it.length in 1..200 }
    private val id = text(Regex("[1-9][0-9]{0,18}"))
    private val count = integer(0..Long.MAX_VALUE)
    private val minimum = integer(1..Long.MAX_VALUE)
    private val decimal = text(Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?"))
    private val counts = entriesOf(count)
    private val excludedFunding = oneOf("EXCLUDED")
    private val netTradingPnl = oneOf("NET_TRADING_PNL")
    private val quality = oneOf("PENDING", "ACCEPTABLE", "ACCEPTABLE_WITH_EXCLUSIONS", "REJECTED")
    private val capability = oneOf(
        "CLOSED_OUTCOME", "INITIAL_EXPOSURE", "MAX_EXPOSURE", "POSITION_INCREASES", "FEES", "FUNDING_PAYMENTS", "MARKET_PRICE_PATH",
        "VENUE_REPORTED_PNL", "POSITION_MODE_USER_DECLARED", "POSITION_MODE_OBSERVED_COMPATIBLE", "VENUE_POSITION_SUMMARY",
        "EXECUTION_ORIGIN_KNOWN", "STABLE_EPISODE_TIME",
    )
    private val artifactRole = oneOf("TRADE_HISTORY", "POSITION_HISTORY")

    private val rational = objectOf(mapOf(
        "numerator" to text(Regex("-?(0|[1-9][0-9]*)")), "denominator" to text(Regex("[1-9][0-9]*")),
    ))
    private val distribution = objectOf(mapOf(
        "count" to count, "minimum" to nullable(rational), "p25" to nullable(rational), "median" to nullable(rational),
        "p75" to nullable(rational), "maximum" to nullable(rational), "mean" to nullable(rational),
    ))
    private val money = objectOf(mapOf("amount" to decimal, "currency" to text { it.length in 1..32 }, "sourceScale" to count))
    private val quantity = objectOf(mapOf("value" to decimal, "sourceScale" to count))

    private val period = objectOf(mapOf("startInclusive" to dateTime, "endExclusive" to dateTime))
    private val config = objectOf(mapOf(
        "schemaVersion" to integer(1L..1L),
        "analysisPeriod" to period,
        "reviewTimezone" to text,
        "timezoneDatabaseVersion" to version,
        "outcomeBasis" to netTradingPnl,
        "fundingTreatment" to excludedFunding,
        "eligibleReviewUnitPolicy" to oneOf("COMPLETE_AND_RECONCILED_ONLY"),
        "reversalTreatment" to oneOf("SEPARATE"),
        "reentryWindow" to oneOf("PT30M"),
        "baselinePolicy" to oneOf("PRIOR_PERIOD_SAME_INSTRUMENT_DIRECTION"),
        "metricMinimums" to objectOf(mapOf(
            "reentryEligibleLosses" to minimum, "exposurePairs" to minimum, "priorBaselineEpisodes" to minimum,
            "holdingWins" to minimum, "holdingLosses" to minimum,
        )),
        "findingMinimums" to objectOf(mapOf(
            "reentryEligibleLosses" to minimum, "exposurePairs" to minimum, "holdingWins" to minimum, "holdingLosses" to minimum,
        )),
    ))
    private val versionSet = objectOf(mapOf(
        "metricDefinitionVersionsByMetricId" to objectOf(mapOf(REENTRY to version, EXPOSURE to version, HOLDING to version)),
        "findingRuleSetVersion" to version,
        "analysisConfigVersion" to version,
        "evidenceSchemaVersion" to version,
        "implementationDigest" to text,
        "versionSetHash" to sha256,
    ))

    // The public enumeration of failure codes grows in Context, so only the form of a code is checked here.
    private val failure = objectOf(
        mapOf("code" to text(Regex("[A-Z][A-Z0-9_]{0,63}")), "message" to text, "retryable" to boolean),
        mapOf("details" to listOfShape(objectOf(
            mapOf("field" to text, "reason" to text), mapOf("rowNumber" to minimum, "artifactRole" to artifactRole),
        ))),
    )

    private fun analysisRun(matches: (Map<String, Any?>) -> Unit) = objectOf(
        mapOf(
            "id" to id, "tradingBookId" to id, "ledgerRevisionId" to text,
            "status" to oneOf("PENDING", "RUNNING", "COMPLETED", "FAILED"),
            "progressStage" to oneOf("QUEUED", "DISPATCHING", "RECONSTRUCTING_REVIEW_UNITS", "CALCULATING_METRICS",
                "BUILDING_EVIDENCE", "PERSISTING_RESULT", "TERMINAL"),
            "analyticsVersionSet" to versionSet, "analysisConfig" to config, "analysisConfigHash" to sha256,
            "qualityStatus" to quality, "createdAt" to dateTime, "updatedAt" to dateTime,
        ),
        mapOf(
            "startedAt" to nullable(dateTime), "resultId" to id, "resultHash" to sha256, "evidenceHash" to sha256,
            "completedAt" to dateTime, "failure" to failure,
        ),
    ) { values ->
        val outcome = when (values["status"]) {
            "COMPLETED" -> setOf("resultId", "resultHash", "evidenceHash", "completedAt")
            "FAILED" -> setOf("completedAt", "failure")
            else -> emptySet()
        }
        require(values.keys.intersect(outcomeFields) == outcome)
        matches(values)
    }

    private val outcomeFields = setOf("resultId", "resultHash", "evidenceHash", "completedAt", "failure")

    private val reentryValues = objectOf(mapOf(
        "eligibleLossCount" to count, "lossWithEntryCount" to count, "relatedEntryCount" to count, "sameSymbolCount" to count,
        "differentSymbolCount" to count, "sameInstrumentRelatedEntryCount" to count, "differentInstrumentRelatedEntryCount" to count,
        "entryWithinWindowRate" to nullable(rational), "elapsedTimeDistribution" to nullable(distribution),
    ))
    private val exposureValues = objectOf(mapOf(
        "pairCount" to count, "increasedCount" to count, "equalCount" to count, "decreasedCount" to count,
        "medianNextEntryVsLossEpisodeRatio" to nullable(rational), "ratioDistribution" to nullable(distribution),
        "percentageDeltaDistribution" to nullable(distribution),
        "absoluteDeltaByCurrency" to listOfShape(objectOf(mapOf("currency" to text, "distribution" to distribution))),
    ))
    private val holdingValues = objectOf(mapOf(
        "winCount" to count, "lossCount" to count, "breakevenCount" to count, "unavailableCount" to count,
        "winDistribution" to nullable(distribution), "lossDistribution" to nullable(distribution),
        "medianDifferenceMicroseconds" to nullable(rational), "medianRatio" to nullable(rational), "medianRatioReason" to nullable(text),
    ))
    private val memberships = objectOf(mapOf(
        "items" to listOfShape(objectOf(
            mapOf("reviewUnitId" to text, "role" to oneOf("SUBJECT", "COMPARISON", "EXCLUDED", "RELATION_CANDIDATE", "RELATED_ENTRY",
                "PRIOR_BASELINE", "SELECTION_BOUNDARY")),
            mapOf("exclusionReason" to nullable(text)),
        ) { require(it["exclusionReason"] == null || it["role"] == "EXCLUDED") }),
        "total" to count,
    )) { require((it["items"] as Int).toLong() == minOf(it["total"] as Long, MEMBERSHIP_PREVIEW)) }

    // An unknown Metric has no success response.
    private fun metric(run: String, metric: String): JsonShape = objectOf(mapOf(
        "id" to oneOf(metric), "analysisRunId" to oneOf(run), "definitionId" to oneOf(metric), "definitionVersion" to version,
        "status" to oneOf("AVAILABLE", "INSUFFICIENT_SAMPLE", "MISSING_CAPABILITY", "NOT_APPLICABLE"),
        "findingEligibility" to oneOf("ELIGIBLE", "INELIGIBLE_SAMPLE", "INELIGIBLE_METRIC_STATUS"),
        "analysisPeriod" to period, "populationCount" to count, "eligibleCount" to count, "excludedCount" to count,
        "excludedReasonCounts" to counts, "requiredCapabilities" to listOfShape(capability, unique = true),
        "capabilitySnapshot" to listOfShape(capability),
        "values" to when (metric) {
            REENTRY -> reentryValues
            EXPOSURE -> exposureValues
            HOLDING -> holdingValues
            else -> error("Unknown Metric")
        },
        "memberships" to memberships, "fundingTreatment" to excludedFunding, "outcomeBasis" to netTradingPnl, "resultHash" to sha256,
    ))

    private val qualitySummary = objectOf(mapOf(
        "qualityStatus" to quality, "rowCountsByArtifactRole" to counts, "ignoredNonTradingRowCounts" to counts,
        "validationIssues" to listOfShape(objectOf(
            mapOf("code" to text, "severity" to oneOf("WARNING", "ERROR"), "artifactRole" to artifactRole),
            mapOf("sourceRowNumber" to nullable(minimum), "field" to nullable(text)),
        )),
        "reconciliationStatusCounts" to counts, "capability" to listOfShape(capability, unique = true), "excludedReasonCounts" to counts,
    ))
    private val metricId = oneOf(REENTRY, EXPOSURE, HOLDING)
    private val finding = objectOf(mapOf(
        "id" to text, "definitionId" to metricId, "definitionVersion" to version, "observation" to text,
        "metricIds" to listOfShape(text, 1..Int.MAX_VALUE), "supportingReviewUnitIds" to listOfShape(text),
        "comparisonReviewUnitIds" to listOfShape(text), "sampleAssessment" to oneOf("INSUFFICIENT", "LIMITED", "DESCRIPTIVE"),
        "rankReason" to text,
    ))

    // The three Metrics come in ascending order. A Run this service relays has no lineage until reprocessing is adopted.
    private fun review(run: String) = objectOf(mapOf(
        "analysisRunId" to oneOf(run), "ledgerRevisionId" to text, "resultHash" to sha256, "evidenceHash" to sha256,
        "analysisPeriod" to period, "qualitySummary" to qualitySummary, "capabilitySnapshot" to listOfShape(capability),
        "metrics" to tupleOf(listOf(metric(run, REENTRY), metric(run, EXPOSURE), metric(run, HOLDING))),
        "findings" to listOfShape(finding), "analyticsVersionSet" to versionSet, "analysisConfig" to config, "analysisConfigHash" to sha256,
        "fundingTreatment" to excludedFunding, "outcomeBasis" to netTradingPnl, "createdAt" to dateTime,
    ), mapOf("lineage" to alwaysNull))

    private val pair = objectOf(mapOf(
        "lossId" to text, "entryId" to text, "currency" to text, "lossNotional" to decimal, "entryNotional" to decimal,
        "absoluteDelta" to decimal, "ratio" to rational, "percentageDelta" to rational, "sameInstrument" to boolean,
        "sameDirection" to boolean, "baselineEpisodeCount" to count, "baselineMedian" to nullable(rational),
        "baselineRatio" to nullable(rational), "baselineDelta" to nullable(rational), "baselineReason" to nullable(text),
    ))

    private fun unit(run: String, id: String? = null) = objectOf(
        mapOf(
            "id" to if (id == null) text else oneOf(id), "analysisRunId" to oneOf(run), "type" to oneOf("FUTURES_POSITION_EPISODE"),
            "instrumentIds" to listOfShape(text, 1..Int.MAX_VALUE), "direction" to oneOf("LONG", "SHORT"),
            "outcome" to objectOf(
                mapOf("classification" to oneOf("LOSS", "BREAKEVEN", "WIN", "UNAVAILABLE"), "fundingTreatment" to excludedFunding),
                mapOf("netTradingPnl" to nullable(money)),
            ),
            "reconstructionStatus" to oneOf("COMPLETE", "LEFT_CENSORED", "RIGHT_CENSORED", "INCONSISTENT", "UNSUPPORTED"),
            "reconciliationStatus" to oneOf("EXACT", "WITHIN_ROUNDING_TOLERANCE", "AMBIGUOUS", "INCOMPLETE_TRADES", "SUMMARY_MISMATCH",
                "UNSUPPORTED_OVERLAP"),
            "capability" to listOfShape(capability), "dataQuality" to listOfShape(text),
        ),
        mapOf(
            "openedAt" to nullable(dateTime), "closedAt" to nullable(dateTime), "initialQuantity" to nullable(quantity),
            "initialNotional" to nullable(money),
        ),
    )

    // A page is the one that was asked for and holds every item its total leaves for it.
    private fun page(item: JsonShape, page: Int, size: Int) = objectOf(mapOf(
        "items" to listOfShape(item, 0..size), "page" to integer(page.toLong()..page.toLong()), "size" to integer(size.toLong()..size.toLong()),
        "total" to count,
    )) {
        val left = (it["total"] as Long - page.toLong() * size).coerceAtLeast(0)
        require((it["items"] as Int).toLong() == minOf(left, size.toLong()))
    }
}
