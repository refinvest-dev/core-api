package com.refinvest.core.auth.adapter.out.persistence

import com.refinvest.core.auth.port.outbound.authority.AuthorityStateUnavailableException
import com.refinvest.core.auth.port.outbound.authority.MemberAuthorityLookup
import com.refinvest.core.auth.port.outbound.authority.MemberAuthorityReader
import com.refinvest.core.auth.port.outbound.authority.MemberAuthoritySnapshot
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.sql.Connection
import javax.sql.DataSource

class JdbcMemberAuthorityReader(private val primary: DataSource, private val queryTimeoutSeconds: Int) : MemberAuthorityReader {
    init {
        require(queryTimeoutSeconds > 0) { "Finite authority query timeout required" }
    }

    override fun check(lookup: MemberAuthorityLookup): MemberAuthoritySnapshot {
        try {
            check(!TransactionSynchronizationManager.isActualTransactionActive())
            primary.connection.use { connection ->
                check(connection.autoCommit && connection.transactionIsolation == Connection.TRANSACTION_READ_COMMITTED)
                val profile = OwnerQueryDelegationProfile.fromScope(lookup.delegation.scope)
                    ?: throw AuthorityStateUnavailableException()
                val sql = when (profile) {
                    OwnerQueryDelegationProfile.BOOK_LIST -> BOOK_LIST_SQL
                    OwnerQueryDelegationProfile.ACCOUNT_CREATE -> ACCOUNT_CREATE_SQL
                    OwnerQueryDelegationProfile.BOOK_CREATE -> BOOK_CREATE_SQL
                    OwnerQueryDelegationProfile.ACCOUNT_DELETE -> ACCOUNT_DELETE_SQL
                    OwnerQueryDelegationProfile.BOOK_DELETE -> BOOK_DELETE_SQL
                    OwnerQueryDelegationProfile.IMPORT_CREATE -> IMPORT_CREATE_SQL
                    OwnerQueryDelegationProfile.IMPORT_SESSION_GET -> IMPORT_SESSION_GET_SQL
                    OwnerQueryDelegationProfile.IMPORT_SESSION_LIST -> IMPORT_SESSION_LIST_SQL
                    OwnerQueryDelegationProfile.IMPORT_ARTIFACT_UPLOAD -> IMPORT_ARTIFACT_UPLOAD_SQL
                    OwnerQueryDelegationProfile.IMPORT_ARTIFACT_DELETE -> IMPORT_ARTIFACT_DELETE_SQL
                    OwnerQueryDelegationProfile.IMPORT_VALIDATE -> IMPORT_VALIDATE_SQL
                    OwnerQueryDelegationProfile.IMPORT_RETRY -> IMPORT_RETRY_SQL
                    OwnerQueryDelegationProfile.IMPORT_SESSION_DELETE -> IMPORT_SESSION_DELETE_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_ADMIT -> ANALYSIS_ADMIT_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_RUN_READ -> ANALYSIS_RUN_READ_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_RUNS_LIST -> ANALYSIS_RUNS_LIST_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_REVIEW_READ -> ANALYSIS_REVIEW_READ_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_METRIC_READ -> ANALYSIS_METRIC_READ_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_METRIC_PAIRS_LIST -> ANALYSIS_METRIC_PAIRS_LIST_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNITS_LIST -> ANALYSIS_REVIEW_UNITS_LIST_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_READ -> ANALYSIS_REVIEW_UNIT_READ_SQL
                    OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_EVIDENCE_READ -> ANALYSIS_REVIEW_UNIT_EVIDENCE_READ_SQL
                    OwnerQueryDelegationProfile.LEDGER_REVISION_READ -> LEDGER_REVISION_READ_SQL
                    OwnerQueryDelegationProfile.LEDGER_REVISIONS_LIST -> LEDGER_REVISIONS_LIST_SQL
                    OwnerQueryDelegationProfile.METADATA, OwnerQueryDelegationProfile.ACCOUNT_LIST -> SQL
                }
                connection.prepareStatement(sql).use { statement ->
                    statement.queryTimeout = queryTimeoutSeconds
                    val d = lookup.delegation
                    statement.setLong(1, d.subject)
                    statement.setString(2, d.actor)
                    statement.setString(3, d.issuer)
                    statement.setString(4, d.keyId)
                    statement.setString(5, d.issuer)
                    statement.setString(6, lookup.tokenIdSha256)
                    statement.setLong(7, d.issuedAt)
                    statement.setLong(8, d.notBefore)
                    statement.setLong(9, d.expiresAt)
                    statement.executeQuery().use { row ->
                        if (!row.next() || !row.getBoolean("initialized") || !row.getBoolean("primary_node"))
                            throw AuthorityStateUnavailableException()
                        val active = row.getBoolean("active")
                        val revision = row.getLong("revision")
                        if (active && (row.wasNull() || revision <= 0)) throw AuthorityStateUnavailableException()
                        val result = MemberAuthoritySnapshot(active, row.getTimestamp("checked_at").toInstant(), if (active) revision else null)
                        if (row.next()) throw AuthorityStateUnavailableException()
                        return result
                    }
                }
            }
        } catch (_: Exception) {
            throw AuthorityStateUnavailableException()
        }
    }

