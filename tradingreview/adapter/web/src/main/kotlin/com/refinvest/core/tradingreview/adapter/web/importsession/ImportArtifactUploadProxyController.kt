package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.port.common.importsession.ImportArtifactUploadStream
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ImportArtifactUploadProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.context.request.async.DeferredResult
import org.springframework.web.context.request.async.DeferredResultProcessingInterceptor
import org.springframework.web.context.request.async.WebAsyncUtils

@RestController
@ConditionalOnProperty(prefix = "trading-review.import-artifact-upload-proxy", name = ["enabled"], havingValue = "true")
class ImportArtifactUploadProxyController(private val proxy: ProxyImportArtifactUploadUseCase) {
    @PostMapping("/trading-import-sessions/{importSessionId}/artifacts")
    fun upload(@PathVariable importSessionId: String, request: HttpServletRequest): Any {
        val trace = ImportSessionRelayResponse.trace(request)
        val sessionId = importSessionId.toLongOrNull()
        fun error(status: Int, code: String) = ImportSessionRelayResponse.error(status, code, trace.traceId)
        if (sessionId == null || sessionId <= 0 || path(request) != "$prefix$sessionId$suffix" || request.queryString != null ||
            request.getHeaders("Content-Encoding").hasMoreElements() || request.getHeaders("Trailer").hasMoreElements()) {
            return error(400, "REQUEST_INVALID")
        }

        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) return error(400, "IDEMPOTENCY_KEY_INVALID")
        val media = request.getHeaders("Content-Type").toList().singleOrNull()
        if (media == null || media.length > 1024) return error(400, "REQUEST_INVALID")
        val contentType = try {
            MediaType.parseMediaType(media)
        } catch (_: IllegalArgumentException) {
            return error(400, "REQUEST_INVALID")
        }
        if (contentType.type != "multipart" || contentType.subtype != "form-data") {
            return error(415, "UNSUPPORTED_MEDIA_TYPE")
        }
        if (contentType.getParameter("boundary").isNullOrEmpty() || request.contentLengthLong == 0L) {
            return error(400, "REQUEST_INVALID")
        }
        if (request.contentLengthLong > ImportArtifactUploadStream.MAX_BYTES) return error(413, "FILE_TOO_LARGE")

        val body = ServletUploadBody(request)
        val call = proxy.execute(ImportArtifactUploadProxyCommand(sessionId, media, key, trace.parent, trace.state, body))
        val deferred = ImportSessionRelayResponse.defer(call, trace.traceId, body::stop)
        WebAsyncUtils.getAsyncManager(request).registerDeferredResultInterceptor(body, object : DeferredResultProcessingInterceptor {
            override fun <T : Any> preProcess(request: NativeWebRequest, deferredResult: DeferredResult<T>) {
                if (!deferred.isSetOrExpired) body.start()
            }
        })
        return deferred
    }

    internal companion object {
        private const val prefix = "/trading-import-sessions/"
        private const val suffix = "/artifacts"
        private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")

        private fun path(request: HttpServletRequest) = request.requestURI.removePrefix(request.contextPath)

        fun matches(request: HttpServletRequest): Boolean {
            val target = path(request)
            return request.method == "POST" && target.startsWith(prefix) && target.endsWith(suffix) &&
                target.removePrefix(prefix).removeSuffix(suffix).let { it.isNotEmpty() && '/' !in it }
        }
    }
}
