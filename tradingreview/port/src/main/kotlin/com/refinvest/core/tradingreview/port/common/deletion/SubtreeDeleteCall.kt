package com.refinvest.core.tradingreview.port.common.deletion

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class SubtreeDeleteCall(val result: CompletionStage<SubtreeDeleteResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: SubtreeDeleteResult): SubtreeDeleteCall =
            SubtreeDeleteCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
