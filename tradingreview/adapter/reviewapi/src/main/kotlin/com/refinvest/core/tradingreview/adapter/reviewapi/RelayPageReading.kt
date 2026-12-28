package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.InputStream
import java.io.InputStreamReader
import tools.jackson.core.JsonParser
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.TokenStreamFactory
import tools.jackson.core.json.JsonFactory

// Jackson calls this as it advances, including inside JsonMapper.readTree.
// Keep the mutable token window with the request parser.
internal class RelayPageConstraints(
    private val itemTokens: Long,
    pageTokens: Long,
    maxNameLength: Int,
    private val cancelled: () -> Boolean,
) : StreamReadConstraints(14, -1L, pageTokens, 20, 2 shl 20, maxNameLength) {
    private var beforeItem = -1L

    /** Reads one item of the page, which starts at the current token, within the token limit of an item. */
    fun <T> item(parser: JsonParser, read: () -> T): T {
        val firstToken = parser.currentTokenCount()
        check(firstToken > 0)
        beforeItem = firstToken - 1 // Include START_OBJECT.
        try {
            return read()
        } finally {
            beforeItem = -1
        }
    }

    /** The caller owns [source]; closing the parser leaves it open. */
    fun parser(source: InputStream): JsonParser {
        val factory = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(StreamReadFeature.AUTO_CLOSE_SOURCE)
            .disable(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES)
            .disable(TokenStreamFactory.Feature.INTERN_PROPERTY_NAMES)
            .streamReadConstraints(this)
            .build()
        return factory.createParser(ObjectReadContext.empty(), InputStreamReader(source, Charsets.UTF_8.newDecoder()))
    }

    override fun validateTokenCount(count: Long) {
        super.validateTokenCount(count)
        if (beforeItem >= 0) {
            require(count - beforeItem <= itemTokens) { "Relay page item token limit exceeded" }
        }
        if ((count and 1023L) == 0L) {
            require(!cancelled()) { "Relay page decoding cancelled" }
        }
    }
}

internal class RelayPageInput(
    private val source: InputStream,
    limit: Int,
    private val cancelled: () -> Boolean,
) : InputStream() {
    private var remaining = limit

    override fun read(): Int {
        require(!cancelled()) { "Relay page decoding cancelled" }
        val value = source.read()
        if (value >= 0) consume(1)
        return value
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        require(!cancelled()) { "Relay page decoding cancelled" }
        val count = source.read(bytes, offset, minOf(length, remaining + 1))
        if (count > 0) consume(count)
        return count
    }

    override fun close() = source.close()

    private fun consume(count: Int) {
        require(count <= remaining) { "Relay page byte limit exceeded" }
        remaining -= count
    }
}
