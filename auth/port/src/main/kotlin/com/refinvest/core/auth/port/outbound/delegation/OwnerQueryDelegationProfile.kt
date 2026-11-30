package com.refinvest.core.auth.port.outbound.delegation

// Server-selected operation, never a browser-supplied scope.
enum class OwnerQueryDelegationProfile(val scope: String) {
    METADATA("trading-review:owner:read"),
    ACCOUNT_LIST("trading-review:owner:accounts:list"),
    BOOK_LIST("trading-review:owner:books:list"),
    ACCOUNT_CREATE("trading-review:owner:accounts:create");

    val audience: String
        get() = if (this == ACCOUNT_CREATE) "refinvest:trading-review:account-book:v1" else AUDIENCE

    companion object {
        const val AUDIENCE = "refinvest:trading-review:owner-query:v1"

        fun fromScope(scope: String): OwnerQueryDelegationProfile? = entries.singleOrNull { it.scope == scope }
    }
}
