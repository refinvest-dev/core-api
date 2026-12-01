package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importcreate.ImportCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class ImportCreateResponseDecoderTest {
    private val decoder = ImportCreateResponseDecoder()
    private val trace = "d".repeat(32)
    private val sha = "a".repeat(64)
    private val timestamp = "2026-12-01T10:11:12.123456789Z"
    private val versionFields = "\"implementationDigest\":\"$sha\",\"versionSetHash\":\"$sha\""
    private val versions = """{"normalizer":{"sourceDialectVersionsByArtifactRole":{"TRADE_HISTORY":"v1","POSITION_HISTORY":"v1"},
        "adapterVersion":"v1","normalizerVersion":"v1","canonicalSchemaVersion":"v1",$versionFields},
        "reconstruction":{"instrumentTermsVersionByInstrument":{"BTCUSDT":"terms-v1"},"reconstructionPolicyVersion":"v1",
        "reconciliationVersion":"v1","reviewUnitSchemaVersion":"v1","evidenceSchemaVersion":"v1",$versionFields},
        "analytics":null,"versionSetHash":"$sha"}"""
    private val issue = """{"code":"FIXTURE","severity":"WARNING","artifactRole":"TRADE_HISTORY","sourceRowNumber":6,"field":"quantity"}"""
    private val quality = """{"qualityStatus":"ACCEPTABLE","rowCountsByArtifactRole":{"TRADE_HISTORY":10},"ignoredNonTradingRowCounts":{},
        "validationIssues":[$issue],"reconciliationStatusCounts":{},"capability":[],"excludedReasonCounts":{}}"""
    private val failure = """{"code":"FIXTURE","retryable":false,"userAction":"CHECK_FIXTURE","occurredAt":"$timestamp"}"""

    @Test
    fun `preserves bytes across current session states`() {
        for (state in listOf("RECEIVED", "VALIDATING", "ACCEPTED", "REJECTED", "PROCESSING_FAILED")) {
            val wire = session(state).toByteArray()
            val result = assertInstanceOf(ImportCreateResult.Relay::class.java, decoder.decode(201, wire, trace, 31) { false })
            assertArrayEquals(wire, result.body)
        }
    }

    @Test
    fun `validates replay artifact metadata and rejects leaked fields`() {
        val coverage = """{"earliestObservedAt":null,"latestObservedAt":null,"rowCount":0,"sourceTimezone":"UTC",
            "timestampPrecision":"SECOND","coverageCompleteness":"NOT_PROVEN"}"""
        val artifact = """{"id":"41","importSessionId":"21","role":"POSITION_HISTORY","filename":null,"contentType":"text/csv",
            "byteSize":100,"sha256":"$sha","dialectCandidate":"fixture-v1","detectedDialect":null,"schemaFingerprint":null,
            "uploadStatus":"UPLOADED","retentionStatus":"DELETED","rawReparseAvailable":false,"coverage":$coverage,
            "rawExpiresAt":"$timestamp","uploadedAt":"$timestamp","deletedAt":"$timestamp"}"""
        val wire = session("VALIDATING").replace("\"artifacts\":[]", "\"artifacts\":[$artifact]")
        assertInstanceOf(ImportCreateResult.Relay::class.java, decoder.decode(201, wire.toByteArray(), trace, 31) { false })
        val leaked = wire.replace(coverage, coverage.dropLast(1) + ",\"objectKey\":\"private\"}")
        assertInstanceOf(ImportCreateResult.Failure::class.java, decoder.decode(201, leaked.toByteArray(), trace, 31) { false })
    }

    @Test
    fun `enforces the response byte budget and rejects malformed and private fields`() {
        val wire = session("ACCEPTED")
        val max = ImportCreateResponseDecoder.MAX_BYTES
        val atBound = (wire + " ".repeat(max - wire.toByteArray().size)).toByteArray()
        assertArrayEquals(atBound, assertInstanceOf(ImportCreateResult.Relay::class.java, decoder.decode(201, atBound, trace, 31) { false }).body)
        for (invalid in listOf(wire.replace("\"31\"", "\"32\""), wire + "{}", wire.replace(quality, "null"),
            wire.replace("\"analytics\":null", "\"analytics\":null,\"privateKey\":\"secret\""),
            wire.trimEnd().dropLast(1) + ",\"id\":\"21\"}", String(atBound) + " ")) {
            val result = assertInstanceOf(ImportCreateResult.Failure::class.java, decoder.decode(201, invalid.toByteArray(), trace, 31) { false })
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, result.kind)
        }
    }

    @Test
    fun `relays registered unknown commit but rejects internal auth errors and other traces`() {
        val wire = """{"code":"CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN","message":"ImportSession 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.","traceId":"$trace","retryable":true}""".toByteArray()
        assertArrayEquals(wire, assertInstanceOf(ImportCreateResult.Relay::class.java, decoder.decode(503, wire, trace, 31) { false }).body)
        assertInstanceOf(ImportCreateResult.Failure::class.java, decoder.decode(401, wire, trace, 31) { false })
        assertInstanceOf(ImportCreateResult.Failure::class.java, decoder.decode(503, wire, "f".repeat(32), 31) { false })
    }

    private fun session(state: String): String {
        val accepted = state == "ACCEPTED"
        val rejected = state == "REJECTED" || state == "PROCESSING_FAILED"
        val nullableTime = if (accepted || rejected) "\"$timestamp\"" else "null"
        return """{ "id":"21","tradingBookId":"31","sourceTimezone":"Asia/Seoul","reviewTimezone":"UTC",
            "declaredPositionMode":"ONE_WAY","status":"$state","artifacts":[],"dataPolicyVersion":"policy-v1",
            "retentionPolicy":"retention-v1","maskingPolicyVersion":"masking-v1","evidenceRetention":"BOOK_LIFECYCLE",
            "deletionPolicyVersion":"deletion-v1","versions":$versions,"createdAt":"$timestamp","validationStartedAt":null,
            "uploadedArtifactRoles":[],"missingArtifactRoles":["POSITION_HISTORY","TRADE_HISTORY"],"canValidate":false,
            "failure":${if (rejected) failure else "null"},"completedAt":$nullableTime,"qualitySummary":${if (accepted) quality else "null"},
            "createdLedgerRevisionId":${if (accepted) "\"1a5df506-27c3-46a9-bfa0-ccf1f8b25a81\"" else "null"}}
        """.trimIndent()
    }
}
