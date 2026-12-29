package com.refinvest.core.auth.port.outbound.delegation

// Server-selected operation, never a browser-supplied scope.
enum class OwnerQueryDelegationProfile(val scope: String) {
    METADATA("trading-review:owner:read"),
    ACCOUNT_LIST("trading-review:owner:accounts:list"),
    BOOK_LIST("trading-review:owner:books:list"),
    ACCOUNT_CREATE("trading-review:owner:accounts:create"),
    BOOK_CREATE("trading-review:owner:books:create"),
    ACCOUNT_DELETE("trading-review:owner:accounts:delete"),
    BOOK_DELETE("trading-review:owner:books:delete"),
    IMPORT_CREATE("trading-review:import:create"),
    IMPORT_SESSION_GET("trading-review:import:session:read"),
    IMPORT_SESSION_LIST("trading-review:import:sessions:list"),
    IMPORT_ARTIFACT_UPLOAD("trading-review:import:upload"),
    IMPORT_ARTIFACT_DELETE("trading-review:import:artifact:delete"),
    IMPORT_VALIDATE("trading-review:import:validate"),
    IMPORT_RETRY("trading-review:import:retry"),
    IMPORT_SESSION_DELETE("trading-review:import:session:delete"),
    ANALYSIS_ADMIT("trading-review:analysis:admit"),
    ANALYSIS_RUN_READ("trading-review:analysis:run:read"),
    ANALYSIS_RUNS_LIST("trading-review:analysis:runs:list"),
    ANALYSIS_REVIEW_READ("trading-review:analysis:review:read"),
    ANALYSIS_METRIC_READ("trading-review:analysis:metric:read"),
    ANALYSIS_METRIC_PAIRS_LIST("trading-review:analysis:metric-pairs:list"),
    ANALYSIS_REVIEW_UNITS_LIST("trading-review:analysis:review-units:list"),
    ANALYSIS_REVIEW_UNIT_READ("trading-review:analysis:review-unit:read"),
    ANALYSIS_REVIEW_UNIT_EVIDENCE_READ("trading-review:analysis:review-unit-evidence:read"),
    LEDGER_REVISION_READ("trading-review:ledger:revision:read"),
    LEDGER_REVISIONS_LIST("trading-review:ledger:revisions:list");

    val isWrite: Boolean
        get() = when (this) {
            ACCOUNT_CREATE, BOOK_CREATE, ACCOUNT_DELETE, BOOK_DELETE, IMPORT_CREATE, IMPORT_ARTIFACT_UPLOAD,
            IMPORT_ARTIFACT_DELETE, IMPORT_VALIDATE, IMPORT_RETRY, IMPORT_SESSION_DELETE, ANALYSIS_ADMIT -> true
            METADATA, ACCOUNT_LIST, BOOK_LIST, IMPORT_SESSION_GET, IMPORT_SESSION_LIST,
            ANALYSIS_RUN_READ, ANALYSIS_RUNS_LIST, ANALYSIS_REVIEW_READ, ANALYSIS_METRIC_READ,
            ANALYSIS_METRIC_PAIRS_LIST, ANALYSIS_REVIEW_UNITS_LIST, ANALYSIS_REVIEW_UNIT_READ,
            ANALYSIS_REVIEW_UNIT_EVIDENCE_READ, LEDGER_REVISION_READ, LEDGER_REVISIONS_LIST -> false
        }

    val audience: String
        get() = when (this) {
            IMPORT_CREATE, IMPORT_SESSION_GET, IMPORT_SESSION_LIST, IMPORT_ARTIFACT_UPLOAD,
            IMPORT_ARTIFACT_DELETE, IMPORT_VALIDATE, IMPORT_RETRY, IMPORT_SESSION_DELETE -> IMPORT_AUDIENCE
            ACCOUNT_CREATE, BOOK_CREATE, ACCOUNT_DELETE, BOOK_DELETE -> WRITE_AUDIENCE
            METADATA, ACCOUNT_LIST, BOOK_LIST -> AUDIENCE
            ANALYSIS_ADMIT, ANALYSIS_RUN_READ, ANALYSIS_RUNS_LIST, ANALYSIS_REVIEW_READ, ANALYSIS_METRIC_READ,
            ANALYSIS_METRIC_PAIRS_LIST, ANALYSIS_REVIEW_UNITS_LIST, ANALYSIS_REVIEW_UNIT_READ,
            ANALYSIS_REVIEW_UNIT_EVIDENCE_READ -> ANALYSIS_AUDIENCE
            LEDGER_REVISION_READ, LEDGER_REVISIONS_LIST -> LEDGER_AUDIENCE
        }

    companion object {
        const val AUDIENCE = "refinvest:trading-review:owner-query:v1"
        private const val WRITE_AUDIENCE = "refinvest:trading-review:account-book:v1"
        private const val IMPORT_AUDIENCE = "refinvest:trading-review:import:v1"
        const val ANALYSIS_AUDIENCE = "refinvest:trading-review:analysis:v1"
        const val LEDGER_AUDIENCE = "refinvest:trading-review:ledger:v1"

        fun fromScope(scope: String): OwnerQueryDelegationProfile? = entries.singleOrNull { it.scope == scope }
    }
}
