package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportSessionDeleteDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
