package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.adapter.web.ownerquery.AccountListQueryParser
import jakarta.servlet.http.HttpServletRequest

// The input rules every analysis read shares with Go. A violation throws and becomes 400 REQUEST_INVALID.
internal object AnalysisReadInput {
    private val decimal = Regex("0|[1-9][0-9]*")

    class Page(val page: Int, val size: Int, val filters: Map<String, String>)

    /** A single read takes neither a query nor a body; a bare question mark is a query. */
    fun requireNone(request: HttpServletRequest) {
        require(request.queryString == null)
        requireBodiless(request)
    }

    /** `page` and `size` (ADR-093) and the named filters, each at most once. A filter that is present is not empty. */
    fun page(request: HttpServletRequest, vararg filters: String): Page {
        requireBodiless(request)
        val values = mutableMapOf<String, String>()
        for (field in request.queryString?.split('&').orEmpty()) {
            val separator = field.indexOf('=')
            require(separator > 0)
            val key = AccountListQueryParser.decode(field.substring(0, separator))
            val value = AccountListQueryParser.decode(field.substring(separator + 1))
            require((key == "page" || key == "size" || key in filters) && key !in values && value.isNotEmpty())
            values[key] = value
        }

        fun number(key: String, default: Int): Int {
            val text = values[key] ?: return default
            require(decimal.matches(text))
            return requireNotNull(text.toIntOrNull())
        }
        return Page(number("page", 0), number("size", 20), values - setOf("page", "size"))
    }

    /** The unit ID is an opaque text, so unlike the other IDs it may be escaped. A plus sign in a path is itself. */
    fun unitId(written: String): String = AccountListQueryParser.decode(written.replace("+", "%2B"))

    private fun requireBodiless(request: HttpServletRequest) {
        require(request.contentLengthLong <= 0 && request.getHeader("Transfer-Encoding") == null &&
            request.getHeader("Content-Encoding") == null && request.getHeader("Trailer") == null)
        require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty())
        require(!request.protocol.startsWith("HTTP/2") || request.inputStream.isFinished)

        val bytes = request.headerNames.toList().sumOf { name ->
            request.getHeaders(name).toList().sumOf { name.length.toLong() + it.length }
        }
        require(bytes <= 16384)
    }
}
