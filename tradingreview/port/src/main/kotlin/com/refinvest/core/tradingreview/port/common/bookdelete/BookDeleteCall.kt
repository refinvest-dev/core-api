package com.refinvest.core.tradingreview.port.common.bookdelete

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class BookDeleteCall(val result: CompletionStage<BookDeleteResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: BookDeleteResult): BookDeleteCall =
            BookDeleteCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
