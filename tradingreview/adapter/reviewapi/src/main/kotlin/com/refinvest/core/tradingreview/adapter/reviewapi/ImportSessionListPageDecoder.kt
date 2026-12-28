package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.InputStream
import java.io.InputStreamReader
import java.time.Instant
import java.time.OffsetDateTime
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.TokenStreamFactory
import tools.jackson.core.json.JsonFactory
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

internal class ImportSessionListPageDecoder(
    private val budget: ImportSessionListReadBudget = ImportSessionListReadBudget(),
) {
    data class Request(val book: String, val page: Int, val size: Int)

    private val projection = ImportSessionProjectionValidator()

    // The caller owns the source. Discard each item tree before reading the next.
    fun validate(source: InputStream, request: Request, cancelled: () -> Boolean = { false }) {
        val book = request.book.toLongOrNull()
        require(book != null && book > 0 && book.toString() == request.book &&
            request.page >= 0 && request.size in 1..ImportSessionListReadBudget.MAX_PAGE_SIZE && !cancelled())

        val constraints = RelayPageConstraints(
            budget.sessionTokens,
            minOf(budget.pageTokens, ImportSessionListReadBudget.PAGE_ENVELOPE_TOKENS + request.size * budget.sessionTokens),
            ImportSessionListReadBudget.MAX_QUALITY_BYTES, cancelled,
        )
        val factory = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(StreamReadFeature.AUTO_CLOSE_SOURCE)
            .disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)
            .disable(TokenStreamFactory.Feature.INTERN_PROPERTY_NAMES)
            .streamReadConstraints(constraints)
            .build()
        val reader = InputStreamReader(RelayPageInput(source, budget.pageBytes, cancelled), Charsets.UTF_8.newDecoder())
        factory.createParser(ObjectReadContext.empty(), reader).use { parser ->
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
                    "items" -> count = countItems(parser, request, constraints, cancelled)
                    "page" -> page = integer(parser)
                    "size" -> size = integer(parser)
                    "total" -> total = integer(parser)
                    else -> error("Unexpected ImportSession page field")
                }
            }
            require(page == request.page.toLong() && size == request.size.toLong() && total >= 0)
            require(count.toLong() == minOf(size, (total - page * size).coerceAtLeast(0)))
            require(parser.nextToken() == null && !cancelled())
        }
    }

    private fun countItems(
        parser: JsonParser, request: Request, constraints: RelayPageConstraints, cancelled: () -> Boolean,
    ): Int {
        require(parser.currentToken() == JsonToken.START_ARRAY)
        val ids = mutableSetOf<Long>()
        var previous: Instant? = null
        var previousId = 0L
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            require(!cancelled() && ids.size < request.size && parser.currentToken() == JsonToken.START_OBJECT)
            val node: JsonNode = constraints.item(parser) { json.readTree(parser) }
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
        require(parser.currentToken() == JsonToken.VALUE_NUMBER_INT && !parser.getString().startsWith('-'))
        return parser.getLongValue()
    }

    private companion object {
        // Items have siblings. The page parser checks trailing tokens after the envelope.
        val json = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build()
    }
}
