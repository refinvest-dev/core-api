package com.refinvest.core.tradingreview.application.importsession.list

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionListCall
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ImportSessionListProxyQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.list.ImportSessionListGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class ProxyImportSessionListService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportSessionListGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyImportSessionListUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60))
    }

    override fun execute(query: ImportSessionListProxyQuery): ImportSessionListCall {
        if (query.bookId <= 0 || query.page < 0 || query.size !in 1..100) {
            return ImportSessionListCall.failed(OwnerMetadataFailure.INVALID_REQUEST)
        }

        // Resolve and sign the authenticated principal before leaving the request thread.
        val started = nanoTime()
        val delegation = try {
            issuer.issue()
        } catch (_: OwnerQueryDelegationUnavailable) {
            return ImportSessionListCall.failed(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }
        val elapsed = nanoTime() - started
        val budget = minOf(
            requestTimeout.minusNanos(elapsed.coerceAtLeast(0)),
            Duration.between(clock.instant(), delegation.expiresAt),
        )
        if (elapsed < 0 || budget <= Duration.ZERO) {
            return ImportSessionListCall.failed(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        }

        val request = ImportSessionListGateway.Request(query.bookId, query.page, query.size, query.traceParent, query.traceState)
        return gateway.list(request, delegation, budget)
    }
}
