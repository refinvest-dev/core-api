package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueAccountListDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
