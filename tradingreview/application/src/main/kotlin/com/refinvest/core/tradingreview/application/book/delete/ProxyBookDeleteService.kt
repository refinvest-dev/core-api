package com.refinvest.core.tradingreview.application.book.delete

import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteCall
import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.book.delete.BookDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.book.delete.BookDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class ProxyBookDeleteService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: BookDeleteGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyBookDeleteUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60))
    }

    override fun execute(command: BookDeleteProxyCommand): BookDeleteCall {
        val started = nanoTime()
        val delegation = try {
            issuer.issue()
        } catch (_: OwnerQueryDelegationUnavailable) {
            return failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }

        val elapsed = nanoTime() - started
        val remaining = requestTimeout.minusNanos(elapsed.coerceAtLeast(0))
        val budget = minOf(remaining, Duration.between(clock.instant(), delegation.expiresAt))
        if (elapsed < 0 || budget <= Duration.ZERO) {
            return failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        }

        return gateway.delete(
            BookDeleteGateway.Request(command.bookId, command.idempotencyKey, command.traceParent, command.traceState),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = BookDeleteCall.completed(BookDeleteResult.Failure(kind))
}
