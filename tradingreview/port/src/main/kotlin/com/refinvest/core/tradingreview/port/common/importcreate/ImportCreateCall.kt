package com.refinvest.core.tradingreview.port.common.importcreate

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class ImportCreateCall(val result: CompletionStage<ImportCreateResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: ImportCreateResult): ImportCreateCall =
            ImportCreateCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
