package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.JsonShape
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.artifactRole
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.capability
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.count
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.id
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.minimum
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.qualitySummary
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.sha256
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes.version
import com.refinvest.core.tradingreview.adapter.reviewapi.alwaysNull
import com.refinvest.core.tradingreview.adapter.reviewapi.dateTime
import com.refinvest.core.tradingreview.adapter.reviewapi.entriesOf
import com.refinvest.core.tradingreview.adapter.reviewapi.listOfShape
import com.refinvest.core.tradingreview.adapter.reviewapi.objectOf
import com.refinvest.core.tradingreview.adapter.reviewapi.oneOf
import com.refinvest.core.tradingreview.adapter.reviewapi.text
import com.refinvest.core.tradingreview.adapter.reviewapi.tupleOf
import java.time.OffsetDateTime

// The public LedgerRevision (ADR-103). Fields the decision says are not sent are not accepted either.
internal object LedgerRevisionShapes {
    class Identity(val id: String, val bookId: String, val revisionNumber: Long)

    private val revisionId = text(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
    private val venue = oneOf("BINANCE")
    private val productFamily = oneOf("LINEAR_PERPETUAL")
    private val positionMode = oneOf("ONE_WAY")

    private val sourceArtifact = objectOf(mapOf("artifactId" to id, "role" to artifactRole, "sha256" to sha256)) { it["role"] }
    private val coverage = objectOf(mapOf("startInclusive" to dateTime, "endExclusive" to dateTime)) {
        fun instant(name: String) = OffsetDateTime.parse(it[name] as String).toInstant()
        require(instant("startInclusive") < instant("endExclusive"))
    }
    private val instrument = objectOf(
        mapOf(
            "instrumentId" to text, "venue" to venue, "venueSymbol" to text, "productFamily" to productFamily,
            "settlementAsset" to text, "instrumentTermsVersion" to version,
        ),
        mapOf("contractMultiplier" to text(Regex("(0|[1-9][0-9]*)(\\.[0-9]+)?"))),
    ) { it["instrumentId"] }
    private val normalizerVersionSet = objectOf(mapOf(
        "sourceDialectVersionsByArtifactRole" to objectOf(mapOf("TRADE_HISTORY" to version, "POSITION_HISTORY" to version)),
        "adapterVersion" to version, "normalizerVersion" to version, "canonicalSchemaVersion" to version,
        "implementationDigest" to text, "versionSetHash" to sha256,
    ))
    private val reconstructionVersionSet = objectOf(mapOf(
        "instrumentTermsVersionByInstrument" to entriesOf(version), "reconstructionPolicyVersion" to version,
        "reconciliationVersion" to version, "reviewUnitSchemaVersion" to version, "evidenceSchemaVersion" to version,
        "implementationDigest" to text, "versionSetHash" to sha256,
    ))

    /** Reads one Revision and returns its [Identity], for the check that it is the one that was asked for. */
    val revision: JsonShape = objectOf(
        mapOf(
            "id" to revisionId, "tradingBookId" to id, "revisionNumber" to minimum, "inputSetHash" to sha256,
            "hashSpecificationVersion" to oneOf("TRADING_INPUT_SET_HASH_V1"),
            "sourceArtifacts" to tupleOf(listOf(sourceArtifact, sourceArtifact)),
            "sourceTimezone" to text, "reviewTimezone" to text, "declaredPositionMode" to positionMode,
            "productDeclaration" to objectOf(mapOf(
                "venue" to venue, "productFamily" to productFamily, "positionMode" to positionMode, "settlementAsset" to oneOf("USDT"),
            )),
            "contentHash" to sha256, "sourceImportSessionIds" to listOfShape(id, 1..1), "coverage" to coverage,
            "coverageCompleteness" to oneOf("COMPLETE", "LEFT_CENSORED", "RIGHT_CENSORED", "BOTH_CENSORED", "INDETERMINATE"),
            "canonicalRecordCount" to count, "episodeCount" to count,
            "instrumentDescriptors" to listOfShape(instrument, unique = true),
            "normalizerVersionSet" to normalizerVersionSet, "reconstructionVersionSet" to reconstructionVersionSet,
            "reconciliationManifestHash" to sha256, "capability" to listOfShape(capability, unique = true),
            "qualitySummary" to qualitySummary,
            // No parent or lineage exists until reprocessing is adopted.
            "parentLedgerRevisionIds" to listOfShape(alwaysNull, 0..0), "createdAt" to dateTime, "publishedAt" to dateTime,
        ),
        mapOf("dataPolicyVersion" to version, "lineage" to alwaysNull),
    ) {
        require((it["sourceArtifacts"] as List<*>).distinct().size == 2)
        Identity(it["id"] as String, it["tradingBookId"] as String, it["revisionNumber"] as Long)
    }
}
