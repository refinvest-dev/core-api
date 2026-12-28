package com.refinvest.core.tradingreview.application.ledgerrevision.get

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayCall
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.LedgerRevisionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.get.LedgerRevisionGetGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class ProxyLedgerRevisionGetService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: LedgerRevisionGetGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyLedgerRevisionGetUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60))
    }

    override fun execute(query: LedgerRevisionGetProxyQuery): LedgerRevisionRelayCall {
        if (!idPattern.matches(query.ledgerRevisionId)) return failure(OwnerMetadataFailure.INVALID_REQUEST)

        // Resolve and sign the authenticated principal before leaving the request thread.
        val started = nanoTime()
        val delegation = try {
            issuer.issue()
        } catch (_: OwnerQueryDelegationUnavailable) {
            return failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }
        val elapsed = nanoTime() - started
        val budget = minOf(
            requestTimeout.minusNanos(elapsed.coerceAtLeast(0)),
            Duration.between(clock.instant(), delegation.expiresAt),
        )
        if (elapsed < 0 || budget <= Duration.ZERO) {
            return failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        }

        val request = LedgerRevisionGetGateway.Request(query.ledgerRevisionId, query.traceParent, query.traceState)
        return gateway.get(request, delegation, budget)
    }

    private fun failure(kind: OwnerMetadataFailure) = LedgerRevisionRelayCall.completed(LedgerRevisionRelayResult.Failure(kind))

    private companion object {
        val idPattern = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
