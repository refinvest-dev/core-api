package com.refinvest.core.tradingreview.port.common.bookcreate

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class BookCreateCall(val result: CompletionStage<BookCreateResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: BookCreateResult): BookCreateCall =
            BookCreateCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
