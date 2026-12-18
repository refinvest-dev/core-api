package com.refinvest.core.tradingreview.port.inbound.importsession.validate

// body is the already structure-checked public JSON object ({} or one targetVersionSet member), forwarded byte for byte.
class ImportValidateProxyCommand(
    val sessionId: Long,
    val body: ByteArray,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "ImportValidateProxyCommand(redacted)"
}
