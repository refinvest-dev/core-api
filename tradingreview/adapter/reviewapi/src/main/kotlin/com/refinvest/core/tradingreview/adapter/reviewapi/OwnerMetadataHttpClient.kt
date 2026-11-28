package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataCall
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResource
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResult
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerMetadataReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class OwnerMetadataHttpClient(options: OwnerMetadataHttpOptions) : OwnerMetadataReader, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<OwnerMetadataResult>(options, OwnerMetadataResult::Failure)
    private val decoder = OwnerMetadataResponseDecoder()

    override fun read(query: OwnerMetadataReader.Request, delegation: OwnerQueryDelegation, budget: Duration): OwnerMetadataCall {
        val id = query.resourceId.toLongOrNull()
        if (id == null || id <= 0 || id.toString() != query.resourceId) {
            return OwnerMetadataCall.completed(OwnerMetadataResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val resource = if (query.resource == OwnerMetadataResource.ACCOUNT) "accounts" else "books"
        val call = transport.read(
            "/internal/trading-review/v1/$resource/${query.resourceId}", query.traceParent, query.traceState,
            delegation, budget, 16L shl 10, decoder::checkHeaders,
        ) { status, body, trace, _ -> decoder.decode(status, body, query, trace) }

        return OwnerMetadataCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
