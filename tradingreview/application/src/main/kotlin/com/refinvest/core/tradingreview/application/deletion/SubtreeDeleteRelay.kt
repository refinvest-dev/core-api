package com.refinvest.core.tradingreview.application.deletion

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

internal class SubtreeDeleteRelay(
    private val issuer: OwnerQueryDelegationIssuer,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60))
    }

    fun execute(call: (OwnerQueryDelegation, Duration) -> SubtreeDeleteCall): SubtreeDeleteCall {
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

        return call(delegation, budget)
    }

    private fun failure(kind: OwnerMetadataFailure) = SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(kind))
}
