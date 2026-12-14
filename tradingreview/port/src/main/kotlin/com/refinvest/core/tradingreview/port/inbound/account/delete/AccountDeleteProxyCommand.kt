package com.refinvest.core.tradingreview.port.inbound.account.delete

class AccountDeleteProxyCommand(
    val accountId: Long,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "AccountDeleteProxyCommand(redacted)"
}
