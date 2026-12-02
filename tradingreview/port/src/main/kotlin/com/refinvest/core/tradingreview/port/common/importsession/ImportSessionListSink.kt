package com.refinvest.core.tradingreview.port.common.importsession

import java.io.OutputStream

interface ImportSessionListSink {
    /** Opens the downstream response after complete validation. The relay closes the returned stream. */
    fun begin(status: Int, length: Long): OutputStream

    /** Wakes a blocked sender and prevents any future begin. Callable from another thread. */
    fun abort()
}
