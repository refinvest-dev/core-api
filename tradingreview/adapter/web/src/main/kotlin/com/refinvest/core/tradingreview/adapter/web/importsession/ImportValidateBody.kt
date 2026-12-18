package com.refinvest.core.tradingreview.adapter.web.importsession

import java.nio.ByteBuffer
import org.springframework.http.HttpInputMessage
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

// Structure check for the public validation body. The accepted bytes are relayed unchanged; Go canonicalizes the target.
internal object ImportValidateBody {
    // Go reads at most 64 KiB: one full version set (the stored pin is at most 32 KiB).
    const val MAX_BYTES = 64 * 1024
    private const val FIELD = "targetVersionSet"

    // Depth is bounded only to keep the streaming parse finite; Go's own limit (16) decides a nested target.
    private val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).maxNameLength(1024)
            .maxStringLength(MAX_BYTES).maxNumberLength(64).maxTokenCount(MAX_BYTES.toLong()).build()).build()

    /** `{}`, `{"targetVersionSet":null}` or `{"targetVersionSet":{...}}` only; anything else is a malformed request. */
    fun validatedBytes(input: HttpInputMessage): ByteArray {
        val headers = input.headers
        val media = headers.contentType
        require(media?.type == "application" && media.subtype == "json" &&
            (media.parameters.isEmpty() || media.parameters.keys == setOf("charset") && media.charset == Charsets.UTF_8))
        require(headers.contentLength <= MAX_BYTES && !headers.containsHeader("Content-Encoding") && !headers.containsHeader("Trailer"))
        val body = input.body.readNBytes(MAX_BYTES + 1)
        require(body.size in 2..MAX_BYTES)
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        json.createParser(text).use { parser ->
            require(parser.nextToken() == JsonToken.START_OBJECT)
            if (parser.nextToken() != JsonToken.END_OBJECT) {
                require(parser.currentToken() == JsonToken.PROPERTY_NAME && parser.currentName() == FIELD)
                val value = parser.nextToken()
                require(value == JsonToken.VALUE_NULL || value == JsonToken.START_OBJECT)
                parser.skipChildren()
                require(parser.nextToken() == JsonToken.END_OBJECT)
            }
            require(parser.nextToken() == null)
        }
        return body
    }
}
