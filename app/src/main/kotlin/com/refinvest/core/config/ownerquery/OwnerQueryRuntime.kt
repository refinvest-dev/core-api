package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.port.inbound.authority.CheckMemberAuthorityUseCase
import com.refinvest.core.auth.port.inbound.authority.MemberAuthorityUnavailableException
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataCall
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResult
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerMetadataReader
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayCall
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import org.slf4j.LoggerFactory
import org.springframework.boot.web.server.context.WebServerGracefulShutdownLifecycle
import org.springframework.context.SmartLifecycle
import java.time.Duration
import java.util.concurrent.CompletionStage
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Resource users drain before Boot stops the shared connector, so existing Go callbacks can finish. */
class OwnerQueryRuntime(
    private val prepared: PreparedOwnerQuery,
    private val drainTimeout: Duration,
    private val nanoTime: () -> Long = System::nanoTime,
) : SmartLifecycle, AutoCloseable {
    private enum class State { PREPARED, OPEN, DRAINING_PROXY, AUTHORITY_CLOSED, CLOSED }
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var state = State.PREPARED
    private var proxyCalls = 0
    private var checks = 0
    @Volatile var shutdownComplete: Boolean? = null
        private set
    val requestTimeout: Duration = prepared.requestTimeout
    val issuer = prepared.issuer
    val authorityCaller = prepared.authorityCaller

    val reader = OwnerMetadataReader { request, delegation, budget ->
        trackProxy(
            unavailable = { OwnerMetadataCall.completed(OwnerMetadataResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { prepared.reader.read(request, delegation, budget) }
    }

    val accountListProxy = ProxyAccountListUseCase { query ->
        val proxy = prepared.accountListProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { AccountListCall.completed(AccountListResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(query) }
    }

    val bookListProxy = ProxyBookListUseCase { query ->
        val proxy = prepared.bookListProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { BookListCall.completed(BookListResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(query) }
    }

    val accountCreateProxy = ProxyAccountCreateUseCase { command ->
        val proxy = prepared.accountCreateProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { AccountCreateCall.completed(AccountCreateResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val bookCreateProxy = ProxyBookCreateUseCase { command ->
        val proxy = prepared.bookCreateProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { BookCreateCall.completed(BookCreateResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val bookDeleteProxy = ProxyBookDeleteUseCase { command ->
        val proxy = prepared.bookDeleteProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val accountDeleteProxy = ProxyAccountDeleteUseCase { command ->
        val proxy = prepared.accountDeleteProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val importArtifactDeleteProxy = ProxyImportArtifactDeleteUseCase { command ->
        val proxy = prepared.importArtifactDeleteProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val importSessionDeleteProxy = ProxyImportSessionDeleteUseCase { command ->
        val proxy = prepared.importSessionDeleteProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val importCreateProxy = ProxyImportCreateUseCase { command ->
        val proxy = prepared.importCreateProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val importSessionGetProxy = ProxyImportSessionGetUseCase { query ->
        val proxy = prepared.importSessionGetProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(query) }
    }

    val importSessionListProxy = ProxyImportSessionListUseCase { query ->
        val proxy = prepared.importSessionListProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { StagedRelayCall.failed(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE) },
            completion = { it.completion },
        ) { requireNotNull(proxy).execute(query) }
    }

    val importArtifactUploadProxy = ProxyImportArtifactUploadUseCase { command ->
        val proxy = prepared.importArtifactUploadProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val importValidateProxy = ProxyImportValidateUseCase { command ->
        val proxy = prepared.importValidateProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val importRetryProxy = ProxyImportRetryUseCase { command ->
        val proxy = prepared.importRetryProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val analysisProxy = ProxyAnalysisUseCase { command ->
        val proxy = prepared.analysisProxies[command.request.operation]
        trackProxy(
            selected = proxy != null,
            unavailable = { AnalysisRelayCall.completed(AnalysisRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(command) }
    }

    val ledgerRevisionGetProxy = ProxyLedgerRevisionGetUseCase { query ->
        val proxy = prepared.ledgerRevisionGetProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { LedgerRevisionRelayCall.completed(LedgerRevisionRelayResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)) },
            completion = { it.result },
        ) { requireNotNull(proxy).execute(query) }
    }

    val ledgerRevisionListProxy = ProxyLedgerRevisionListUseCase { query ->
        val proxy = prepared.ledgerRevisionListProxy
        trackProxy(
            selected = proxy != null,
            unavailable = { StagedRelayCall.failed(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE) },
            completion = { it.completion },
        ) { requireNotNull(proxy).execute(query) }
    }

    private fun <T> trackProxy(
        selected: Boolean = true,
        unavailable: () -> T,
        completion: (T) -> CompletionStage<*>,
        execute: () -> T,
    ): T {
        val admitted = lock.withLock {
            if (state != State.OPEN || !selected) return@withLock false
            proxyCalls++
            true
        }
        if (!admitted) return unavailable()

        val finished = AtomicBoolean()
        fun finish() {
            if (finished.compareAndSet(false, true)) lock.withLock {
                proxyCalls--
                changed.signalAll()
            }
        }

        try {
            val call = execute()
            completion(call).whenComplete { _, _ -> finish() }
            return call
        } catch (error: Throwable) {
            finish()
            throw error
        }
    }

    val authority = CheckMemberAuthorityUseCase { command ->
        lock.withLock {
            if (state !in setOf(State.OPEN, State.DRAINING_PROXY)) throw MemberAuthorityUnavailableException()
            checks++
        }
        try {
            prepared.authority.execute(command)
        } finally {
            lock.withLock { checks--; changed.signalAll() }
        }
    }

    init {
        require(drainTimeout > Duration.ZERO && drainTimeout <= Duration.ofSeconds(60)) { "Invalid owner query drain budget" }
    }

    override fun getPhase(): Int = WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE + 1
    override fun isRunning(): Boolean = lock.withLock { state in setOf(State.OPEN, State.DRAINING_PROXY, State.AUTHORITY_CLOSED) }

    override fun start() {
        lock.withLock {
            check(state == State.PREPARED) { "Owner query runtime cannot be restarted" }
            state = State.OPEN
        }
    }

    override fun stop(callback: Runnable) {
        try { close() } finally { callback.run() }
    }

    override fun stop() = close()

    @Synchronized
    override fun close() {
        lock.withLock {
            if (state == State.CLOSED) return
            state = State.DRAINING_PROXY
        }
        val started = nanoTime()
        val limit = drainTimeout.toNanos()
        val logger = LoggerFactory.getLogger(OwnerQueryRuntime::class.java)
        logger.info("Owner query draining")
        fun remaining(): Long = (limit - (nanoTime() - started).coerceAtLeast(0)).coerceAtLeast(0)
        fun await(empty: () -> Boolean): Boolean = lock.withLock {
            try {
                while (!empty() && remaining() > 0) changed.awaitNanos(remaining())
                empty()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }

        val proxyDrained = await { proxyCalls == 0 }
        lock.withLock { state = State.AUTHORITY_CLOSED }
        val authorityDrained = await { checks == 0 }
        val clientClosed = try {
            prepared.close(Duration.ofNanos(remaining()))
            true
        } catch (_: Exception) {
            false
        }
        shutdownComplete = proxyDrained && authorityDrained && clientClosed
        lock.withLock { state = State.CLOSED }
        if (shutdownComplete == true) {
            logger.info("Owner query shutdown complete")
        } else {
            logger.error("Owner query shutdown incomplete")
        }
    }

    override fun toString() = "OwnerQueryRuntime(redacted)"
}
