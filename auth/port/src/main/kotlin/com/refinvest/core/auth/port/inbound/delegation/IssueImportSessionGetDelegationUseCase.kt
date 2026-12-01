package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportSessionGetDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
