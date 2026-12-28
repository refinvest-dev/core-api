package com.refinvest.core.tradingreview.adapter.reviewapi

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
