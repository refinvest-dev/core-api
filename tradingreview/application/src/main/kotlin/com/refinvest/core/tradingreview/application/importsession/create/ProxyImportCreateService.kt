package com.refinvest.core.tradingreview.application.importsession.create

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ImportCreateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.create.ImportCreateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Explicit proxy preparation keeps the signing and relay within the request budget.
class ProxyImportCreateService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportCreateGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyImportCreateUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60)) { "Invalid Import creation budget" }
    }

    override fun execute(command: ImportCreateProxyCommand): ImportSessionRelayCall {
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

        return gateway.create(
            ImportCreateGateway.Request(
                command.bookId, command.body, command.idempotencyKey, command.traceParent, command.traceState,
            ),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(kind))
}
