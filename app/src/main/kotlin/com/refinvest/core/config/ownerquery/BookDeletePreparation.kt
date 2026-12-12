package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueBookDeleteDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.BookDeleteHttpClient
import com.refinvest.core.tradingreview.application.book.delete.ProxyBookDeleteService
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.nio.file.Path
import java.time.Clock
import java.time.Duration

class PreparedBookDelete internal constructor(
    val proxy: ProxyBookDeleteUseCase,
    private val client: BookDeleteHttpClient,
) : AutoCloseable {
    override fun close() = client.close()
    fun close(timeout: Duration) = client.close(timeout)
    override fun toString() = "PreparedBookDelete(redacted)"
}

object BookDeletePreparation {
    fun prepare(path: Path, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration): PreparedBookDelete {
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
    ): PreparedBookDelete {
        val issuer = IssueBookDeleteDelegationService(member, snapshot.signer, clock)
        val delegation = OwnerQueryDelegationIssuer {
            try {
                val issued = issuer.execute()
                OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
            } catch (_: DelegationSigningException) {
                throw OwnerQueryDelegationUnavailable()
            }
        }

        budget.check()
        val client = BookDeleteHttpClient(snapshot.clientOptions)
        try {
            val proxy = ProxyBookDeleteService(delegation, client, snapshot.requestTimeout, clock)
            budget.check()
            return PreparedBookDelete(proxy, client)
        } catch (failure: Exception) {
            client.close()
            throw failure
        }
    }
}
