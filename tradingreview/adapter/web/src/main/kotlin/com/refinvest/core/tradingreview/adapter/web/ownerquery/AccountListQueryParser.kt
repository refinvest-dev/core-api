package com.refinvest.core.tradingreview.adapter.web.ownerquery

import com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery
import jakarta.servlet.http.HttpServletRequest
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal object AccountListQueryParser {
    fun parse(request: HttpServletRequest): AccountListQuery {
        val raw = request.queryString.orEmpty()
        require(request.requestURI.removePrefix(request.contextPath) == "/trading-accounts" && request.requestURI.length + raw.length <= 256)
        require(request.contentLengthLong <= 0 && request.getHeader("Transfer-Encoding") == null &&
            request.getHeader("Content-Encoding") == null && request.getHeader("Trailer") == null)
        require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty())
        val headerSize = request.headerNames.toList().sumOf { key -> request.getHeaders(key).toList().sumOf { key.length.toLong() + it.length } }
        require(headerSize <= 16384)

        val values = mutableMapOf<String, Int>()
        if (raw.isNotEmpty()) for (field in raw.split('&')) {
            val split = field.indexOf('=')
            require(split > 0)

            val key = decode(field.substring(0, split))
            val text = decode(field.substring(split + 1))
            require(key in setOf("page", "size") && key !in values && Regex("0|[1-9][0-9]*").matches(text))

            val number = requireNotNull(text.toIntOrNull())
            require(number >= 0 && (key != "size" || number in 1..100))
            values[key] = number
        }

        return AccountListQuery(values["page"] ?: 0, values["size"] ?: 20, null, null)
    }

    internal fun decode(raw: String): String {
        val bytes = ByteArrayOutputStream(raw.length)
        var index = 0
        while (index < raw.length) {
            val char = raw[index++]
            when {
                char == '%' -> {
                    require(index + 1 < raw.length)
                    val first = raw[index++]
                    val second = raw[index++]
                    require(first.code < 128 && second.code < 128)
                    val high = Character.digit(first, 16)
                    val low = Character.digit(second, 16)
                    require(high >= 0 && low >= 0)
                    bytes.write(high * 16 + low)
                }
                char == '+' -> bytes.write(32)
                else -> {
                    require(char.code in 0..127)
                    bytes.write(char.code)
                }
            }
        }

        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    }
}
