package com.refinvest.core.tradingreview.adapter.web.ownerquery

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionRelayResponse
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import jakarta.servlet.AsyncEvent
import jakarta.servlet.AsyncListener
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.io.IOException
import java.util.concurrent.CancellationException
import tools.jackson.databind.ObjectMapper

/** Answers [request] from a staged relay without holding a container thread. A failure before the first byte becomes a public error. */
internal fun sendStaged(
    request: HttpServletRequest, response: HttpServletResponse, call: StagedRelayCall, trace: String, mapper: ObjectMapper,
) {
    try {
        val async = request.startAsync(request, response)
        val sink = StagedRelayServletSink(response, call::cancel, call.timeout)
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
                    val error = ImportSessionRelayResponse.failure(failure, trace)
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
}
