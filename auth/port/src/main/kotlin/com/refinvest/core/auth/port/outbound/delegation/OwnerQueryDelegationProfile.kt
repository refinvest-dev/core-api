package com.refinvest.core.auth.port.outbound.delegation

// Server-selected operation, never a browser-supplied scope.
enum class OwnerQueryDelegationProfile(val scope: String) {
    METADATA("trading-review:owner:read"),
    ACCOUNT_LIST("trading-review:owner:accounts:list"),
    BOOK_LIST("trading-review:owner:books:list");

    companion object {
        const val AUDIENCE = "refinvest:trading-review:owner-query:v1"

        fun fromScope(scope: String): OwnerQueryDelegationProfile? = entries.singleOrNull { it.scope == scope }
    }
}
