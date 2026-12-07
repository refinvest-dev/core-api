package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueBookDeleteDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
