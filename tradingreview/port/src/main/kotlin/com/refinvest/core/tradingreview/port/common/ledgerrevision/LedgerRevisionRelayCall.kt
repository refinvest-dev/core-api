package com.refinvest.core.tradingreview.port.common.ledgerrevision

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class LedgerRevisionRelayCall(val result: CompletionStage<LedgerRevisionRelayResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: LedgerRevisionRelayResult): LedgerRevisionRelayCall =
            LedgerRevisionRelayCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
