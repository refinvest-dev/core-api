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
    private const val maxBookBodyBytes = 4096
    private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxTokenCount(16).build()).build()

    fun read(input: HttpInputMessage, fields: Set<String>): HttpInputMessage {
        val body = try {
            validatedBytes(input, fields, emptySet(), maxBookBodyBytes) { _, value -> require('\u0000' !in value) }
        } catch (_: Exception) {
            throw HttpMessageNotReadableException("Invalid creation request", input)
        }

        return object : HttpInputMessage {
            override fun getHeaders() = input.headers
            override fun getBody() = ByteArrayInputStream(body)
        }
    }

    fun validatedBytes(
        input: HttpInputMessage, required: Set<String>, nullable: Set<String>, maxBytes: Int, validateString: (String, String) -> Unit,
    ): ByteArray {
        val headers = input.headers
        val media = headers.contentType
        require(media?.type == "application" && media.subtype == "json" &&
            (media.parameters.isEmpty() || media.parameters.keys == setOf("charset") && media.charset == Charsets.UTF_8))
        require(headers.contentLength <= maxBytes && !headers.containsHeader("Content-Encoding") && !headers.containsHeader("Trailer"))
        val body = input.body.readNBytes(maxBytes + 1)
        require(body.size in 1..maxBytes)
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        json.createParser(text).use { parser ->
            require(parser.nextToken() == JsonToken.START_OBJECT)
            val seen = mutableSetOf<String>()
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                require(parser.currentToken() == JsonToken.PROPERTY_NAME)
                val field = parser.currentName()
                require((field in required || field in nullable) && seen.add(field))
                val token = parser.nextToken()
                if (token == JsonToken.VALUE_NULL && field in nullable) continue
                require(token == JsonToken.VALUE_STRING)
                val value = parser.getString()
                require(Charsets.UTF_8.newEncoder().canEncode(value))
                validateString(field, value)
            }
            require(seen.containsAll(required) && parser.nextToken() == null)
        }
        return body
    }
}
