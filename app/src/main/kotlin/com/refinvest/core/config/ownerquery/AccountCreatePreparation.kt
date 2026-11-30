package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueAccountCreateDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.AccountCreateHttpClient
import com.refinvest.core.tradingreview.application.account.create.ProxyAccountCreateService
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

class PreparedAccountCreate internal constructor(
    execute: ProxyAccountCreateUseCase,
    private val client: AccountCreateHttpClient,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    val proxy = ProxyAccountCreateUseCase { query ->
        if (closed.get()) AccountCreateCall.completed(AccountCreateResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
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

    override fun toString(): String = "PreparedAccountCreate(redacted)"
}

// Explicit preparation only. No Bean, flag inheritance, environment lookup, readiness, or Main route activation.
object AccountCreatePreparation {
    fun prepare(path: Path, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration): PreparedAccountCreate {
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
    ): PreparedAccountCreate {
        var client: AccountCreateHttpClient? = null
        try {
            budget.check()
            val issuer = IssueAccountCreateDelegationService(member, snapshot.signer, clock)
            val delegation = OwnerQueryDelegationIssuer {
                try {
                    val issued = issuer.execute()
                    OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
                } catch (_: DelegationSigningException) {
                    throw OwnerQueryDelegationUnavailable()
                }
            }

            client = AccountCreateHttpClient(snapshot.clientOptions)
            val proxy = ProxyAccountCreateService(delegation, client, snapshot.requestTimeout, clock)
            if (checkAfter) budget.check()

            return PreparedAccountCreate(proxy, client)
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
