package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.adapter.reviewapi.ImportSessionListRelayExchange.Stop
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionListSink
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.io.IOException
import java.io.InputStream
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import org.springframework.transaction.support.TransactionSynchronizationManager

internal class ImportSessionListStagedTransport(
    options: OwnerMetadataHttpOptions,
    directory: Path,
    totalStagingBytes: Long,
    budget: ImportSessionListReadBudget,
) : AutoCloseable {
    private val pageBytes = budget.pageBytes
    // Reserve the full per-page allowance before opening a file or contacting Go.
    private val slots = minOf(options.maxInFlight.toLong(), totalStagingBytes / pageBytes).toInt().also { require(it > 0) }
    private val shutdownTimeout = options.shutdownTimeout
    private val decoder = ImportSessionListPageDecoder(budget)
    private val requests = OwnerQueryHttpRequests(options)
    private val lock = ReentrantLock()
    private val drain = lock.newCondition()
    private val active = mutableSetOf<ImportSessionListRelayExchange>()
    private var closed = false
    private var cleanupFailed = false
    private var spoolReleased = false
    private val spool = ImportSessionListSpool(directory)
    private val client = try {
        ownerQueryHttpClient(options)
    } catch (failure: Exception) {
        try {
            spool.close()
        } catch (cleanup: Exception) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
    private val timer = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "import-session-list-deadline").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val framing = OwnerResponseFraming(
        mapOf(
            400 to setOf("REQUEST_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        ),
        maxBytes = pageBytes,
        successStatus = 200,
    )

    fun call(
        query: ImportSessionListPageDecoder.Request, delegation: OwnerQueryDelegation, timeout: Duration,
        traceParent: String?, traceState: String?,
    ): ImportSessionListRelayCall {
        val started = System.nanoTime()
        return ImportSessionListRelayCall { exchange, sink ->
            relay(query, delegation, timeout, started, traceParent, traceState, exchange, sink)
        }
    }

    private fun relay(
        query: ImportSessionListPageDecoder.Request, delegation: OwnerQueryDelegation, timeout: Duration, started: Long,
        traceParent: String?, traceState: String?, exchange: ImportSessionListRelayExchange, sink: ImportSessionListSink,
    ): OwnerMetadataFailure? {
        val book = query.book.toLongOrNull()
        if (book == null || book <= 0 || book.toString() != query.book || query.page < 0 ||
            query.size !in 1..ImportSessionListReadBudget.MAX_PAGE_SIZE || timeout <= Duration.ZERO || timeout > Duration.ofSeconds(60)
        ) {
            return OwnerMetadataFailure.INVALID_REQUEST
        }
        exchange.requireActive()
        if (TransactionSynchronizationManager.isActualTransactionActive() || !admit(exchange)) {
            return OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE
        }

        fun checkActive() {
            if (System.nanoTime() - started >= timeout.toNanos()) exchange.stop(Stop.DEADLINE)
            exchange.requireActive()
        }
        var committed = false
        try {
            checkActive()
            val remaining = Duration.ofNanos((timeout.toNanos() - (System.nanoTime() - started)).coerceAtLeast(1))
            val deadline = timer.schedule({ exchange.stop(Stop.DEADLINE) }, remaining.toNanos(), TimeUnit.NANOSECONDS)
            try {
                val (request, trace) = requests.build(
                    "/internal/trading-review/v1/books/$book/imports?page=${query.page}&size=${query.size}",
                    traceParent, traceState, delegation, remaining,
                )
                checkActive()
                spool.create().use { stage ->
                    val (status, length) = receive(request, exchange, stage, ::checkActive)
                    if (status == 200) {
                        decoder.validate(stage.read(), query) { exchange.stopped != null }
                    } else {
                        framing.validate(status, stage.read().readAllBytes(), trace, { exchange.stopped != null }, emptySet()) {
                            error("Unexpected ImportSession list relay status")
                        }
                    }

                    val verified = stage.read()
                    checkActive()
                    exchange.prepareSend(sink)
                    committed = true
                    forward(verified, status, length, sink, exchange, ::checkActive)
                    checkActive()
                    exchange.finishSend()
                }
            } finally {
                deadline.cancel(false)
            }
            return null
        } catch (failure: Exception) {
            if (failure is InterruptedException) {
                exchange.stop(Stop.CANCELLED)
                Thread.currentThread().interrupt()
            }
            if (failure is ImportSessionListSpoolCleanupFailure || failure.suppressed.any { it is ImportSessionListSpoolCleanupFailure }) {
                lock.withLock { cleanupFailed = true }
            }
            if (committed) {
                exchange.abortSend()
                throw IOException("Committed ImportSession list relay did not finish", failure)
            }
            return failureKind(exchange, failure)
        } finally {
            exchange.finishReceive()
            exchange.finishSend()
            lock.withLock {
                active.remove(exchange)
                releaseSpoolIfDrained()
                drain.signalAll()
            }
        }
    }

    private fun receive(
        request: HttpRequest, exchange: ImportSessionListRelayExchange, stage: StagedPage, checkActive: () -> Unit,
    ): Pair<Int, Long> {
        val network = client.sendAsync(request) { info ->
            try {
                framing.checkHeaders(info)
                val length = info.headers().firstValueAsLong("Content-Length")
                if (info.statusCode() != 200 && length.isPresent) require(length.asLong <= OwnerResponseFraming.MAX_BYTES)
                HttpResponse.BodySubscribers.ofInputStream()
            } catch (_: Exception) {
                RejectedOwnerResponseBody()
            }
        }
        exchange.attach(network)
        try {
            val response = network.get()
            val status = response.statusCode()
            val limit = if (status == 200) pageBytes else minOf(pageBytes, OwnerResponseFraming.MAX_BYTES)
            val length = response.body().use { stage.receive(it, limit, checkActive) }
            val declared = response.headers().firstValueAsLong("Content-Length")
            require(length > 0 && (!declared.isPresent || declared.asLong == length))
            return status to length
        } catch (failure: InterruptedException) {
            exchange.stop(Stop.CANCELLED)
            throw failure
        } finally {
            exchange.finishReceive()
        }
    }

    private fun forward(
        source: InputStream, status: Int, length: Long, sink: ImportSessionListSink,
        exchange: ImportSessionListRelayExchange, checkActive: () -> Unit,
    ) {
        val buffer = ByteArray(64 shl 10)
        sink.begin(status, length).use { downstream ->
            try {
                while (true) {
                    checkActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    downstream.write(buffer, 0, count)
                }
            } catch (failure: Exception) {
                exchange.abortSend()
                throw failure
            }
        }
    }

    private fun admit(exchange: ImportSessionListRelayExchange): Boolean = lock.withLock {
        !closed && !cleanupFailed && active.size < slots && active.add(exchange)
    }

    private fun failureKind(exchange: ImportSessionListRelayExchange, error: Exception): OwnerMetadataFailure =
        when (exchange.stopped) {
            Stop.CANCELLED -> throw CancellationException("ImportSession list relay cancelled")
            Stop.DEADLINE -> OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED
            Stop.SHUTDOWN -> OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE
            null -> when {
                error is ImportSessionListSpoolFailure || error.cause is ImportSessionListSpoolFailure ||
                    error is ImportSessionListSpoolCleanupFailure ->
                    OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE
                error is HttpTimeoutException || error.cause is HttpTimeoutException -> OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED
                else -> OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR
            }
        }

    override fun close() = close(shutdownTimeout)

    @Synchronized
    fun close(timeout: Duration) {
        require(timeout >= Duration.ZERO && timeout <= Duration.ofSeconds(60))
        val started = System.nanoTime()
        fun remaining() = (timeout.toNanos() - (System.nanoTime() - started)).coerceAtLeast(0)

        val pending = lock.withLock {
            closed = true
            active.toList()
        }
        pending.forEach { it.stop(Stop.SHUTDOWN) }
        timer.shutdownNow()
        client.shutdownNow()
        lock.withLock {
            while (active.isNotEmpty()) {
                check(remaining() > 0) { "ImportSession list sends did not drain" }
                drain.awaitNanos(remaining())
            }
            releaseSpoolIfDrained()
        }
        check(client.awaitTermination(Duration.ofNanos(remaining())) && timer.awaitTermination(remaining(), TimeUnit.NANOSECONDS)) {
            "ImportSession list transport did not terminate"
        }
        check(!lock.withLock { cleanupFailed }) { "ImportSession list spool cleanup is incomplete" }
    }

    // If the caller's shutdown budget ran out, the last exchange still releases the directory lock.
    private fun releaseSpoolIfDrained() {
        if (closed && active.isEmpty() && !spoolReleased) {
            try {
                spool.close()
            } catch (_: IOException) {
                cleanupFailed = true
            }
            spoolReleased = true
        }
    }
}
