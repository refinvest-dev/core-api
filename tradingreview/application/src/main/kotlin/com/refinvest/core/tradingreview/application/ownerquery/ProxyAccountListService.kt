package com.refinvest.core.tradingreview.application.ownerquery

import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.AccountListReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Explicit Core boundary preparation. No legacy business Get, persistence or transaction is involved.
class ProxyAccountListService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val reader: AccountListReader,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyAccountListUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60)) { "Invalid owner query budget" }
    }

    override fun execute(query: AccountListQuery): AccountListCall {
        if (query.page < 0 || query.size !in 1..100) {
            return failure(OwnerMetadataFailure.INVALID_REQUEST)
        }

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

        return reader.read(
            AccountListReader.Request(query.page, query.size, query.traceParent, query.traceState), delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = AccountListCall.completed(AccountListResult.Failure(kind))
}
