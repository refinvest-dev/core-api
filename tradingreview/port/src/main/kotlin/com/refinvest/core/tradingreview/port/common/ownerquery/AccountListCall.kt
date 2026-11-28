package com.refinvest.core.tradingreview.port.common.ownerquery

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class AccountListCall(val result: CompletionStage<AccountListResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: AccountListResult): AccountListCall =
            AccountListCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
