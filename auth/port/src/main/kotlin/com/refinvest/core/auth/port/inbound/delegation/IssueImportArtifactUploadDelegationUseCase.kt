package com.refinvest.core.auth.port.inbound.delegation

fun interface IssueImportArtifactUploadDelegationUseCase {
    fun execute(): OwnerQueryDelegationResult
}
