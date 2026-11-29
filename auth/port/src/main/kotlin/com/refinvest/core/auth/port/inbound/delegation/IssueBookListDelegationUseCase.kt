package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueBookListDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
