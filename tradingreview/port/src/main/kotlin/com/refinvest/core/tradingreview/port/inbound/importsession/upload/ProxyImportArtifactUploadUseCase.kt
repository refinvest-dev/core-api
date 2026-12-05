package com.refinvest.core.tradingreview.port.inbound.importsession.upload

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import java.nio.ByteBuffer
import java.util.concurrent.Flow

fun interface ProxyImportArtifactUploadUseCase {
    fun execute(command: ImportArtifactUploadProxyCommand): ImportSessionRelayCall
}

class ImportArtifactUploadProxyCommand(
    val sessionId: Long,
    val contentType: String,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
    val body: Flow.Publisher<ByteBuffer>,
) {
    override fun toString() = "ImportArtifactUploadProxyCommand(redacted)"
}
