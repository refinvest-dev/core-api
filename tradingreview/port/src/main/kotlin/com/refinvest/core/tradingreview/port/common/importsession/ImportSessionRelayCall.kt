package com.refinvest.core.tradingreview.port.common.importsession

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class ImportSessionRelayCall(val result: CompletionStage<ImportSessionRelayResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: ImportSessionRelayResult): ImportSessionRelayCall =
            ImportSessionRelayCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
