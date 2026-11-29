package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.BookListReader
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.OffsetDateTime
import java.time.ZoneOffset
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

internal class BookListResponseDecoder {
    private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(3).maxStringLength(16384)
            .maxNameLength(64).maxTokenCount(4096).build()).build()

    fun checkHeaders(info: HttpResponse.ResponseInfo) {
        val headers = info.headers()
        val size = headers.map().entries.sumOf { (key, values) -> values.sumOf { key.length.toLong() + it.length } }
        val lengths = headers.allValues("Content-Length")
        if (size > 8192 || info.statusCode() !in setOf(200, 400, 403, 404, 410, 503, 504) ||
            headers.allValues("Cache-Control") != listOf("no-store") || headers.allValues("Content-Type").size != 1 ||
            !contentType.matches(headers.firstValue("Content-Type").orElse("")) ||
            listOf("Content-Encoding", "Location", "WWW-Authenticate", "Set-Cookie").any { headers.allValues(it).isNotEmpty() } ||
            lengths.size > 1 || lengths.any { !Regex("[0-9]+").matches(it) || it.toLongOrNull() !in 0L..MAX_BYTES }
        ) invalid()
    }

    fun decode(
        status: Int,
        body: ByteArray,
        query: BookListReader.Request,
        trace: String,
        cancelled: () -> Boolean = { false },
    ): BookListResult = try {
        if (body.size !in 1..MAX_BYTES || query.accountId <= 0 || query.page < 0 || query.size !in 1..100 || cancelled()) invalid()
        // Validate the whole UTF-8 input before Jackson can replace malformed sequences.
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(body))

        json.createParser(body).use { parser ->
            if (parser.nextToken() != JsonToken.START_OBJECT) invalid()
            val result = if (status == 200) page(parser, query, cancelled) else error(parser, status, trace)
            if (parser.nextToken() != null || cancelled()) invalid()
            result
        }
    } catch (_: Exception) {
        BookListResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    private fun page(parser: JsonParser, query: BookListReader.Request, cancelled: () -> Boolean): BookListResult.Page {
        val seen = mutableSetOf<String>()
        var items: List<BookListResult.Item>? = null
        var page = -1L
        var size = -1L
        var total = -1L
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            val field = field(parser, pageFields, seen)
            parser.nextToken()
            when (field) {
                "items" -> items = items(parser, query.accountId, cancelled)
                "page" -> page = integer(parser)
                "size" -> size = integer(parser)
                "total" -> total = integer(parser)
            }
        }
        if (seen != pageFields || page != query.page.toLong() || size != query.size.toLong() || total < 0) invalid()

        val values = items ?: invalid()
        val expected = minOf(size, (total - page * size).coerceAtLeast(0))
        if (values.size.toLong() != expected) invalid()
        return BookListResult.Page(values.toList(), query.page, query.size, total)
    }

    private fun items(parser: JsonParser, accountId: Long, cancelled: () -> Boolean): List<BookListResult.Item> {
        if (parser.currentToken() != JsonToken.START_ARRAY) invalid()
        val result = mutableListOf<BookListResult.Item>()
        val ids = mutableSetOf<Long>()
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            if (cancelled() || result.size >= 100 || parser.currentToken() != JsonToken.START_OBJECT) invalid()
            val start = parser.currentTokenLocation().byteOffset
            val seen = mutableSetOf<String>()
            val fields = mutableMapOf<String, String>()
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                val field = field(parser, itemFields, seen)
                parser.nextToken()
                fields[field] = text(parser)
            }
            // Offsets come from a byte-backed parser: whitespace/escapes inside the object count.
            if (start < 0 || parser.currentLocation().byteOffset - start > 16384 || seen != itemFields) invalid()

            val id = fields.getValue("id")
            val numeric = id.toLongOrNull()?.takeIf { it > 0 && it.toString() == id } ?: invalid()
            if (!ids.add(numeric) || fields["venue"] != "BINANCE" || fields["status"] !in setOf("ACTIVE", "ARCHIVED") ||
                fields["tradingAccountId"] != accountId.toString() ||
                fields["productFamily"] != "LINEAR_PERPETUAL" || fields["positionMode"] != "ONE_WAY" ||
                fields["settlementAsset"] != "USDT" || fields["reviewTimezone"].isNullOrEmpty()) invalid()
            val timestamp = fields.getValue("createdAt")
            if (!utcTime.matches(timestamp)) invalid()
            val created = OffsetDateTime.parse(timestamp).also {
                if (it.year !in 1..9999 || it.offset != ZoneOffset.UTC) invalid()
            }.toInstant()
            val previous = result.lastOrNull()
            if (previous != null && (previous.createdAt < created || previous.createdAt == created && previous.id.toLong() <= numeric)) invalid()

            result.add(BookListResult.Item(
                id, accountId.toString(), "BINANCE", "LINEAR_PERPETUAL", "ONE_WAY", "USDT",
                fields.getValue("reviewTimezone"), fields.getValue("status"), created,
            ))
        }
        return result
    }

    private fun error(parser: JsonParser, status: Int, trace: String): BookListResult.Failure {
        val seen = mutableSetOf<String>()
        val fields = mutableMapOf<String, Any>()
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            val field = field(parser, errorFields, seen)
            val token = parser.nextToken()
            fields[field] = if (field == "retryable") {
                if (token != JsonToken.VALUE_TRUE && token != JsonToken.VALUE_FALSE) invalid()
                token == JsonToken.VALUE_TRUE
            } else text(parser)
        }
        val mapping = errorMapping[status to fields["code"]] ?: invalid()
        if (seen != errorFields || fields["traceId"] != trace || fields["message"] != mapping.message || fields["retryable"] != mapping.retryable) invalid()
        return BookListResult.Failure(mapping.kind)
    }

    private fun field(parser: JsonParser, allowed: Set<String>, seen: MutableSet<String>): String {
        if (parser.currentToken() != JsonToken.PROPERTY_NAME) invalid()
        return parser.currentName().also { if (it !in allowed || !seen.add(it)) invalid() }
    }

    private fun integer(parser: JsonParser): Long {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) invalid()
        if (!Regex("0|[1-9][0-9]*").matches(parser.getString())) invalid()
        return parser.getLongValue()
    }

    private fun text(parser: JsonParser): String {
        if (parser.currentToken() != JsonToken.VALUE_STRING) invalid()
        val value = parser.getString()
        var index = 0
        while (index < value.length) {
            val char = value[index++]
            if (Character.isISOControl(char) || Character.isLowSurrogate(char)) invalid()
            if (Character.isHighSurrogate(char) && (index == value.length || !Character.isLowSurrogate(value[index++]))) invalid()
        }
        return value
    }

    private fun invalid(): Nothing = throw IllegalArgumentException("Invalid book list response")

    private data class ErrorMapping(val kind: OwnerMetadataFailure, val message: String, val retryable: Boolean)

    private companion object {
        const val MAX_BYTES = 2 * 1024 * 1024
        val contentType = Regex("""application/json(?:\s*;\s*charset=(?:utf-8|"utf-8"))?""", RegexOption.IGNORE_CASE)
        val utcTime = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z""")
        val pageFields = setOf("items", "page", "size", "total")
        val itemFields = setOf(
            "id", "tradingAccountId", "venue", "productFamily", "positionMode", "settlementAsset",
            "reviewTimezone", "status", "createdAt",
        )
        val errorFields = setOf("code", "message", "traceId", "retryable")
        val errorMapping = mapOf(
            (400 to "INVALID_REQUEST") to ErrorMapping(OwnerMetadataFailure.INVALID_REQUEST, "Invalid request", false),
            (403 to "CALLER_NOT_ALLOWED") to ErrorMapping(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, "Access denied", false),
            (403 to "MEMBER_ACCESS_DENIED") to ErrorMapping(OwnerMetadataFailure.MEMBER_ACCESS_DENIED, "Access denied", false),
            (404 to "RESOURCE_NOT_FOUND") to ErrorMapping(OwnerMetadataFailure.RESOURCE_NOT_FOUND, "Resource not found", false),
            (410 to "RESOURCE_DELETED") to ErrorMapping(OwnerMetadataFailure.RESOURCE_DELETED, "Resource deleted", false),
            (503 to "AUTHORITY_UNAVAILABLE") to ErrorMapping(OwnerMetadataFailure.AUTHORITY_UNAVAILABLE, "Service unavailable", true),
            (503 to "OWNER_QUERY_UNAVAILABLE") to ErrorMapping(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, "Service unavailable", true),
            (504 to "REQUEST_DEADLINE_EXCEEDED") to ErrorMapping(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, "Request deadline exceeded", true),
        )
    }
}
