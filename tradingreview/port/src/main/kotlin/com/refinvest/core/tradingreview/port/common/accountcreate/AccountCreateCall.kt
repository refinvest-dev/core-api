package com.refinvest.core.tradingreview.port.common.accountcreate

import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class AccountCreateCall(val result: CompletionStage<AccountCreateResult>, val timeout: Duration, private val cancelRequest: () -> Unit) {
    fun cancel() = cancelRequest()

    companion object {
        fun completed(result: AccountCreateResult): AccountCreateCall =
            AccountCreateCall(CompletableFuture.completedFuture(result), Duration.ofMillis(1)) {}
    }
}
