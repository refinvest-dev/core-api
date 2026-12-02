package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionListSink
import jakarta.servlet.WriteListener
import jakarta.servlet.http.HttpServletResponse
import java.io.IOException
import java.io.OutputStream
import java.time.Duration
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One producer waits for Servlet write readiness. Container callbacks only signal or cancel. */
internal class ImportSessionListServletSink(
    private val response: HttpServletResponse,
    private val cancel: () -> Unit,
    timeout: Duration,
) : ImportSessionListSink {
    private val started = System.nanoTime()
    private val timeoutNanos = timeout.toNanos()
    private val lock = ReentrantLock()
    private val writable = lock.newCondition()
    private var aborted = false
    private var opened = false

    override fun begin(status: Int, length: Long): OutputStream = lock.withLock {
        checkOpen()
        check(!opened)
        opened = true
        response.status = status
        response.contentType = "application/json"
        response.setHeader("Cache-Control", "no-store")
        response.setContentLengthLong(length)

        val output = response.outputStream
        output.setWriteListener(object : WriteListener {
            override fun onWritePossible() = lock.withLock { writable.signalAll() }

            override fun onError(error: Throwable) {
                abort()
                cancel()
            }
        })

        object : OutputStream() {
            override fun write(value: Int) {
                awaitReady()
                output.write(value)
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                awaitReady()
                output.write(bytes, offset, length)
            }

            override fun close() {
                if (lock.withLock { aborted }) return
                awaitReady()
                output.flush()
                awaitReady()
            }

            private fun awaitReady() = lock.withLock {
                checkOpen()
                while (!output.isReady) {
                    val remaining = timeoutNanos - (System.nanoTime() - started)
                    if (remaining <= 0L) throw IOException("ImportSession list downstream deadline exceeded")
                    writable.awaitNanos(remaining)
                    checkOpen()
                }
            }
        }
    }

    override fun abort() = lock.withLock {
        aborted = true
        writable.signalAll()
    }

    private fun checkOpen() {
        if (aborted) throw IOException("ImportSession list downstream closed")
    }
}
