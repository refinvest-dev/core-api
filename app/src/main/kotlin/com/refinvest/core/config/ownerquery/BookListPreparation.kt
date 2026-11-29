package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueBookListDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.BookListHttpClient
import com.refinvest.core.tradingreview.application.ownerquery.ProxyBookListService
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

class PreparedBookList internal constructor(
    execute: ProxyBookListUseCase,
    private val client: BookListHttpClient,
) : AutoCloseable {
    private val closed = AtomicBoolean()
    val proxy = ProxyBookListUseCase { query ->
        if (closed.get()) BookListCall.completed(BookListResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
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

    override fun toString(): String = "PreparedBookList(redacted)"
}

// Explicit preparation only. No Bean, flag inheritance, environment lookup, readiness, or Main route activation.
object BookListPreparation {
    fun prepare(path: Path, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration): PreparedBookList {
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
    ): PreparedBookList {
        var client: BookListHttpClient? = null
        try {
            budget.check()
            val issuer = IssueBookListDelegationService(member, snapshot.signer, clock)
            val delegation = OwnerQueryDelegationIssuer {
                try {
                    val issued = issuer.execute()
                    OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
                } catch (_: DelegationSigningException) {
                    throw OwnerQueryDelegationUnavailable()
                }
            }

            client = BookListHttpClient(snapshot.clientOptions)
            val proxy = ProxyBookListService(delegation, client, snapshot.requestTimeout, clock)
            if (checkAfter) budget.check()

            return PreparedBookList(proxy, client)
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
