package com.refinvest.core.tradingreview.port.common.ownerquery

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class BookListCall(val result: CompletionStage<BookListResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: BookListResult): BookListCall =
            BookListCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
