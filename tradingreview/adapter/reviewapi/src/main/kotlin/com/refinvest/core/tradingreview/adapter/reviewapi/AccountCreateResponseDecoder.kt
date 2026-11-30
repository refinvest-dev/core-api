package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.OffsetDateTime
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

internal class AccountCreateResponseDecoder {
    private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxNameLength(64)
            .maxStringLength(MAX_BYTES).maxTokenCount(32).build()).build()

    fun checkHeaders(info: HttpResponse.ResponseInfo) {
        val headers = info.headers()
        val bytes = headers.map().entries.sumOf { (key, values) -> values.sumOf { key.length.toLong() + it.length } }
        val lengths = headers.allValues("Content-Length")
        if (bytes > 8192 || info.statusCode() !in publicStatuses ||
            headers.allValues("Cache-Control") != listOf("no-store") || headers.allValues("Content-Type").size != 1 ||
            !contentType.matches(headers.firstValue("Content-Type").orElse("")) ||
            listOf("Content-Encoding", "Location", "WWW-Authenticate", "Set-Cookie").any { headers.allValues(it).isNotEmpty() } ||
            lengths.size > 1 || lengths.any { !length.matches(it) || it.toIntOrNull() !in 1..MAX_BYTES }
        ) invalid()
    }

    fun decode(status: Int, body: ByteArray, trace: String, cancelled: () -> Boolean = { false }): AccountCreateResult = try {
        if (status !in publicStatuses || body.size !in 1..MAX_BYTES || cancelled()) invalid()
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body))
        json.createParser(body).use { parser ->
            val fields = if (status == 201) accountFields else errorFields
            val values = objectValue(parser, fields)
            if (status == 201) checkAccount(values) else checkError(status, trace, values)
            if (parser.nextToken() != null || cancelled()) invalid()
        }
        AccountCreateResult.Relay(status, body)
    } catch (_: Exception) {
        AccountCreateResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    private fun objectValue(parser: JsonParser, fields: Set<String>): Map<String, Any> {
        if (parser.nextToken() != JsonToken.START_OBJECT) invalid()
        val values = mutableMapOf<String, Any>()
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (parser.currentToken() != JsonToken.PROPERTY_NAME) invalid()
            val name = parser.currentName()
            if (name !in fields || name in values) invalid()
            val token = parser.nextToken()
            values[name] = if (name == "retryable") {
                if (token !in setOf(JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE)) invalid()
                token == JsonToken.VALUE_TRUE
            } else {
                if (token != JsonToken.VALUE_STRING) invalid()
                parser.getString().also { if ('\u0000' in it || !Charsets.UTF_8.newEncoder().canEncode(it)) invalid() }
            }
        }
        if (values.keys != fields) invalid()
        return values
    }

    private fun checkAccount(values: Map<String, Any>) {
        val id = values.getValue("id") as String
        val number = id.toLongOrNull()
        val name = values.getValue("displayName") as String
        val created = values.getValue("createdAt") as String
        if (number == null || number <= 0 || number.toString() != id || values["venue"] != "BINANCE" ||
            values["status"] !in setOf("ACTIVE", "ARCHIVED") || name.codePointCount(0, name.length) !in 1..100 ||
            !utcTime.matches(created) || OffsetDateTime.parse(created).year !in 1..9999
        ) invalid()
    }

    private fun checkError(status: Int, trace: String, values: Map<String, Any>) {
        val code = values["code"] as String
        if (code !in codes[status].orEmpty() || values["traceId"] != trace || values["retryable"] != (status in setOf(503, 504))) invalid()
        val message = values["message"]
        when (code) {
            "CREATE_ACCOUNT_OUTCOME_UNKNOWN" -> if (message != unknownMessage) invalid()
            "IDEMPOTENCY_PAYLOAD_CONFLICT" -> if (message != generic && message != "같은 키의 입력이 다릅니다.") invalid()
            else -> if (message != generic) invalid()
        }
    }

    private fun invalid(): Nothing = throw IllegalArgumentException("Invalid account creation response")

    companion object {
        const val MAX_BYTES = 16 * 1024
        private const val generic = "요청을 처리할 수 없습니다."
        private const val unknownMessage = "계정 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요."
        private val length = Regex("[0-9]+")
        private val utcTime = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z""")
        private val contentType = Regex("""application/json(?:\s*;\s*charset=(?:utf-8|"utf-8"))?""", RegexOption.IGNORE_CASE)
        private val accountFields = setOf("id", "venue", "displayName", "status", "createdAt")
        private val errorFields = setOf("code", "message", "retryable", "traceId")
        private val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "CREATE_ACCOUNT_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
        private val publicStatuses = codes.keys + 201
    }
}
