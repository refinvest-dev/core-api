package com.refinvest.core.tradingreview.adapter.reviewapi

import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Instant
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

internal class OwnerResponseFraming(
    private val codes: Map<Int, Set<String>>,
    private val unknownCode: String? = null,
    private val unknownMessage: String? = null,
    private val conflictMessage: String? = null,
    private val maxBytes: Int = MAX_BYTES,
    private val successStatus: Int = 201,
    private val additionalSuccessStatuses: Set<Int> = emptySet(),
    private val retryableCodes: Set<String> = emptySet(),
    // Codes whose message is not the generic one, and codes that may or may not be sent again.
    private val messages: Map<String, Regex> = emptyMap(),
    private val eitherRetryableCodes: Set<String> = emptySet(),
    // Statuses whose error also names the user action of its code and when it was refused.
    private val userActions: Map<Int, Map<String, String>> = emptyMap(),
) {
    private val successStatuses = additionalSuccessStatuses + successStatus
    private val publicStatuses = codes.keys + successStatuses

    fun checkHeaders(info: HttpResponse.ResponseInfo) {
        val headers = info.headers()
        val bytes = headers.map().entries.sumOf { (key, values) -> values.sumOf { key.length.toLong() + it.length } }
        val lengths = headers.allValues("Content-Length")
        require(bytes <= 8192 && info.statusCode() in publicStatuses &&
            headers.allValues("Cache-Control") == listOf("no-store") && headers.allValues("Content-Type").size == 1 &&
            contentType.matches(headers.firstValue("Content-Type").orElse("")) &&
            listOf("Content-Encoding", "Location", "WWW-Authenticate", "Set-Cookie").none { headers.allValues(it).isNotEmpty() } &&
            lengths.size <= 1 && lengths.all { length.matches(it) && it.toIntOrNull() in 1..maxBytes })
    }

    fun validate(
        status: Int, body: ByteArray, trace: String, cancelled: () -> Boolean,
        successFields: Set<String>, success: (Map<String, Any>) -> Unit,
    ) {
        require(status in publicStatuses && body.size in 1..MAX_BYTES && !cancelled())
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body))
        json.createParser(body).use { parser ->
            val fields = when (status) {
                in successStatuses -> successFields
                in userActions -> guidedErrorFields
                else -> errorFields
            }
            val values = readObject(parser, fields)
            if (status in successStatuses) success(values) else checkError(status, trace, values)
            require(parser.nextToken() == null && !cancelled())
        }
    }

    private fun readObject(parser: JsonParser, fields: Set<String>): Map<String, Any> {
        require(parser.nextToken() == JsonToken.START_OBJECT)
        val values = mutableMapOf<String, Any>()
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            require(parser.currentToken() == JsonToken.PROPERTY_NAME)
            val name = parser.currentName()
            require(name in fields && name !in values)
            val token = parser.nextToken()
            values[name] = if (name == "retryable") {
                require(token == JsonToken.VALUE_TRUE || token == JsonToken.VALUE_FALSE)
                token == JsonToken.VALUE_TRUE
            } else {
                require(token == JsonToken.VALUE_STRING)
                parser.getString().also { require('\u0000' !in it && Charsets.UTF_8.newEncoder().canEncode(it)) }
            }
        }
        require(values.keys == fields)
        return values
    }

    private fun checkError(status: Int, trace: String, values: Map<String, Any>) {
        val code = values["code"] as String
        val retryable = status == 503 || status == 504 || code in retryableCodes
        require(code in codes[status].orEmpty() && values["traceId"] == trace &&
            (code in eitherRetryableCodes || values["retryable"] == retryable))
        val message = values["message"] as String
        when (code) {
            in messages -> require(messages.getValue(code).matches(message))
            unknownCode -> require(message == unknownMessage)
            "IDEMPOTENCY_PAYLOAD_CONFLICT" -> require(message == generic || message == conflictMessage)
            else -> require(message == generic)
        }
        userActions[status]?.let { actions ->
            val occurredAt = values["occurredAt"] as String
            require(values["userAction"] == actions[code] && utcTime.matches(occurredAt))
            Instant.parse(occurredAt)
        }
    }

    companion object {
        const val MAX_BYTES = 16 * 1024

        /**
         * The public failures of a read by its owner. Internal 401 (service/delegation) and 403 CALLER_NOT_ALLOWED are
         * deliberately absent: they become a public 502.
         */
        val READ_CODES = mapOf(
            400 to setOf("REQUEST_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
        private const val generic = "요청을 처리할 수 없습니다."
        private val length = Regex("[0-9]+")
        private val contentType = Regex("""application/json(?:\s*;\s*charset=(?:utf-8|"utf-8"))?""", RegexOption.IGNORE_CASE)
        private val errorFields = setOf("code", "message", "retryable", "traceId")
        private val guidedErrorFields = errorFields + setOf("userAction", "occurredAt")
        private val utcTime = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z""")
        private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxNameLength(64)
                .maxStringLength(MAX_BYTES).maxTokenCount(32).build()).build()
    }
}
