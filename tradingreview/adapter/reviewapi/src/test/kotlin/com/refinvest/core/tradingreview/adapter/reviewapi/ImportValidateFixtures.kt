package com.refinvest.core.tradingreview.adapter.reviewapi

// Session shapes a validate replay can legitimately return (ADR-099: the current Session, possibly already terminal).
internal object ImportValidateFixtures {
    val TRACE = "d".repeat(32)
    private val sha = "a".repeat(64)
    private const val TIME = "2026-12-01T10:11:12.123456789Z"
    private val versionFields = "\"implementationDigest\":\"$sha\",\"versionSetHash\":\"$sha\""
    val versions = """{"normalizer":{"sourceDialectVersionsByArtifactRole":{"TRADE_HISTORY":"v1","POSITION_HISTORY":"v1"},
        "adapterVersion":"v1","normalizerVersion":"v1","canonicalSchemaVersion":"v1",$versionFields},
        "reconstruction":{"instrumentTermsVersionByInstrument":{"BTCUSDT":"terms-v1"},"reconstructionPolicyVersion":"v1",
        "reconciliationVersion":"v1","reviewUnitSchemaVersion":"v1","evidenceSchemaVersion":"v1",$versionFields},
        "analytics":null,"versionSetHash":"$sha"}"""
    private val coverage = """{"earliestObservedAt":"$TIME","latestObservedAt":"$TIME","rowCount":12,"sourceTimezone":"UTC",
        "timestampPrecision":"SECOND","coverageCompleteness":"NOT_PROVEN"}"""
    private val issue = """{"code":"FIXTURE","severity":"WARNING","artifactRole":"TRADE_HISTORY","sourceRowNumber":6,"field":"quantity"}"""
    private val quality = """{"qualityStatus":"ACCEPTABLE_WITH_EXCLUSIONS","rowCountsByArtifactRole":{"TRADE_HISTORY":10,"POSITION_HISTORY":2},
        "ignoredNonTradingRowCounts":{},"validationIssues":[$issue],"reconciliationStatusCounts":{},"capability":["BASIC"],"excludedReasonCounts":{}}"""
    private val failure = """{"code":"SOURCE_FORMAT_REJECTED","retryable":false,"userAction":"REUPLOAD","occurredAt":"$TIME"}"""

    private fun artifact(id: Int, role: String, retention: String = "ACTIVE", session: String) =
        """{"id":"$id","importSessionId":"$session","role":"$role","filename":"fixture.csv","contentType":"text/csv","byteSize":100,
        "sha256":"$sha","dialectCandidate":"AUTO","detectedDialect":"fixture-v1","schemaFingerprint":"fp","uploadStatus":"UPLOADED",
        "retentionStatus":"$retention","rawReparseAvailable":${retention == "ACTIVE"},"coverage":$coverage,"rawExpiresAt":"$TIME",
        "uploadedAt":"$TIME","deletedAt":${if (retention == "DELETED") "\"$TIME\"" else "null"}}"""

    /** Both roles uploaded. [rawDeleted] models a replay after a Raw-only deletion (retention DELETED, role no longer uploaded). */
    fun session(state: String, id: String = "21", book: String = "31", rawDeleted: Boolean = false): String {
        val accepted = state == "ACCEPTED"
        val rejected = state == "REJECTED" || state == "PROCESSING_FAILED"
        val started = if (state == "RECEIVED") "null" else "\"$TIME\""
        val finished = if (accepted || rejected) "\"$TIME\"" else "null"
        val artifacts = listOf(artifact(41, "TRADE_HISTORY", session = id),
            artifact(42, "POSITION_HISTORY", if (rawDeleted) "DELETED" else "ACTIVE", id)).joinToString(",")
        val uploaded = if (rawDeleted) """["TRADE_HISTORY"]""" else """["POSITION_HISTORY","TRADE_HISTORY"]"""
        val missing = if (rawDeleted) """["POSITION_HISTORY"]""" else "[]"
        return """{"id":"$id","tradingBookId":"$book","sourceTimezone":"Asia/Seoul","reviewTimezone":"UTC","declaredPositionMode":"ONE_WAY",
            "status":"$state","artifacts":[$artifacts],"dataPolicyVersion":"policy-v1","retentionPolicy":"retention-v1",
            "maskingPolicyVersion":"masking-v1","evidenceRetention":"BOOK_LIFECYCLE","deletionPolicyVersion":"deletion-v1",
            "versions":$versions,"createdAt":"$TIME","validationStartedAt":$started,"uploadedArtifactRoles":$uploaded,
            "missingArtifactRoles":$missing,"canValidate":false,"failure":${if (rejected) failure else "null"},"completedAt":$finished,
            "qualitySummary":${if (accepted) quality else "null"},
            "createdLedgerRevisionId":${if (accepted) "\"1a5df506-27c3-46a9-bfa0-ccf1f8b25a81\"" else "null"}}"""
    }

    fun error(code: String, retryable: Boolean, message: String = "요청을 처리할 수 없습니다.", trace: String = TRACE) =
        """{"code":"$code","message":"$message","traceId":"$trace","retryable":$retryable}"""

    const val UNKNOWN_MESSAGE = "검증 접수 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요."
}
