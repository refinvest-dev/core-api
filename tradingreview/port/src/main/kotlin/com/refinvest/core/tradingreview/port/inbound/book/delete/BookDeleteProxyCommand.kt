package com.refinvest.core.tradingreview.port.inbound.book.delete

class BookDeleteProxyCommand(
    val bookId: Long,
    val idempotencyKey: String,
    val traceParent: String?,
    val traceState: String?,
) {
    override fun toString() = "BookDeleteProxyCommand(redacted)"
}
