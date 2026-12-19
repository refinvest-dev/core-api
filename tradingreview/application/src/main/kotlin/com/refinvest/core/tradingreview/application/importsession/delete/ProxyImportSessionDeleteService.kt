package com.refinvest.core.tradingreview.application.importsession.delete

import com.refinvest.core.tradingreview.application.deletion.SubtreeDeleteRelay
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ImportSessionDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.delete.ImportSessionDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import java.time.Clock
import java.time.Duration

class ProxyImportSessionDeleteService(
    issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportSessionDeleteGateway,
    requestTimeout: Duration,
    clock: Clock,
    nanoTime: () -> Long = System::nanoTime,
) : ProxyImportSessionDeleteUseCase {
    private val relay = SubtreeDeleteRelay(issuer, requestTimeout, clock, nanoTime)

    override fun execute(command: ImportSessionDeleteProxyCommand): SubtreeDeleteCall = relay.execute { delegation, budget ->
        val request = ImportSessionDeleteGateway.Request(command.sessionId, command.idempotencyKey, command.traceParent, command.traceState)
        gateway.delete(request, delegation, budget)
    }
}
