package com.refinvest.core.tradingreview.adapter.reviewapi

import java.nio.ByteBuffer
import java.time.OffsetDateTime
import java.util.UUID
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal class ImportSessionProjectionValidator {
    fun validate(body: ByteArray, cancelled: () -> Boolean, matches: (String, String) -> Boolean) {
        require(body.size in 1..MAX_BYTES && !cancelled())
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        validateSession(json.readTree(text), matches)
        require(!cancelled())
    }

    fun validateArtifact(body: ByteArray, session: String, cancelled: () -> Boolean) {
        require(body.isNotEmpty() && !cancelled())
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        artifact(json.readTree(text), session)
        require(!cancelled())
    }

    internal fun validateSession(session: JsonNode, matches: (String, String) -> Boolean) {
        exact(session, sessionFields)
        val sessionId = id(session["id"])
        require(matches(sessionId, id(session["tradingBookId"])))
        sessionText.forEach { value(session[it]) }
        require(session["declaredPositionMode"].asString() == "ONE_WAY" && session["evidenceRetention"].asString() == "BOOK_LIFECYCLE")
        versions(session["versions"])
        date(session["createdAt"])
        nullable(session["validationStartedAt"], ::date)
        require(session["canValidate"].isBoolean)

        val uploaded = roles(session["uploadedArtifactRoles"])
        val missing = roles(session["missingArtifactRoles"])
        require(uploaded.intersect(missing).isEmpty() && uploaded + missing == artifactRoles)
        val artifacts = session["artifacts"]
        require(artifacts.isArray && artifacts.size() <= 2)
        val artifactSet = artifacts.values().map { artifact(it, sessionId) }
        require(artifactSet.map { it.first }.toSet().size == artifacts.size() &&
            artifactSet.filter { it.second }.map { it.first }.toSet() == uploaded)

        val state = value(session["status"])
        require(session["canValidate"].asBoolean() == (state == "RECEIVED" && missing.isEmpty()))
        val failure = session["failure"]
        val completed = session["completedAt"]
        val revision = session["createdLedgerRevisionId"]
        val quality = session["qualitySummary"]
        when (state) {
            "RECEIVED", "VALIDATING" -> require(failure.isNull && completed.isNull && revision.isNull && quality.isNull)
            "ACCEPTED" -> {
                require(failure.isNull)
                date(completed)
                val raw = value(revision)
                require(UUID.fromString(raw).toString() == raw)
                qualitySummary(quality)
            }
            "REJECTED", "PROCESSING_FAILED" -> {
                require(revision.isNull && quality.isNull)
                date(completed)
                exact(failure, setOf("code", "retryable", "userAction", "occurredAt"))
                value(failure["code"])
                value(failure["userAction"])
                require(failure["retryable"].isBoolean)
                date(failure["occurredAt"])
            }
            else -> error("Unexpected Import state")
        }
    }

    private fun versions(node: JsonNode) {
        require(node.isObject && node.propertyNames().toSet() in setOf(versionFields, versionFields + "analytics"))
        require(digest.matches(value(node["versionSetHash"])))

        val normalizer = node["normalizer"]
        versionGroup(normalizer, normalizerFields, "sourceDialectVersionsByArtifactRole")
        exact(normalizer["sourceDialectVersionsByArtifactRole"], artifactRoles)
        versionGroup(node["reconstruction"], reconstructionFields, "instrumentTermsVersionByInstrument", allowEmpty = true)
        node["analytics"]?.let { if (!it.isNull) versionGroup(it, analyticsFields, "metricDefinitionVersionsByMetricId") }
    }

    private fun versionGroup(node: JsonNode, fields: Set<String>, versions: String, allowEmpty: Boolean = false) {
        exact(node, fields + setOf(versions, "implementationDigest", "versionSetHash"))
        fields.forEach { value(node[it]) }
        require(digest.matches(value(node["versionSetHash"])))
        value(node["implementationDigest"])
        val mapping = node[versions]
        require(mapping.isObject && (allowEmpty || mapping.size() > 0))
        mapping.values().forEach(::value)
    }

    private fun artifact(node: JsonNode, session: String): Pair<String, Boolean> {
        exact(node, artifactFields)
        id(node["id"])
        require(id(node["importSessionId"]) == session)
        val role = value(node["role"])
        require(role in artifactRoles && value(node["uploadStatus"]) == "UPLOADED")
        val retention = value(node["retentionStatus"])
        require(retention in setOf("ACTIVE", "RETENTION_SCHEDULED", "DELETION_PENDING", "DELETED", "DELETION_FAILED"))
        require(node["rawReparseAvailable"].isBoolean &&
            (!node["rawReparseAvailable"].asBoolean() || retention == "ACTIVE"))
        require(node["byteSize"].isIntegralNumber && node["byteSize"].canConvertToLong() && node["byteSize"].asLong() in 1..52428800)
        require(digest.matches(value(node["sha256"])) && value(node["contentType"]) in setOf("text/csv", "application/vnd.ms-excel"))
        value(node["dialectCandidate"])
        for (field in listOf("filename", "detectedDialect", "schemaFingerprint")) nullable(node[field], ::value)
        nullable(node["coverage"], ::coverage)
        date(node["rawExpiresAt"])
        date(node["uploadedAt"])
        nullable(node["deletedAt"], ::date)
        return role to (retention == "ACTIVE")
    }

    private fun coverage(node: JsonNode) {
        exact(node, coverageFields)
        nullable(node["earliestObservedAt"], ::date)
        nullable(node["latestObservedAt"], ::date)
        value(node["sourceTimezone"])
        require(node["rowCount"].isIntegralNumber && node["rowCount"].canConvertToLong() && node["rowCount"].asLong() >= 0 &&
            value(node["timestampPrecision"]) == "SECOND" && value(node["coverageCompleteness"]) == "NOT_PROVEN")
    }

    private fun qualitySummary(node: JsonNode) {
        exact(node, countFields + setOf("qualityStatus", "validationIssues", "capability"))
        require(value(node["qualityStatus"]) in setOf("PENDING", "ACCEPTABLE", "ACCEPTABLE_WITH_EXCLUSIONS", "REJECTED"))
        countFields.forEach { key ->
            require(node[key].isObject && node[key].values().all { it.isIntegralNumber && it.canConvertToLong() && it.asLong() >= 0 })
        }
        require(node["capability"].isArray && node["validationIssues"].isArray)
        node["capability"].values().forEach(::value)
        node["validationIssues"].values().forEach { issue ->
            require(issue.isObject && issue.propertyNames().containsAll(issueRequired) &&
                issue.propertyNames().all { it in issueRequired || it in setOf("field", "sourceRowNumber") })
            value(issue["code"])
            require(value(issue["severity"]) in setOf("WARNING", "ERROR") && value(issue["artifactRole"]) in artifactRoles)
            issue["field"]?.let { nullable(it, ::value) }
            issue["sourceRowNumber"]?.let { require(it.isNull || it.isIntegralNumber && it.canConvertToLong() && it.asLong() > 0) }
        }
    }

    private fun exact(node: JsonNode, fields: Set<String>) {
        require(node.isObject && node.propertyNames().toSet() == fields)
    }

    private fun roles(node: JsonNode): Set<String> {
        require(node.isArray && node.size() <= 2)
        val roles = node.values().map(::value).toSet()
        require(roles.size == node.size() && artifactRoles.containsAll(roles))
        return roles
    }

    private fun id(node: JsonNode): String = value(node).also {
        val number = it.toLongOrNull()
        require(number != null && number > 0 && number.toString() == it)
    }

    private fun date(node: JsonNode) = OffsetDateTime.parse(value(node)).also { require(it.year in 1..9999) }

    private fun value(node: JsonNode): String {
        require(node.isString)
        return node.asString().also { require(it.isNotEmpty() && '\u0000' !in it && Charsets.UTF_8.newEncoder().canEncode(it)) }
    }

    private fun nullable(node: JsonNode, validate: (JsonNode) -> Any) {
        if (!node.isNull) validate(node)
    }

    companion object {
        // Go bounds stored quality to 1 MiB and the persisted public pin to 32 KiB.
        const val MAX_BYTES = 2 * 1024 * 1024
        private val json = JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxNameLength(256)
                .maxStringLength(MAX_BYTES).maxTokenCount(800_000).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()
        private val digest = Regex("[0-9a-f]{64}")
        private val artifactRoles = setOf("TRADE_HISTORY", "POSITION_HISTORY")
        private val sessionText = setOf("sourceTimezone", "reviewTimezone", "declaredPositionMode", "dataPolicyVersion",
            "retentionPolicy", "maskingPolicyVersion", "evidenceRetention", "deletionPolicyVersion")
        private val sessionFields = sessionText + setOf("id", "tradingBookId", "status", "artifacts", "versions", "createdAt",
            "validationStartedAt", "uploadedArtifactRoles", "missingArtifactRoles", "canValidate", "failure", "completedAt",
            "qualitySummary", "createdLedgerRevisionId")
        private val artifactFields = setOf("id", "importSessionId", "role", "filename", "contentType", "byteSize", "sha256",
            "dialectCandidate", "detectedDialect", "schemaFingerprint", "uploadStatus", "retentionStatus", "rawReparseAvailable",
            "coverage", "rawExpiresAt", "uploadedAt", "deletedAt")
        private val coverageFields = setOf("earliestObservedAt", "latestObservedAt", "rowCount", "sourceTimezone",
            "timestampPrecision", "coverageCompleteness")
        private val countFields = setOf("rowCountsByArtifactRole", "ignoredNonTradingRowCounts", "reconciliationStatusCounts", "excludedReasonCounts")
        private val versionFields = setOf("normalizer", "reconstruction", "versionSetHash")
        private val normalizerFields = setOf("adapterVersion", "normalizerVersion", "canonicalSchemaVersion")
        private val reconstructionFields = setOf("reconstructionPolicyVersion", "reconciliationVersion", "reviewUnitSchemaVersion", "evidenceSchemaVersion")
        private val analyticsFields = setOf("findingRuleSetVersion", "analysisConfigVersion", "evidenceSchemaVersion")
        private val issueRequired = setOf("code", "severity", "artifactRole")
    }
}
