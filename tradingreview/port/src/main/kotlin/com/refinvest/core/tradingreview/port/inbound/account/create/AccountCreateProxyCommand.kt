package com.refinvest.core.tradingreview.port.inbound.account.create

class AccountCreateProxyCommand(
    val venue: String,
    val displayName: String,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "AccountCreateProxyCommand(redacted)"
}
