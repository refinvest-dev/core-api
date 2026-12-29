package com.refinvest.core.tradingreview.adapter.web.ownerquery

import jakarta.servlet.http.HttpServletRequest

/** True when the client neither sent nor announced a body, for relayed writes whose whole input is the path and the key. */
internal fun isBodiless(request: HttpServletRequest): Boolean =
    request.contentLengthLong <= 0 &&
        listOf("Transfer-Encoding", "Content-Encoding", "Trailer").none { request.getHeaders(it).hasMoreElements() } &&
        !(request.isTrailerFieldsReady && request.trailerFields.isNotEmpty()) &&
        (request.protocol.startsWith("HTTP/1.") || request.inputStream.isFinished)
