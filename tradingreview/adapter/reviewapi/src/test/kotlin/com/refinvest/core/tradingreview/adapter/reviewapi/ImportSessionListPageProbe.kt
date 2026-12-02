package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.InputStream
import java.io.InputStreamReader
import java.time.Instant
import java.time.OffsetDateTime
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// An isolated candidate that discards each DTO tree after validation.
internal class ImportSessionListPageProbe {
    data class Request(val book: String, val page: Int, val size: Int)

    private val projection = ImportSessionProjectionValidator()
    private val json = JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(14).maxNameLength(256)
            .maxStringLength(2 shl 20).maxTokenCount(12_000_000).build())
        .build())
        // Each item has siblings. validate checks trailing tokens after the page.
        .disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()

    fun validate(source: InputStream, request: Request, cancelled: () -> Boolean = { false }) {
        val reader = InputStreamReader(source, Charsets.UTF_8.newDecoder())
        json.createParser(reader).use { parser ->
            require(parser.nextToken() == JsonToken.START_OBJECT)
            val seen = mutableSetOf<String>()
            var count = -1
            var page = -1L
            var size = -1L
            var total = -1L
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                require(!cancelled() && parser.currentToken() == JsonToken.PROPERTY_NAME)
                val name = parser.currentName()
                require(seen.add(name))
                parser.nextToken()
                when (name) {
                    "items" -> count = countItems(parser, request, cancelled)
                    "page" -> page = integer(parser)
                    "size" -> size = integer(parser)
                    "total" -> total = integer(parser)
                    else -> error("unexpected page field")
                }
            }
            require(page == request.page.toLong() && page >= 0 && size == request.size.toLong() && size in 1..100 && total >= 0)
            require(count.toLong() == minOf(size, (total - page * size).coerceAtLeast(0)))
            require(parser.nextToken() == null && !cancelled())
        }
    }

    private fun countItems(parser: JsonParser, request: Request, cancelled: () -> Boolean): Int {
        require(parser.currentToken() == JsonToken.START_ARRAY)
        val ids = mutableSetOf<Long>()
        var previous: Instant? = null
        var previousId = 0L
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            require(!cancelled() && ids.size < request.size && parser.currentToken() == JsonToken.START_OBJECT)
            val node: JsonNode = json.readTree(parser)
            projection.validateSession(node) { _, book -> book == request.book }
            val created = OffsetDateTime.parse(node["createdAt"].asString()).toInstant()
            val id = node["id"].asString().toLong()
            require(ids.add(id))
            require(previous == null || previous > created || previous == created && previousId > id)
            previous = created
            previousId = id
        }
        return ids.size
    }

    private fun integer(parser: JsonParser): Long {
        require(parser.currentToken() == JsonToken.VALUE_NUMBER_INT)
        return parser.getLongValue()
    }
}
