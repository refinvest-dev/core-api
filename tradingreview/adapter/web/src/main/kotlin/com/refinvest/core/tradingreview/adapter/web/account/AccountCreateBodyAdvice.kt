package com.refinvest.core.tradingreview.adapter.web.account

import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import java.io.ByteArrayInputStream
import java.lang.reflect.Type
import java.nio.ByteBuffer
import org.springframework.core.MethodParameter
import org.springframework.http.HttpInputMessage
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter
import tools.jackson.core.JsonToken
import tools.jackson.core.StreamReadConstraints
import tools.jackson.core.StreamReadFeature
import tools.jackson.core.json.JsonFactory

@RestControllerAdvice(assignableTypes = [TradingAccountController::class])
class AccountCreateBodyAdvice(private val proxy: ProxyAccountCreateUseCase? = null) : RequestBodyAdviceAdapter() {
    override fun supports(
        parameter: MethodParameter, targetType: Type, converterType: Class<out HttpMessageConverter<*>>,
    ): Boolean = proxy != null && targetType == CreateTradingAccountRequest::class.java

    override fun beforeBodyRead(
        inputMessage: HttpInputMessage, parameter: MethodParameter, targetType: Type, converterType: Class<out HttpMessageConverter<*>>,
    ): HttpInputMessage {
        val body = try {
            val headers = inputMessage.headers
            val media = headers.contentType
            require(media?.type == "application" && media.subtype == "json" &&
                (media.parameters.isEmpty() || media.parameters.keys == setOf("charset") && media.charset == Charsets.UTF_8))
            require(headers.contentLength <= 4096 && !headers.containsHeader("Content-Encoding") && !headers.containsHeader("Trailer"))
            inputMessage.body.readNBytes(4097).also { validate(it) }
        } catch (_: Exception) {
            throw HttpMessageNotReadableException("Invalid account creation request", inputMessage)
        }

        return object : HttpInputMessage {
            override fun getHeaders() = inputMessage.headers
            override fun getBody() = ByteArrayInputStream(body)
        }
    }

    private fun validate(body: ByteArray) {
        require(body.size in 1..4096)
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

    private companion object {
        val fields = setOf("venue", "displayName")
        val json = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(2).maxTokenCount(16).build()).build()
    }
}
