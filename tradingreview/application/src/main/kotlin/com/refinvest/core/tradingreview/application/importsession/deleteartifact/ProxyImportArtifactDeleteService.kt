package com.refinvest.core.tradingreview.application.importsession.deleteartifact

import com.refinvest.core.tradingreview.application.deletion.SubtreeDeleteRelay
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ImportArtifactDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.deleteartifact.ImportArtifactDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import java.time.Clock
import java.time.Duration

class ProxyImportArtifactDeleteService(
    issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportArtifactDeleteGateway,
    requestTimeout: Duration,
    clock: Clock,
    nanoTime: () -> Long = System::nanoTime,
) : ProxyImportArtifactDeleteUseCase {
    private val relay = SubtreeDeleteRelay(issuer, requestTimeout, clock, nanoTime)

    override fun execute(command: ImportArtifactDeleteProxyCommand): SubtreeDeleteCall = relay.execute { delegation, budget ->
        val request = ImportArtifactDeleteGateway.Request(command.artifactId, command.idempotencyKey, command.traceParent, command.traceState)
        gateway.delete(request, delegation, budget)
    }
}
