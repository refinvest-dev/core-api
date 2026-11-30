package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.book.create.BookCreateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.io.ByteArrayOutputStream
import java.time.Duration
import tools.jackson.core.json.JsonFactory

class BookCreateHttpClient(options: OwnerMetadataHttpOptions) : BookCreateGateway, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<BookCreateResult>(options, BookCreateResult::Failure)
    private val decoder = BookCreateResponseDecoder()
    private val json = JsonFactory.builder().build()

    override fun create(request: BookCreateGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): BookCreateCall {
        if (request.accountId <= 0 || request.displayName.length !in 1..100 || '\u0000' in request.displayName ||
            !Charsets.UTF_8.newEncoder().canEncode(request.displayName) || request.productFamily != "LINEAR_PERPETUAL" ||
            request.positionMode != "ONE_WAY" || request.settlementAsset != "USDT" ||
            request.reviewTimezone.length !in 1..MAX_REQUEST_BYTES || request.reviewTimezone.isBlank() ||
            '\u0000' in request.reviewTimezone || !Charsets.UTF_8.newEncoder().canEncode(request.reviewTimezone) ||
            !keyPattern.matches(request.idempotencyKey)) {
            return BookCreateCall.completed(BookCreateResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val output = ByteArrayOutputStream()
        json.createGenerator(output).use { writer ->
            writer.writeStartObject()
            writer.writeStringProperty("displayName", request.displayName)
            writer.writeStringProperty("productFamily", request.productFamily)
            writer.writeStringProperty("positionMode", request.positionMode)
            writer.writeStringProperty("settlementAsset", request.settlementAsset)
            writer.writeStringProperty("reviewTimezone", request.reviewTimezone)
            writer.writeEndObject()
        }
        val body = output.toByteArray()
        if (body.size > MAX_REQUEST_BYTES) {
            return BookCreateCall.completed(BookCreateResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val publisher = singleUseOwnerWriteBody(body)
        val call = transport.read(
            "/internal/trading-review/v1/accounts/${request.accountId}/books", request.traceParent, request.traceState,
            delegation, budget, OwnerWriteResponseFraming.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder ->
                builder.header("Idempotency-Key", request.idempotencyKey)
                    .header("Content-Type", "application/json")
                    .POST(publisher)
            },
        ) { status, data, trace, cancelled ->
            decoder.decode(status, data, trace, request.accountId, request.reviewTimezone, cancelled)
        }
        return BookCreateCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        const val MAX_REQUEST_BYTES = 4 * 1024
        val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
