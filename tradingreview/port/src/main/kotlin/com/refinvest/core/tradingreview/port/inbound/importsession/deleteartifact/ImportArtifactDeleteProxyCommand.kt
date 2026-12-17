package com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact

class ImportArtifactDeleteProxyCommand(
    val artifactId: Long,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "ImportArtifactDeleteProxyCommand(redacted)"
}
