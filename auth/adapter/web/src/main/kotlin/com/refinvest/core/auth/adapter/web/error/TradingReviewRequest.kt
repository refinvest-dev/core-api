package com.refinvest.core.auth.adapter.web.error

import jakarta.servlet.http.HttpServletRequest

/** The public Trading Review routes, whose 401 and CSRF 403 have their own codes. Analysis admission is under a Ledger Revision. */
internal fun HttpServletRequest.isTradingReview(): Boolean =
    requestURI.startsWith("/trading-") || requestURI.startsWith("/ledger-revisions/")
