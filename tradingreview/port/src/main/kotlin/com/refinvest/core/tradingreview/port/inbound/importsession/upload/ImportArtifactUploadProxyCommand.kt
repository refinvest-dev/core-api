package com.refinvest.core.tradingreview.port.inbound.importsession.upload

import java.nio.ByteBuffer
import java.util.concurrent.Flow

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
