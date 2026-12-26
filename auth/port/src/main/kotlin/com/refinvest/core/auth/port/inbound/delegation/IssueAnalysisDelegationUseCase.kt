package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueAnalysisDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
