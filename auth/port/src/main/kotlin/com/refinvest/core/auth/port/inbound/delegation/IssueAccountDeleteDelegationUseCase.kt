package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueAccountDeleteDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
