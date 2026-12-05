package com.refinvest.core.tradingreview.application.importsession.upload

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ImportArtifactUploadProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.upload.ImportArtifactUploadGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class ProxyImportArtifactUploadService(
    private val issuer: OwnerQueryDelegationIssuer,
    private val gateway: ImportArtifactUploadGateway,
    private val requestTimeout: Duration,
    private val clock: Clock,
    private val nanoTime: () -> Long = System::nanoTime,
) : ProxyImportArtifactUploadUseCase {
    init {
        require(requestTimeout > Duration.ZERO && requestTimeout <= Duration.ofSeconds(60))
    }

    override fun execute(command: ImportArtifactUploadProxyCommand): ImportSessionRelayCall {
        val started = nanoTime()
        val delegation = try {
            issuer.issue()
        } catch (_: OwnerQueryDelegationUnavailable) {
            return failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }

        val elapsed = nanoTime() - started
        val budget = requestTimeout.minusNanos(elapsed.coerceAtLeast(0))
        if (elapsed < 0 || budget <= Duration.ZERO || !clock.instant().isBefore(delegation.expiresAt)) {
            return failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        }

        return gateway.upload(
            ImportArtifactUploadGateway.Request(
                command.sessionId, command.contentType, command.idempotencyKey, command.traceParent, command.traceState, command.body,
            ),
            delegation, budget,
        )
    }

    private fun failure(kind: OwnerMetadataFailure) = ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(kind))
}
