package com.refinvest.core.tradingreview.application.ledgerrevision.list

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.LedgerRevisionListProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.list.LedgerRevisionListGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class ProxyLedgerRevisionListService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: LedgerRevisionListGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyLedgerRevisionListUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60))
    }

    override fun execute(query: LedgerRevisionListProxyQuery): StagedRelayCall {
        if (query.bookId <= 0 || query.page < 0 || query.size !in 1..100) {
            return StagedRelayCall.failed(OwnerMetadataFailure.INVALID_REQUEST)
        }

        // Resolve and sign the authenticated principal before leaving the request thread.
        val started = nanoTime()
        val delegation = try {
            issuer.issue()
        } catch (_: OwnerQueryDelegationUnavailable) {
            return StagedRelayCall.failed(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }
        val elapsed = nanoTime() - started
        val budget = minOf(
            requestTimeout.minusNanos(elapsed.coerceAtLeast(0)),
            Duration.between(clock.instant(), delegation.expiresAt),
        )
        if (elapsed < 0 || budget <= Duration.ZERO) {
            return StagedRelayCall.failed(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        }

        val request = LedgerRevisionListGateway.Request(query.bookId, query.page, query.size, query.traceParent, query.traceState)
        return gateway.list(request, delegation, budget)
    }
}
