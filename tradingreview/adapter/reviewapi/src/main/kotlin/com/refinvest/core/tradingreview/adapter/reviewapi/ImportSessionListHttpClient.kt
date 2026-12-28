package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.outbound.importsession.list.ImportSessionListGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.nio.file.Path
import java.time.Duration

class ImportSessionListHttpClient(
    options: OwnerMetadataHttpOptions,
    directory: Path,
    totalStagingBytes: Long,
    pageBytes: Int,
) : ImportSessionListGateway, AutoCloseable {
    private val decoder = ImportSessionListPageDecoder(ImportSessionListReadBudget(pageBytes = pageBytes))
    private val transport = StagedRelayTransport(options, directory, totalStagingBytes, pageBytes)

    override fun list(
        request: ImportSessionListGateway.Request, delegation: OwnerQueryDelegation, timeout: Duration,
    ): StagedRelayCall {
        val query = ImportSessionListPageDecoder.Request(request.bookId.toString(), request.page, request.size)
        if (request.bookId <= 0 || request.page < 0 || request.size !in 1..ImportSessionListReadBudget.MAX_PAGE_SIZE) {
            return StagedRelayCall.failed(OwnerMetadataFailure.INVALID_REQUEST)
        }

        val target = "/internal/trading-review/v1/books/${query.book}/imports?page=${query.page}&size=${query.size}"
        val call = transport.call(target, delegation, timeout, request.traceParent, request.traceState) { source, cancelled ->
            decoder.validate(source, query, cancelled)
        }
        return StagedRelayCall(timeout, call::send, call::cancel)
    }

    override fun close() = transport.close()

    fun close(timeout: Duration) = transport.close(timeout)
}
