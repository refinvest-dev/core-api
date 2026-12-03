package com.refinvest.core.auth.port.outbound.delegation

// Server-selected operation, never a browser-supplied scope.
enum class OwnerQueryDelegationProfile(val scope: String) {
    METADATA("trading-review:owner:read"),
    ACCOUNT_LIST("trading-review:owner:accounts:list"),
    BOOK_LIST("trading-review:owner:books:list"),
    ACCOUNT_CREATE("trading-review:owner:accounts:create"),
    BOOK_CREATE("trading-review:owner:books:create"),
    BOOK_DELETE("trading-review:owner:books:delete"),
    IMPORT_CREATE("trading-review:import:create"),
    IMPORT_SESSION_GET("trading-review:import:session:read"),
    IMPORT_SESSION_LIST("trading-review:import:sessions:list");

    val isWrite: Boolean
        get() = this == ACCOUNT_CREATE || this == BOOK_CREATE || this == BOOK_DELETE || this == IMPORT_CREATE

    val audience: String
        get() = when (this) {
            IMPORT_CREATE, IMPORT_SESSION_GET, IMPORT_SESSION_LIST -> IMPORT_AUDIENCE
            ACCOUNT_CREATE, BOOK_CREATE, BOOK_DELETE -> WRITE_AUDIENCE
            METADATA, ACCOUNT_LIST, BOOK_LIST -> AUDIENCE
        }

    companion object {
        const val AUDIENCE = "refinvest:trading-review:owner-query:v1"
        private const val WRITE_AUDIENCE = "refinvest:trading-review:account-book:v1"
        private const val IMPORT_AUDIENCE = "refinvest:trading-review:import:v1"

        fun fromScope(scope: String): OwnerQueryDelegationProfile? = entries.singleOrNull { it.scope == scope }
    }
}
