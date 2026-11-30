package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueAccountCreateDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
