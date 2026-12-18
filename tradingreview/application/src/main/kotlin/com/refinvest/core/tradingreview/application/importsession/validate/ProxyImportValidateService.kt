package com.refinvest.core.tradingreview.application.importsession.validate

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ImportValidateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.validate.ImportValidateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Explicit proxy preparation keeps the signing and relay within the request budget. No Core transaction is held.
class ProxyImportValidateService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportValidateGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyImportValidateUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60)) { "Invalid Import validation budget" }
    }

    override fun execute(command: ImportValidateProxyCommand): ImportSessionRelayCall {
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

        return gateway.validate(
            ImportValidateGateway.Request(command.sessionId, command.body, command.idempotencyKey, command.traceParent, command.traceState),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(kind))
}
