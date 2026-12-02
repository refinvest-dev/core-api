package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.adapter.web.ownerquery.AccountListQueryParser
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ImportSessionListProxyQuery
import jakarta.servlet.http.HttpServletRequest

internal object ImportSessionListQueryParser {
    private const val prefix = "/trading-books/"
    private const val suffix = "/imports"
    private val decimal = Regex("0|[1-9][0-9]*")

    fun matches(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        if (request.method != "GET" || !path.startsWith(prefix) || !path.endsWith(suffix)) return false
        val id = path.removePrefix(prefix).removeSuffix(suffix)
        return id.isNotEmpty() && '/' !in id
    }

    fun parse(request: HttpServletRequest, trace: TraceContextHeaders): ImportSessionListProxyQuery {
        val raw = request.queryString
        require(matches(request) && request.requestURI.length + raw.orEmpty().length <= 256)
        require(request.contentLengthLong <= 0 && request.getHeader("Transfer-Encoding") == null &&
            request.getHeader("Content-Encoding") == null && request.getHeader("Trailer") == null)
        require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty())
        require(!request.protocol.startsWith("HTTP/2") || request.inputStream.isFinished)

        val bytes = request.headerNames.toList().sumOf { name ->
            request.getHeaders(name).toList().sumOf { name.length.toLong() + it.length }
        }
        require(bytes <= 16384)
        val id = request.requestURI.removePrefix(request.contextPath).removePrefix(prefix).removeSuffix(suffix)
        val bookId = requireNotNull(id.toLongOrNull())
        require(bookId > 0 && id == bookId.toString())
        if (raw == null) return ImportSessionListProxyQuery(bookId, 0, 20, trace.parent, trace.state)

        val values = mutableMapOf<String, Int>()
        for (field in raw.split('&')) {
            val separator = field.indexOf('=')
            require(separator > 0)
            val key = AccountListQueryParser.decode(field.substring(0, separator))
            val value = AccountListQueryParser.decode(field.substring(separator + 1))
            require((key == "page" || key == "size") && key !in values && decimal.matches(value))
            val number = requireNotNull(value.toIntOrNull())
            require(key != "size" || number in 1..100)
            values[key] = number
        }
        return ImportSessionListProxyQuery(bookId, values["page"] ?: 0, values["size"] ?: 20, trace.parent, trace.state)
    }
}
