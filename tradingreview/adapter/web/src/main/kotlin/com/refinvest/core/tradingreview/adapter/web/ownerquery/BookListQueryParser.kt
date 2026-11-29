package com.refinvest.core.tradingreview.adapter.web.ownerquery

import com.refinvest.core.tradingreview.port.inbound.ownerquery.BookListQuery
import jakarta.servlet.http.HttpServletRequest

internal object BookListQueryParser {
    fun parse(request: HttpServletRequest): BookListQuery {
        val raw = request.queryString.orEmpty()
        val path = request.requestURI.removePrefix(request.contextPath)
        val prefix = "/trading-accounts/"
        val suffix = "/books"
        require(path.startsWith(prefix) && path.endsWith(suffix) && request.requestURI.length + raw.length <= 256)
        require(request.contentLengthLong <= 0 && request.getHeader("Transfer-Encoding") == null &&
            request.getHeader("Content-Encoding") == null && request.getHeader("Trailer") == null)
        require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty())
        val headerSize = request.headerNames.toList().sumOf { name ->
            request.getHeaders(name).toList().sumOf { name.length.toLong() + it.length }
        }
        require(headerSize <= 16384)

        val parent = AccountListQueryParser.decode(path.removePrefix(prefix).removeSuffix(suffix))
        val accountId = requireNotNull(parent.toLongOrNull())
        require(accountId > 0 && parent == accountId.toString())

        val values = mutableMapOf<String, Int>()
        if (raw.isNotEmpty()) for (field in raw.split('&')) {
            val split = field.indexOf('=')
            require(split > 0)
            val key = AccountListQueryParser.decode(field.substring(0, split))
            val text = AccountListQueryParser.decode(field.substring(split + 1))
            require(key in setOf("page", "size") && key !in values && Regex("0|[1-9][0-9]*").matches(text))
            val number = requireNotNull(text.toIntOrNull())
            require(number >= 0 && (key != "size" || number in 1..100))
            values[key] = number
        }

        return BookListQuery(accountId, values["page"] ?: 0, values["size"] ?: 20, null, null)
    }
}
