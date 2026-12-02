package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow
import javax.net.ssl.SSLParameters

internal class OwnerQueryHttpRequests(options: OwnerMetadataHttpOptions) {
    private val origin = options.origin
    private val credential = options.credential
    private val forbidden = options.forbiddenCredentials.toSet()

    fun build(
        path: String, traceParent: String?, traceState: String?, delegation: OwnerQueryDelegation, budget: Duration,
        write: ((HttpRequest.Builder) -> Unit)? = null,
    ): Pair<HttpRequest, String> {
        val secret = credential()
        require(credentialPattern.matches(secret) && secret !in forbidden && delegation.compactToken.length in 1..4096 &&
            compactPattern.matches(delegation.compactToken))

        val trace = TraceContextHeaders.child(traceParent, traceState)
        val builder = HttpRequest.newBuilder(origin.resolve(path))
            .timeout(budget)
            .header("Authorization", "Bearer $secret")
            .header("X-RefInvest-User-Delegation", delegation.compactToken)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .header("traceparent", trace.parent)
        if (write == null) builder.GET() else write(builder)
        trace.state?.let { builder.header("tracestate", it) }
        return builder.build() to trace.traceId
    }

    private companion object {
        val credentialPattern = Regex("[A-Za-z0-9_-]{43,128}")
        val compactPattern = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    }
}

internal fun ownerQueryHttpClient(options: OwnerMetadataHttpOptions): HttpClient {
    options.validate()
    return HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(options.connectTimeout)
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: URI, address: SocketAddress, error: java.io.IOException) = Unit
        })
        .sslContext(options.trustContext())
        .sslParameters(SSLParameters().apply {
            endpointIdentificationAlgorithm = "HTTPS"
            protocols = arrayOf("TLSv1.3", "TLSv1.2")
        })
        .build()
}

// Header rejection must explicitly cancel the exchange before response EOF.
internal class RejectedOwnerResponseBody<T> : HttpResponse.BodySubscriber<T> {
    private val result = CompletableFuture<T>()

    override fun getBody(): CompletionStage<T> = result

    override fun onSubscribe(subscription: Flow.Subscription) {
        try {
            subscription.cancel()
        } finally {
            reject()
        }
    }

    override fun onNext(item: List<ByteBuffer>) = Unit
    override fun onError(error: Throwable) = reject()
    override fun onComplete() = reject()

    private fun reject() {
        result.completeExceptionally(IllegalArgumentException("Invalid owner query response"))
    }
}
