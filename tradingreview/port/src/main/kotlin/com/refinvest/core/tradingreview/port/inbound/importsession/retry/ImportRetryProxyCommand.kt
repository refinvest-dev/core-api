package com.refinvest.core.tradingreview.port.inbound.importsession.retry

// A retry has no body: the target is the path Session and its stored input, versions and terms.
class ImportRetryProxyCommand(
    val sessionId: Long,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "ImportRetryProxyCommand(redacted)"
}
