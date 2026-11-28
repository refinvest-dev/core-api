package com.refinvest.core.tradingreview.port.common.ownerquery

import java.time.Instant

sealed interface AccountListResult {
    data class Page(val items: List<Item>, val page: Int, val size: Int, val total: Long) : AccountListResult
    data class Item(val id: String, val venue: String, val displayName: String, val status: String, val createdAt: Instant)
    data class Failure(val kind: OwnerMetadataFailure) : AccountListResult
}
