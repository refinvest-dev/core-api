package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.InputStream
import tools.jackson.core.StreamReadConstraints

internal data class ImportSessionListReadBudget(
    val pageBytes: Int = MAX_PAGE_BYTES,
    val sessionTokens: Long = MAX_SESSION_TOKENS,
    val pageTokens: Long = MAX_PAGE_TOKENS,
) {
    init {
        require(pageBytes in 1..MAX_PAGE_BYTES && sessionTokens in 1..MAX_SESSION_TOKENS && pageTokens in 1..MAX_PAGE_TOKENS)
    }

    companion object {
        const val MAX_PAGE_BYTES = 128 shl 20
        const val MAX_PAGE_SIZE = 100
        const val PAGE_ENVELOPE_TOKENS = 11L
        const val MAX_QUALITY_BYTES = (1 shl 20) + 32 // Includes the capability key and separators added to the stored report.
        private const val MAX_PIN_BYTES = 32 shl 10
        private const val FIXED_DTO_TOKENS = 512L

        // A compact map entry uses at least five bytes (including its comma) for
        // two tokens. A validation issue or capability uses more bytes per token.
        // The fixed allowance covers the final entries, containers, and DTO metadata.
        const val MAX_SESSION_TOKENS = ((MAX_QUALITY_BYTES + MAX_PIN_BYTES) * 2L + 4) / 5 + FIXED_DTO_TOKENS
        const val MAX_PAGE_TOKENS = PAGE_ENVELOPE_TOKENS + MAX_PAGE_SIZE * MAX_SESSION_TOKENS
    }
}

// Jackson calls this as it advances, including inside JsonMapper.readTree.
// Keep the mutable token window with the request parser.
internal class ImportSessionListReadConstraints(
    private val budget: ImportSessionListReadBudget,
    size: Int,
    private val cancelled: () -> Boolean,
) : StreamReadConstraints(
    14, -1L, minOf(budget.pageTokens, ImportSessionListReadBudget.PAGE_ENVELOPE_TOKENS + size * budget.sessionTokens),
    20, 2 shl 20, ImportSessionListReadBudget.MAX_QUALITY_BYTES,
) {
    private var beforeSession = -1L

    fun startSession(firstToken: Long) {
        check(firstToken > 0)
        beforeSession = firstToken - 1 // Include START_OBJECT.
    }

    fun finishSession() {
        beforeSession = -1
    }

    override fun validateTokenCount(count: Long) {
        super.validateTokenCount(count)
        if (beforeSession >= 0) {
            require(count - beforeSession <= budget.sessionTokens) { "ImportSession item token limit exceeded" }
        }
        if ((count and 1023L) == 0L) {
            require(!cancelled()) { "ImportSession list decoding cancelled" }
        }
    }
}

internal class ImportSessionListPageInput(
    private val source: InputStream,
    limit: Int,
    private val cancelled: () -> Boolean,
) : InputStream() {
    private var remaining = limit

    override fun read(): Int {
        require(!cancelled()) { "ImportSession list decoding cancelled" }
        val value = source.read()
        if (value >= 0) consume(1)
        return value
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        require(!cancelled()) { "ImportSession list decoding cancelled" }
        val count = source.read(bytes, offset, minOf(length, remaining + 1))
        if (count > 0) consume(count)
        return count
    }

    override fun close() = source.close()

    private fun consume(count: Int) {
        require(count <= remaining) { "ImportSession list page byte limit exceeded" }
        remaining -= count
    }
}
