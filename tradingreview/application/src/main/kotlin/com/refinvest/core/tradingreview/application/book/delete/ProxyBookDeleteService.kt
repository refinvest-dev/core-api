package com.refinvest.core.tradingreview.application.book.delete

import com.refinvest.core.tradingreview.application.deletion.SubtreeDeleteRelay
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.inbound.book.delete.BookDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.book.delete.BookDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import java.time.Clock
import java.time.Duration

class ProxyBookDeleteService(
    issuer: OwnerQueryDelegationIssuer,
    private val gateway: BookDeleteGateway,
    requestTimeout: Duration,
    clock: Clock,
    nanoTime: () -> Long = System::nanoTime,
) : ProxyBookDeleteUseCase {
    private val relay = SubtreeDeleteRelay(issuer, requestTimeout, clock, nanoTime)

    override fun execute(command: BookDeleteProxyCommand): SubtreeDeleteCall = relay.execute { delegation, budget ->
        val request = BookDeleteGateway.Request(command.bookId, command.idempotencyKey, command.traceParent, command.traceState)
        gateway.delete(request, delegation, budget)
    }
}
