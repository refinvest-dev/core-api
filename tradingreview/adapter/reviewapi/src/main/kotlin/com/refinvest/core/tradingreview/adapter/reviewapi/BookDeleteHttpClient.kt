package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteCall
import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.book.delete.BookDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class BookDeleteHttpClient(options: OwnerMetadataHttpOptions) : BookDeleteGateway, AutoCloseable {
    init {
        val retry = System.getProperty("jdk.httpclient.enableAllMethodRetry")
        require(retry != "" && !retry.equals("true", ignoreCase = true)) { "Automatic write retries are disabled for Book deletion" }
    }

    private val transport = OwnerQueryHttpTransport<BookDeleteResult>(options, BookDeleteResult::Failure)
    private val decoder = BookDeleteResponseDecoder()

    override fun delete(request: BookDeleteGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): BookDeleteCall {
        if (request.bookId <= 0 || !keyPattern.matches(request.idempotencyKey)) {
            return BookDeleteCall.completed(BookDeleteResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            "/internal/trading-review/v1/books/${request.bookId}", request.traceParent, request.traceState,
            delegation, budget, OwnerResponseFraming.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder -> builder.header("Idempotency-Key", request.idempotencyKey).DELETE() },
        ) { status, body, trace, cancelled ->
            decoder.decode(status, body, trace, request.bookId, cancelled)
        }

        return BookDeleteCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
