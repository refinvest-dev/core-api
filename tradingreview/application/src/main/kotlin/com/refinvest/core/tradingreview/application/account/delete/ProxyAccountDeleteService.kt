package com.refinvest.core.tradingreview.application.account.delete

import com.refinvest.core.tradingreview.application.deletion.SubtreeDeleteRelay
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.inbound.account.delete.AccountDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.account.delete.AccountDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import java.time.Clock
import java.time.Duration

class ProxyAccountDeleteService(
    issuer: OwnerQueryDelegationIssuer,
    private val gateway: AccountDeleteGateway,
    requestTimeout: Duration,
    clock: Clock,
    nanoTime: () -> Long = System::nanoTime,
) : ProxyAccountDeleteUseCase {
    private val relay = SubtreeDeleteRelay(issuer, requestTimeout, clock, nanoTime)

    override fun execute(command: AccountDeleteProxyCommand): SubtreeDeleteCall = relay.execute { delegation, budget ->
        val request = AccountDeleteGateway.Request(command.accountId, command.idempotencyKey, command.traceParent, command.traceState)
        gateway.delete(request, delegation, budget)
    }
}
