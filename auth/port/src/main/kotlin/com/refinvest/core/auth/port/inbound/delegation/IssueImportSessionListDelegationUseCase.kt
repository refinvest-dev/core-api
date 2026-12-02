package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportSessionListDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
