package com.refinvest.core.tradingreview.application.book.create

import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.book.create.BookCreateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.outbound.book.create.BookCreateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Explicit proxy preparation keeps the signing and relay within the request budget.
class ProxyBookCreateService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: BookCreateGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyBookCreateUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60)) { "Invalid Book creation budget" }
    }

    override fun execute(command: BookCreateProxyCommand): BookCreateCall {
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
            BookCreateGateway.Request(
                command.accountId, command.displayName, command.productFamily, command.positionMode,
                command.settlementAsset, command.reviewTimezone, command.idempotencyKey, command.traceParent, command.traceState,
            ),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = BookCreateCall.completed(BookCreateResult.Failure(kind))
}
