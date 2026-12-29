package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportRetryDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
