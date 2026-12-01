package com.refinvest.core.tradingreview.port.inbound.importsession.create

class ImportCreateProxyCommand(
    val bookId: Long,
    val body: ByteArray,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "ImportCreateProxyCommand(redacted)"
}
