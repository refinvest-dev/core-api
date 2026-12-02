package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionListCall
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
    private val transport = ImportSessionListStagedTransport(
        options, directory, totalStagingBytes, ImportSessionListReadBudget(pageBytes = pageBytes),
    )

    override fun list(
        request: ImportSessionListGateway.Request, delegation: OwnerQueryDelegation, timeout: Duration,
    ): ImportSessionListCall {
        val query = ImportSessionListPageDecoder.Request(request.bookId.toString(), request.page, request.size)
        val call = transport.call(query, delegation, timeout, request.traceParent, request.traceState)
        return ImportSessionListCall(timeout, call::send, call::cancel)
    }

    override fun close() = transport.close()

    fun close(timeout: Duration) = transport.close(timeout)
}
