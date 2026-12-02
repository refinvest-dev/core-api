package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import jakarta.servlet.AsyncEvent
import jakarta.servlet.AsyncListener
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.io.IOException
import java.util.concurrent.CancellationException
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
@ConditionalOnProperty(prefix = "trading-review.import-session-list-proxy", name = ["enabled"], havingValue = "true")
class ImportSessionListProxyController(
    private val proxy: ProxyImportSessionListUseCase,
    private val mapper: ObjectMapper,
) {
    @GetMapping("/trading-books/{tradingBookId}/imports")
    fun list(request: HttpServletRequest, response: HttpServletResponse): ResponseEntity<*>? {
        if (request.method != "GET") return ResponseEntity.notFound().header("Cache-Control", "no-store").build<Void>()

        val trace = request.getAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE) as? TraceContextHeaders
            ?: TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
        val query = try {
            ImportSessionListQueryParser.parse(request, trace)
        } catch (_: Exception) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }
        val call = proxy.execute(query)

        try {
            val async = request.startAsync(request, response)
            val sink = ImportSessionListServletSink(response, call::cancel, call.timeout)
            // The relay owns the monotonic deadline through both TLS hops. An independent
            // Servlet timeout could race the relay's pre-commit 504 or a partial send.
            async.timeout = 0L
            async.addListener(object : AsyncListener {
                override fun onStartAsync(event: AsyncEvent) = Unit
                override fun onComplete(event: AsyncEvent) = stop()
                override fun onError(event: AsyncEvent) {
                    stop()
                    runCatching { event.asyncContext.complete() }
                }
                override fun onTimeout(event: AsyncEvent) = stop()

                private fun stop() {
                    sink.abort()
                    call.cancel()
                }
            })

            // Waiting for write readiness must not occupy the container callback executor.
            Thread.startVirtualThread {
                try {
                    val failure = call.send(sink)
                    if (failure != null) {
                        val error = ImportSessionRelayResponse.failure(failure, trace.traceId)
                        val body = mapper.writeValueAsBytes(error.body)
                        sink.begin(error.statusCode.value(), body.size.toLong()).use { it.write(body) }
                    }
                } catch (_: IOException) {
                    sink.abort()
                } catch (_: CancellationException) {
                    sink.abort()
                } catch (_: InterruptedException) {
                    sink.abort()
                    Thread.currentThread().interrupt()
                } finally {
                    call.cancel()
                    runCatching { async.complete() }
                }
            }
        } catch (failure: Exception) {
            call.cancel()
            throw failure
        }
        return null
    }
}
