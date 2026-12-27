package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueAnalysisDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisHttpClient
import com.refinvest.core.tradingreview.application.analysis.relay.ProxyAnalysisService
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/** One selected analysis operation. It owns its client and no datasource. */
class PreparedAnalysis internal constructor(
    val operation: AnalysisOperation,
    execute: ProxyAnalysisUseCase,
    private val client: AnalysisHttpClient,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    val proxy = ProxyAnalysisUseCase { command ->
        if (closed.get()) AnalysisRelayCall.completed(AnalysisRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
        else execute.execute(command)
    }

    // Owner must stop admission and drain/join callers first.
    override fun close() {
        if (closed.compareAndSet(false, true)) client.close()
    }

    fun close(timeout: Duration) {
        require(timeout >= Duration.ZERO && timeout <= Duration.ofSeconds(60))
        if (closed.compareAndSet(false, true)) client.close(timeout)
    }

    override fun toString(): String = "PreparedAnalysis(redacted)"
}

// Explicit preparation only. An operation is delegated with its own profile; selecting one never prepares or widens another.
object AnalysisPreparation {
    internal fun fromSnapshot(
        operation: AnalysisOperation, snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
    ): PreparedAnalysis {
        budget.check()
        val issuer = IssueAnalysisDelegationService(profile(operation), member, snapshot.signer, clock)
        val delegation = OwnerQueryDelegationIssuer {
            try {
                val issued = issuer.execute()
                OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
            } catch (_: DelegationSigningException) {
                throw OwnerQueryDelegationUnavailable()
            }
        }

        // The client is the only resource and the last step that can fail before it is owned.
        val client = AnalysisHttpClient(snapshot.clientOptions, operation)
        return PreparedAnalysis(operation, ProxyAnalysisService(operation, delegation, client, snapshot.requestTimeout, clock), client)
    }

    private fun profile(operation: AnalysisOperation) = when (operation) {
        AnalysisOperation.ADMIT -> OwnerQueryDelegationProfile.ANALYSIS_ADMIT
        AnalysisOperation.RUN_READ -> OwnerQueryDelegationProfile.ANALYSIS_RUN_READ
        AnalysisOperation.RUNS_LIST -> OwnerQueryDelegationProfile.ANALYSIS_RUNS_LIST
        AnalysisOperation.REVIEW_READ -> OwnerQueryDelegationProfile.ANALYSIS_REVIEW_READ
        AnalysisOperation.METRIC_READ -> OwnerQueryDelegationProfile.ANALYSIS_METRIC_READ
        AnalysisOperation.METRIC_PAIRS_LIST -> OwnerQueryDelegationProfile.ANALYSIS_METRIC_PAIRS_LIST
        AnalysisOperation.REVIEW_UNITS_LIST -> OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNITS_LIST
        AnalysisOperation.REVIEW_UNIT_READ -> OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_READ
        AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ -> OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_EVIDENCE_READ
    }
}
