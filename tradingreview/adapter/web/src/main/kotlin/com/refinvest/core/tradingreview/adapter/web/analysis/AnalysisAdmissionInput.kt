package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import jakarta.servlet.http.HttpServletRequest
import java.nio.ByteBuffer
import org.springframework.http.server.ServletServerHttpRequest
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

// Checks the shape of a public admission and relays its bytes unchanged. Go normalizes the period and judges every value.
internal object AnalysisAdmissionInput {
    private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")

    private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).maxNameLength(1024)
            .maxStringLength(AnalysisRequest.MAX_BODY_BYTES).maxNumberLength(64)
            .maxTokenCount(AnalysisRequest.MAX_BODY_BYTES.toLong()).build()).build()

    fun read(request: HttpServletRequest, ledgerRevisionId: String): AnalysisRequest.Admit {
        require(request.queryString == null)
        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) throw InvalidIdempotencyKey()

        return AnalysisRequest.Admit(ledgerRevisionId, body(request), key)
    }

    private fun body(request: HttpServletRequest): ByteArray {
        require(request.getHeaders("Content-Type").toList().size == 1)
        val input = ServletServerHttpRequest(request)
        val headers = input.headers
        val media = headers.contentType
        require(media?.type == "application" && media.subtype == "json" &&
            (media.parameters.isEmpty() || media.parameters.keys == setOf("charset") && media.charset == Charsets.UTF_8))
        require(headers.contentLength <= AnalysisRequest.MAX_BODY_BYTES && !headers.containsHeader("Content-Encoding") &&
            !headers.containsHeader("Trailer"))
        val body = input.body.readNBytes(AnalysisRequest.MAX_BODY_BYTES + 1)
        require(body.size in 2..AnalysisRequest.MAX_BODY_BYTES)
        require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty())

        json.createParser(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()).use(::requireShape)
        return body
    }

    /** `analysisConfig` is required and an object; `analyticsVersionSet` may be null; `publishAsLatest` may not. */
    private fun requireShape(parser: JsonParser) {
        require(parser.nextToken() == JsonToken.START_OBJECT)
        var configured = false
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            val name = parser.currentName()
            val value = parser.nextToken()
            when (name) {
                "analysisConfig" -> {
                    require(value == JsonToken.START_OBJECT)
                    configured = true
                }
                "analyticsVersionSet" -> require(value == JsonToken.START_OBJECT || value == JsonToken.VALUE_NULL)
                "publishAsLatest" -> require(value == JsonToken.VALUE_TRUE || value == JsonToken.VALUE_FALSE)
                else -> throw IllegalArgumentException("Unknown field")
            }
            parser.skipChildren()
        }
        require(configured && parser.nextToken() == null)
    }
}
