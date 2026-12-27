package com.refinvest.core.tradingreview.adapter.reviewapi.analysis

import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerQueryHttpTransport
import com.refinvest.core.tradingreview.adapter.reviewapi.singleUseOwnerWriteBody
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.analysis.relay.AnalysisGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.time.Duration

// The client of one operation: its connections and in-flight limit are not shared with another operation.
class AnalysisHttpClient(options: OwnerMetadataHttpOptions, private val operation: AnalysisOperation) : AnalysisGateway, AutoCloseable {
    init {
        // The JDK client resends non-idempotent methods only when this property is true; refuse to run if it is set.
        val retry = System.getProperty("jdk.httpclient.enableAllMethodRetry")
        require(operation != AnalysisOperation.ADMIT || retry != "" && !retry.equals("true", ignoreCase = true)) {
            "Automatic write retries are disabled for analysis admission"
        }
    }

    private val transport = OwnerQueryHttpTransport<AnalysisRelayResult>(options, AnalysisRelayResult::Failure)
    private val decoder = AnalysisResponseDecoder(operation)

    override fun relay(
        request: AnalysisRequest, traceParent: String?, traceState: String?, delegation: OwnerQueryDelegation, budget: Duration,
    ): AnalysisRelayCall {
        val target = BASE + target(request)
        if (request.operation != operation || target.length > MAX_TARGET_BYTES) {
            return AnalysisRelayCall.completed(AnalysisRelayResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            target, traceParent, traceState, delegation, budget, AnalysisResponseDecoder.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = (request as? AnalysisRequest.Admit)?.let(::post),
        ) { status, body, trace, cancelled -> decoder.decode(status, body, trace, request, cancelled) }
        return AnalysisRelayCall(call.result, call.timeout, call.cancel)
    }

    // The body publisher can be subscribed to only once, so a transport retry cannot send the admission again.
    private fun post(request: AnalysisRequest.Admit): (HttpRequest.Builder) -> Unit {
        val publisher = BodyPublishers.fromPublisher(singleUseOwnerWriteBody(request.body), request.body.size.toLong())
        return { builder ->
            builder.header("Idempotency-Key", request.idempotencyKey).header("Content-Type", "application/json").POST(publisher)
        }
    }

    private fun target(request: AnalysisRequest): String = when (request) {
        is AnalysisRequest.Admit -> "/ledger-revisions/${request.ledgerRevisionId}/analyses"
        is AnalysisRequest.RunRead -> run(request.analysisRunId)
        is AnalysisRequest.RunsList -> "/books/${request.tradingBookId}/analysis-runs" + page(request.page, request.size)
        is AnalysisRequest.ReviewRead -> run(request.analysisRunId) + "/review"
        is AnalysisRequest.MetricRead -> run(request.analysisRunId) + "/metrics/${request.metricId}"
        is AnalysisRequest.MetricPairsList ->
            run(request.analysisRunId) + "/metrics/${request.metricId}/pairs" + page(request.page, request.size)
        is AnalysisRequest.ReviewUnitsList -> run(request.analysisRunId) + "/review-units" + page(request.page, request.size) +
            request.metricId?.let { "&metricId=$it" }.orEmpty() + request.membershipRole?.let { "&membershipRole=$it" }.orEmpty()
        is AnalysisRequest.ReviewUnitRead -> unit(request.analysisRunId, request.reviewUnitId)
        is AnalysisRequest.ReviewUnitEvidenceRead ->
            unit(request.analysisRunId, request.reviewUnitId) + "/evidence" + page(request.page, request.size)
    }

    private fun run(id: String) = "/analysis-runs/$id"

    // URLEncoder writes a space as '+', which a path would keep as a plus sign.
    private fun unit(run: String, id: String) =
        run(run) + "/review-units/" + URLEncoder.encode(id, Charsets.UTF_8).replace("+", "%20")

    private fun page(page: Int, size: Int) = "?page=$page&size=$size"

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        const val BASE = "/internal/trading-review/v1"

        // Go refuses a longer request target.
        const val MAX_TARGET_BYTES = 256
    }
}
