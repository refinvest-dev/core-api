package com.refinvest.core.tradingreview.port.common.analysis

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class AnalysisRelayCall(val result: CompletionStage<AnalysisRelayResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: AnalysisRelayResult): AnalysisRelayCall =
            AnalysisRelayCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
