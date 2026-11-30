package com.refinvest.core.tradingreview.port.inbound.book.create

class BookCreateProxyCommand(
    val accountId: Long,
    val displayName: String,
    val productFamily: String,
    val positionMode: String,
    val settlementAsset: String,
    val reviewTimezone: String,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "BookCreateProxyCommand(redacted)"
}
