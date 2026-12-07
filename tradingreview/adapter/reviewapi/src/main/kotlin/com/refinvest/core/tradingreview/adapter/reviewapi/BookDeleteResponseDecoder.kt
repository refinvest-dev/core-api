package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteResult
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

internal class BookDeleteResponseDecoder {
    private val framing = OwnerResponseFraming(
        codes, "DELETE_BOOK_OUTCOME_UNKNOWN",
        "Book 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 Book으로 다시 시도해 주세요.",
        successStatus = 202,
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, bookId: Long, cancelled: () -> Boolean): BookDeleteResult = try {
        if (status == 202) {
            require(body.size in 1..OwnerResponseFraming.MAX_BYTES && !cancelled())
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
            receipt(json.readTree(text), bookId)
            require(!cancelled())
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        BookDeleteResult.Relay(status, body)
    } catch (_: Exception) {
        BookDeleteResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    private fun receipt(node: JsonNode, bookId: Long) {
        fields(node, required, optional)
        val id = text(node["id"])
        require(id.toLongOrNull()?.let { it > 0 && it.toString() == id } == true)
        require(bookId > 0 && text(node["targetId"]) == bookId.toString() &&
            text(node["targetType"]) == "TRADING_BOOK" && text(node["requestedScope"]) == "BOOK_SUBTREE")

        val state = text(node["state"])
        require(state in states)
        val retryable = state !in setOf("COMPLETED", "FAILED")
        require(node["retryable"].isBoolean && node["retryable"].asBoolean() == retryable)
        for (field in purgeFields) require(text(node[field]) in purgeStatuses)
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
        require(count["accounts"].asLong() == 0L && count["books"].asLong() == 1L)
        count["snapshotStatus"]?.let { require(text(it) in setOf("REQUEST_TIME_SNAPSHOT", "LEGACY_PARTIAL")) }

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
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "DELETE_BOOK_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
        val json = JsonMapper.builder(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxNameLength(64)
                .maxStringLength(1024).maxTokenCount(100).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()
    }
}
