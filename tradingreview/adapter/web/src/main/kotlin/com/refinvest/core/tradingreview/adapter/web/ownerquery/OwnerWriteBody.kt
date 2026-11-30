package com.refinvest.core.tradingreview.adapter.web.ownerquery

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import org.springframework.http.HttpInputMessage
import org.springframework.http.converter.HttpMessageNotReadableException
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

internal object OwnerWriteBody {
    private const val maxBytes = 4096
    private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxTokenCount(16).build()).build()

    fun read(input: HttpInputMessage, fields: Set<String>): HttpInputMessage {
        val body = try {
            val headers = input.headers
            val media = headers.contentType
            require(media?.type == "application" && media.subtype == "json" &&
                (media.parameters.isEmpty() || media.parameters.keys == setOf("charset") && media.charset == Charsets.UTF_8))
            require(headers.contentLength <= maxBytes && !headers.containsHeader("Content-Encoding") && !headers.containsHeader("Trailer"))
            input.body.readNBytes(maxBytes + 1).also { validate(it, fields) }
        } catch (_: Exception) {
            throw HttpMessageNotReadableException("Invalid creation request", input)
        }

        return object : HttpInputMessage {
            override fun getHeaders() = input.headers
            override fun getBody() = ByteArrayInputStream(body)
        }
    }

    private fun validate(body: ByteArray, fields: Set<String>) {
        require(body.size in 1..maxBytes)
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        json.createParser(text).use { parser ->
            require(parser.nextToken() == JsonToken.START_OBJECT)
            val seen = mutableSetOf<String>()
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                require(parser.currentToken() == JsonToken.PROPERTY_NAME)
                val field = parser.currentName()
                require(field in fields && seen.add(field) && parser.nextToken() == JsonToken.VALUE_STRING)
                val value = parser.getString()
                require('\u0000' !in value && Charsets.UTF_8.newEncoder().canEncode(value))
            }
            require(seen == fields && parser.nextToken() == null)
        }
    }
}
