package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.AccountListReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class AccountListHttpClient(options: OwnerMetadataHttpOptions) : AccountListReader, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<AccountListResult>(options, AccountListResult::Failure)
    private val decoder = AccountListResponseDecoder()

    override fun read(query: AccountListReader.Request, delegation: OwnerQueryDelegation, budget: Duration): AccountListCall {
        if (query.page < 0 || query.size !in 1..100) {
            return AccountListCall.completed(AccountListResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            "/internal/trading-review/v1/accounts?page=${query.page}&size=${query.size}", query.traceParent, query.traceState,
            delegation, budget, 2L shl 20, decoder::checkHeaders,
        ) { status, body, trace, cancelled -> decoder.decode(status, body, query, trace, cancelled) }

        return AccountListCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
