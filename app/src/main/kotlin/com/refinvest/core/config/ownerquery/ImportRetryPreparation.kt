package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueImportRetryDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportRetryHttpClient
import com.refinvest.core.tradingreview.application.importsession.retry.ProxyImportRetryService
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

class PreparedImportRetry internal constructor(
    execute: ProxyImportRetryUseCase,
    private val client: ImportRetryHttpClient,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    val proxy = ProxyImportRetryUseCase { command ->
        if (closed.get()) ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
        else execute.execute(command)
    }

    // Owner must stop admission and drain/join callers first. This capability owns no datasource.
    override fun close() {
        if (closed.compareAndSet(false, true)) client.close()
    }

    fun close(timeout: Duration) {
        require(timeout >= Duration.ZERO && timeout <= Duration.ofSeconds(60))
        if (closed.compareAndSet(false, true)) client.close(timeout)
    }

    override fun toString(): String = "PreparedImportRetry(redacted)"
}

// Explicit preparation only. Uses the dedicated retry delegation (`trading-review:import:retry`) and nothing else:
// no other operation's issuer, flag, credential grant or Worker setting selects or widens it, Validate included.
object ImportRetryPreparation {
    internal fun fromSnapshot(
        snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
    ): PreparedImportRetry {
        var client: ImportRetryHttpClient? = null
        try {
            budget.check()
            val issuer = IssueImportRetryDelegationService(member, snapshot.signer, clock)
            val delegation = OwnerQueryDelegationIssuer {
                try {
                    val issued = issuer.execute()
                    OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
                } catch (_: DelegationSigningException) {
                    throw OwnerQueryDelegationUnavailable()
                }
            }

            client = ImportRetryHttpClient(snapshot.clientOptions)
            val proxy = ProxyImportRetryService(delegation, client, snapshot.requestTimeout, clock)

            return PreparedImportRetry(proxy, client)
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()

            try {
                client?.close()
            } catch (cleanup: Exception) {
                if (cleanup is InterruptedException) Thread.currentThread().interrupt()
                throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CLEANUP)
            }

            if (error is OwnerQueryPreparationException) throw OwnerQueryPreparationException(error.stage)
            throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES)
        }
    }
}
