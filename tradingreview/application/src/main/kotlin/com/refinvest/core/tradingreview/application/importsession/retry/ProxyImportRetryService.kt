package com.refinvest.core.tradingreview.application.importsession.retry

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ImportRetryProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.retry.ImportRetryGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Explicit proxy preparation keeps the signing and relay within the request budget. No Core transaction is held.
class ProxyImportRetryService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportRetryGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyImportRetryUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60)) { "Invalid Import retry budget" }
    }

    override fun execute(command: ImportRetryProxyCommand): ImportSessionRelayCall {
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

        return gateway.retry(
            ImportRetryGateway.Request(command.sessionId, command.idempotencyKey, command.traceParent, command.traceState),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(kind))
}
