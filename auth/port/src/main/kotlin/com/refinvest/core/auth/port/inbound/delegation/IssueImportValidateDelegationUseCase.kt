package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportValidateDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
