package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueLedgerDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
