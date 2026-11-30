package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueBookCreateDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