    companion object {
        private val SQL = """
            SELECT p.schema_version=1 AND p.ready AS initialized,
                   NOT pg_is_in_recovery() AS primary_node,
                   statement_timestamp() AS checked_at, a.revision,
                   COALESCE(m.id IS NOT NULL AND a.allowed AND c.enabled AND c.ingress
                       AND q.enabled AND q.authority AND k.enabled AND r.jti_sha256 IS NULL
                       AND v.iat>0 AND v.nbf=v.iat AND v.exp>v.iat AND v.exp-v.iat<=60
                       AND v.iat<=extract(epoch FROM statement_timestamp())+5
                       AND v.exp>extract(epoch FROM statement_timestamp())-5, FALSE) AS active
              FROM auth_authority_policy p
              LEFT JOIN members m ON m.id=?
              LEFT JOIN auth_member_access a ON a.member_id=m.id
              LEFT JOIN auth_authority_callers c ON c.caller_id=?
              LEFT JOIN auth_authority_callers q ON q.caller_id='trading-review-api'
              LEFT JOIN auth_authority_keys k ON k.issuer=? AND k.kid=?
              LEFT JOIN auth_authority_revocations r ON r.issuer=? AND r.jti_sha256=?
              CROSS JOIN (SELECT ?::bigint AS iat, ?::bigint AS nbf, ?::bigint AS exp) v
             WHERE p.singleton=1
        """.trimIndent()

        // Legacy reads keep their original SQL, including on an older authority schema.
        // Missing Book preparation fails closed rather than granting the new operation.
        private val ACCOUNT_CREATE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.account_create_allowed AND q.enabled AND q.authority",
        )

        private val BOOK_CREATE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.book_create_allowed AND q.enabled AND q.authority",
        )

        private val ACCOUNT_DELETE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.account_delete_allowed AND q.enabled AND q.authority",
        )

        private val BOOK_DELETE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.book_delete_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_CREATE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.import_create_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_SESSION_GET_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.import_session_get_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_SESSION_LIST_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.import_session_list_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_ARTIFACT_UPLOAD_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.import_artifact_upload_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_ARTIFACT_DELETE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.artifact_delete_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_VALIDATE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.import_validate_allowed AND q.enabled AND q.authority",
        )

        private val IMPORT_RETRY_SQL = coreOperation("import_retry_allowed")

        private val IMPORT_SESSION_DELETE_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.import_session_delete_allowed AND q.enabled AND q.authority",
        )

        private val BOOK_LIST_SQL = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.book_list_allowed AND q.enabled AND q.authority",
        )

        // Each analysis operation and LedgerRevision read has its own column, so a grant of one never opens another.
        private val ANALYSIS_ADMIT_SQL = coreOperation("analysis_admit_allowed")
        private val ANALYSIS_RUN_READ_SQL = coreOperation("analysis_run_read_allowed")
        private val ANALYSIS_RUNS_LIST_SQL = coreOperation("analysis_runs_list_allowed")
        private val ANALYSIS_REVIEW_READ_SQL = coreOperation("analysis_review_read_allowed")
        private val ANALYSIS_METRIC_READ_SQL = coreOperation("analysis_metric_read_allowed")
        private val ANALYSIS_METRIC_PAIRS_LIST_SQL = coreOperation("analysis_metric_pairs_list_allowed")
        private val ANALYSIS_REVIEW_UNITS_LIST_SQL = coreOperation("analysis_review_units_list_allowed")
        private val ANALYSIS_REVIEW_UNIT_READ_SQL = coreOperation("analysis_review_unit_read_allowed")
        private val ANALYSIS_REVIEW_UNIT_EVIDENCE_READ_SQL = coreOperation("analysis_review_unit_evidence_read_allowed")
        private val LEDGER_REVISION_READ_SQL = coreOperation("ledger_revision_read_allowed")
        private val LEDGER_REVISIONS_LIST_SQL = coreOperation("ledger_revisions_list_allowed")

        private fun coreOperation(column: String) = SQL.replace(
            "AND q.enabled AND q.authority",
            "AND c.caller_id='core-api' AND c.$column AND q.enabled AND q.authority",
        )
    }
}
