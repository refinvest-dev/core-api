package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.OffsetDateTime
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal class SubtreeDeleteResponseDecoder(private val subtree: DeletionSubtree) {
    private val framing = OwnerResponseFraming(
        subtreeCodes(subtree), subtree.outcomeCode, subtree.outcomeMessage,
        successStatus = 202, retryableCodes = subtree.retryableCodes,
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, targetId: Long, cancelled: () -> Boolean): SubtreeDeleteResult = try {
        if (status == 202) {
            require(body.size in 1..OwnerResponseFraming.MAX_BYTES && !cancelled())
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
            receipt(json.readTree(text), targetId)
            require(!cancelled())
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        SubtreeDeleteResult.Relay(status, body)
    } catch (_: Exception) {
        SubtreeDeleteResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    private fun receipt(node: JsonNode, targetId: Long) {
        fields(node, required, optional)
        val id = text(node["id"])
        require(id.toLongOrNull()?.let { it > 0 && it.toString() == id } == true)
        require(targetId > 0 && text(node["targetId"]) == targetId.toString() &&
            text(node["targetType"]) == subtree.targetType)
        val scope = text(node["requestedScope"])
        require(scope == subtree.scope || scope == subtree.legacyScope)

        val state = text(node["state"])
        require(state in states)
        val retryable = state !in setOf("COMPLETED", "FAILED")
        require(node["retryable"].isBoolean && node["retryable"].asBoolean() == retryable)
        for (field in purgeFields) require(text(node[field]) in purgeStatuses)
        if (subtree == DeletionSubtree.RAW_ARTIFACT) {
            // One source artifact has no primary or backup purge and therefore no backup due time.
            require(text(node["primaryPurgeStatus"]) == "NOT_APPLICABLE" && text(node["backupPurgeStatus"]) == "NOT_APPLICABLE")
            require(node["backupPurgeDueAt"]?.isNull != false)
        }
        for (field in requiredTimes) date(node[field])
        for (field in optionalTimes) node[field]?.takeUnless { it.isNull }?.let(::date)
        val completed = node["completedAt"]?.takeUnless { it.isNull }
        require((completed != null) == (state == "COMPLETED"))

        val count = node["affectedResources"]
        fields(count, countFields, setOf("snapshotStatus"))
        for (field in countFields) {
            val value = count[field]
            require(value.isIntegralNumber && value.canConvertToLong() && value.asLong() >= 0)
        }
        val snapshot = count["snapshotStatus"]?.let(::text)
        require(snapshot == null || snapshot in setOf("REQUEST_TIME_SNAPSHOT", "LEGACY_PARTIAL"))
        when (subtree) {
            DeletionSubtree.BOOK -> require(count["accounts"].asLong() == 0L && count["books"].asLong() == 1L)
            DeletionSubtree.ACCOUNT -> require(snapshot == "LEGACY_PARTIAL" ||
                snapshot == "REQUEST_TIME_SNAPSHOT" && count["accounts"].asLong() == 1L)
            // A preserved legacy or missing snapshot keeps its original counts; a new one is exactly one artifact.
            DeletionSubtree.RAW_ARTIFACT -> require(snapshot != "REQUEST_TIME_SNAPSHOT" ||
                count["artifacts"].asLong() == 1L && countFields.filter { it != "artifacts" }.all { count[it].asLong() == 0L })
            // One Session has at most its two source artifacts; preserved legacy counts are not rewritten.
            DeletionSubtree.IMPORT_SESSION -> require(snapshot != "REQUEST_TIME_SNAPSHOT" ||
                count["accounts"].asLong() == 0L && count["books"].asLong() == 0L &&
                count["importSessions"].asLong() == 1L && count["artifacts"].asLong() <= 2L)
        }

        val failure = node["failure"]?.takeUnless { it.isNull }
        require(state != "FAILED" || failure != null)
        require(state != "COMPLETED" || failure == null)
        if (failure != null) {
            fields(failure, setOf("code", "message", "retryable"), emptySet())
            val code = text(failure["code"])
            val message = if (code == "DELETION_PARTIALLY_COMPLETED") "일부 정리가 완료되지 않았습니다."
                else "삭제를 완료할 수 없습니다."
            require(code in failureCodes && text(failure["message"]) == message &&
                failure["retryable"].isBoolean && failure["retryable"].asBoolean() == retryable)
        }
    }

    private fun fields(node: JsonNode, required: Set<String>, optional: Set<String>) {
        require(node.isObject)
        val names = node.propertyNames().toSet()
        require(names.containsAll(required) && names.all { it in required || it in optional })
    }

    private fun text(node: JsonNode): String {
        require(node.isString)
        return node.asString()
    }

    private fun date(node: JsonNode) {
        val value = text(node)
        require(utcTime.matches(value) && OffsetDateTime.parse(value).year in 1..9999)
    }

    private companion object {
        fun subtreeCodes(subtree: DeletionSubtree): Map<Int, Set<String>> {
            val merged = codes.toMutableMap()
            merged[503] = merged.getValue(503) + subtree.outcomeCode
            for ((status, extra) in subtree.extraCodes) merged[status] = merged.getValue(status) + extra
            return merged
        }

        val utcTime = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z""")
        val states = setOf("REQUESTED", "CANCELLING_JOBS", "PURGING_PRIMARY", "PURGING_OBJECTS", "COMPLETED", "FAILED")
        val purgeStatuses = setOf("NOT_STARTED", "IN_PROGRESS", "COMPLETED", "FAILED", "NOT_APPLICABLE")
        val purgeFields = setOf("primaryPurgeStatus", "objectPurgeStatus", "computeRuntimePurgeStatus", "backupPurgeStatus")
        val requiredTimes = setOf("requestedAt", "revokedAt", "updatedAt")
        val optionalTimes = setOf("backupPurgeDueAt", "startedAt", "completedAt")
        val required = setOf("id", "targetId", "targetType", "requestedScope", "state", "affectedResources", "retryable") +
            purgeFields + requiredTimes
        val optional = optionalTimes + "failure"
        val countFields = setOf("accounts", "books", "importSessions", "artifacts", "ledgerRevisions", "analysisRuns", "reprocessingRuns")
        val failureCodes = setOf("DELETION_PARTIALLY_COMPLETED", "ARTIFACT_DELETION_FAILED", "DERIVED_DATA_DELETION_FAILED",
            "DELETION_BLOCKED_BY_ACTIVE_JOB", "BACKUP_PURGE_PENDING", "TEMPORARY_DEPENDENCY_FAILURE", "INTERNAL_ERROR")
        val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
        val json = JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxNameLength(64)
                .maxStringLength(1024).maxTokenCount(100).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()
    }
}
