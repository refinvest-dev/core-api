package com.refinvest.core.tradingreview.port.inbound.importsession.delete

class ImportSessionDeleteProxyCommand(
    val sessionId: Long,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "ImportSessionDeleteProxyCommand(redacted)"
}
