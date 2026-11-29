package com.refinvest.core.tradingreview.port.common.ownerquery

import java.time.Instant

sealed interface BookListResult {
    data class Page(val items: List<Item>, val page: Int, val size: Int, val total: Long) : BookListResult
    data class Item(
        val id: String, val tradingAccountId: String, val venue: String,
        val productFamily: String, val positionMode: String, val settlementAsset: String,
        val reviewTimezone: String, val status: String, val createdAt: Instant,
    )
    data class Failure(val kind: OwnerMetadataFailure) : BookListResult
}
