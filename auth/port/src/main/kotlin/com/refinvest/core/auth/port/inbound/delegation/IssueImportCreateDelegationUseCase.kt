package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportCreateDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
