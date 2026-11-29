package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.BookListReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class BookListHttpClient(options: OwnerMetadataHttpOptions) : BookListReader, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<BookListResult>(options, BookListResult::Failure)
    private val decoder = BookListResponseDecoder()

    override fun read(query: BookListReader.Request, delegation: OwnerQueryDelegation, budget: Duration): BookListCall {
        if (query.accountId <= 0 || query.page < 0 || query.size !in 1..100) {
            return BookListCall.completed(BookListResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            "/internal/trading-review/v1/accounts/${query.accountId}/books?page=${query.page}&size=${query.size}", query.traceParent, query.traceState,
            delegation, budget, 2L shl 20, decoder::checkHeaders,
        ) { status, body, trace, cancelled -> decoder.decode(status, body, query, trace, cancelled) }

        return BookListCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
