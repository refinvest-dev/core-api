package com.refinvest.core.tradingreview.application.importsession.get

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ImportSessionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.get.ImportSessionGetGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Explicit proxy preparation keeps the signing and relay within the request budget.
class ProxyImportSessionGetService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportSessionGetGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyImportSessionGetUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60)) { "Invalid Import lookup budget" }
    }

    override fun execute(query: ImportSessionGetProxyQuery): ImportSessionRelayCall {
        val started = nanoTime()
        val delegation = try {
            issuer.issue()
        } catch (_: OwnerQueryDelegationUnavailable) {
            return failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }

        val elapsed = nanoTime() - started
        val remaining = requestTimeout.minusNanos(elapsed.coerceAtLeast(0))
        val tokenBudget = Duration.between(clock.instant(), delegation.expiresAt)
        val budget = minOf(remaining, tokenBudget)
        if (elapsed < 0 || budget <= Duration.ZERO) {
            return failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        }

        return gateway.get(
            ImportSessionGetGateway.Request(
                query.sessionId, query.traceParent, query.traceState,
            ),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(kind))
}
