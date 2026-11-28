package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueAccountListDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.AccountListHttpClient
import com.refinvest.core.tradingreview.application.ownerquery.ProxyAccountListService
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

class PreparedAccountList internal constructor(
    execute: ProxyAccountListUseCase,
    private val client: AccountListHttpClient,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    val proxy = ProxyAccountListUseCase { query ->
        if (closed.get()) AccountListCall.completed(AccountListResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
        else execute.execute(query)
    }

    // Owner must stop admission and drain/join callers first. This capability owns no datasource.
    override fun close() {
        if (closed.compareAndSet(false, true)) client.close()
    }

    fun close(timeout: Duration) {
        require(timeout >= Duration.ZERO && timeout <= Duration.ofSeconds(60))
        if (closed.compareAndSet(false, true)) client.close(timeout)
    }

    override fun toString(): String = "PreparedAccountList(redacted)"
}

// Explicit preparation only. No Bean, flag inheritance, environment lookup, readiness, or Main route activation.
object AccountListPreparation {
    fun prepare(path: Path, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration): PreparedAccountList {
        val budget = PreparationBudget(timeout, System::nanoTime)
        val bytes = OwnerQuerySnapshotFile.read(path, budget)
        val snapshot = try {
            OwnerQuerySnapshot.decode(bytes, budget)
        } finally {
            bytes.fill(0)
        }

        return fromSnapshot(snapshot, member, clock, budget)
    }

    internal fun fromSnapshot(
        snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
        checkAfter: Boolean = true,
    ): PreparedAccountList {
        var client: AccountListHttpClient? = null
        try {
            budget.check()
            val issuer = IssueAccountListDelegationService(member, snapshot.signer, clock)
            val delegation = OwnerQueryDelegationIssuer {
                try {
                    val issued = issuer.execute()
                    OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
                } catch (_: DelegationSigningException) {
                    throw OwnerQueryDelegationUnavailable()
                }
            }

            client = AccountListHttpClient(snapshot.clientOptions)
            val proxy = ProxyAccountListService(delegation, client, snapshot.requestTimeout, clock)
            // A shared owner checks after resource transfer so one cleanup budget covers both clients.
            if (checkAfter) budget.check()

            return PreparedAccountList(proxy, client)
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
