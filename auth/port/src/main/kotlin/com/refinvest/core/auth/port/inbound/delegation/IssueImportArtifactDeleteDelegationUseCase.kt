package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportArtifactDeleteDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
