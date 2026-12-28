package com.refinvest.core.config.ownerquery

import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelaySink
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.LedgerRevisionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.LedgerRevisionListProxyQuery
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.AnalysisProxyCommand
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.auth.port.inbound.authority.*
import com.refinvest.core.auth.port.inbound.delegation.*
import com.refinvest.core.tradingreview.port.common.ownerquery.*
import com.refinvest.core.tradingreview.port.outbound.ownerquery.*
import com.refinvest.core.tradingreview.port.inbound.ownerquery.BookListQuery
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.AccountCreateProxyCommand
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.BookCreateProxyCommand
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.web.server.context.WebServerGracefulShutdownLifecycle
import org.springframework.context.SmartLifecycle
import org.springframework.context.support.GenericApplicationContext
import org.springframework.beans.factory.config.BeanDefinitionCustomizer
import java.time.Duration
import java.time.Instant
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Supplier
import kotlin.test.*

class OwnerQueryRuntimeTest {
    private val request = OwnerMetadataReader.Request(OwnerMetadataResource.ACCOUNT, "1",
        "00-12345678901234567890123456789012-1234567890123456-01", null)
    private val delegation = OwnerQueryDelegation("synthetic", Instant.now().plusSeconds(60))
    private val command = CheckMemberAuthorityCommand("synthetic", "core-api", "a".repeat(32))
    private val response = mock(MemberAuthorityResult::class.java)

    private fun prepared(
        reader: OwnerMetadataReader = OwnerMetadataReader { _, _, _ -> OwnerMetadataCall.completed(OwnerMetadataResult.Failure(OwnerMetadataFailure.RESOURCE_NOT_FOUND)) },
        check: CheckMemberAuthorityUseCase = CheckMemberAuthorityUseCase { response },
        close: (Duration?) -> Unit = {},
    ) = PreparedOwnerQuery(IssueOwnerQueryDelegationUseCase { mock(OwnerQueryDelegationResult::class.java) }, check,
        AuthenticateAuthorityCallerUseCase { true }, reader, Duration.ofSeconds(5), close)

    private fun read(runtime: OwnerQueryRuntime) = runtime.reader.read(request, delegation, Duration.ofSeconds(5))

    @Test
    fun `list drain covers issuer and body work while keeping callbacks available`() {
        val pending = CompletableFuture<AccountListResult>()
        val calls = AtomicInteger()
        val draining = CountDownLatch(1)
        val metadata = CompletableFuture<OwnerMetadataResult>()
        val original = prepared(reader = OwnerMetadataReader { _, _, _ -> OwnerMetadataCall(metadata, Duration.ofSeconds(2)) { metadata.cancel(true) } })
        val selected = PreparedOwnerQuery(original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase {
                calls.incrementAndGet()
                AccountListCall(pending, Duration.ofSeconds(2)) { pending.cancel(true) }
            }) { assertTrue(pending.isDone && metadata.isDone) }
        val runtime = OwnerQueryRuntime(selected, Duration.ofSeconds(2)) { draining.countDown(); System.nanoTime() }
        val query = com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery(0, 20, null, null)
        assertIs<AccountListResult.Failure>(runtime.accountListProxy.execute(query).result.toCompletableFuture().join())
        assertEquals(0, calls.get())
        runtime.start()
        read(runtime)
        runtime.accountListProxy.execute(query)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val stopped = executor.submit { runtime.close() }
            assertTrue(draining.await(1, TimeUnit.SECONDS))
            assertIs<AccountListResult.Failure>(runtime.accountListProxy.execute(query).result.toCompletableFuture().join())
            assertSame(response, runtime.authority.execute(command))
            assertEquals(1, calls.get())
            pending.complete(AccountListResult.Page(emptyList(), 0, 20, 0))
            assertFailsWith<TimeoutException> { stopped.get(30, TimeUnit.MILLISECONDS) }
            metadata.complete(OwnerMetadataResult.Failure(OwnerMetadataFailure.RESOURCE_NOT_FOUND))
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
            assertFailsWith<MemberAuthorityUnavailableException> { runtime.authority.execute(command) }
        } finally {
            pending.complete(AccountListResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
            metadata.complete(OwnerMetadataResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS))
            runtime.close()
            original.close()
        }
    }

    @Test
    fun `Book admission participates in normal and forced runtime drain`() {
        val query = BookListQuery(1, 0, 20, null, null)
        for (forced in listOf(false, true)) {
            val pending = CompletableFuture<BookListResult>()
            val original = prepared()
            val entered = CountDownLatch(1)
            var closeBudget: Duration? = null
            val selected = PreparedOwnerQuery(
                original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
                accountListProxy = null,
                bookListProxy = ProxyBookListUseCase {
                    BookListCall(pending, Duration.ofSeconds(2)) { pending.cancel(true) }
                },
            ) { budget ->
                closeBudget = budget
                if (forced) pending.cancel(true) else assertTrue(pending.isDone)
            }
            val runtime = OwnerQueryRuntime(selected, Duration.ofMillis(if (forced) 10 else 2000)) {
                entered.countDown()
                System.nanoTime()
            }
            runtime.start()
            val call = runtime.bookListProxy.execute(query)
            val executor = Executors.newSingleThreadExecutor()
            try {
                val stopped = executor.submit { runtime.close() }
                assertTrue(entered.await(1, TimeUnit.SECONDS))
                val rejected = runtime.bookListProxy.execute(query).result.toCompletableFuture().join()
                assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, assertIs<BookListResult.Failure>(rejected).kind)
                if (!forced) {
                    assertFalse(stopped.isDone)
                    assertSame(response, runtime.authority.execute(command))
                    pending.complete(BookListResult.Page(emptyList(), 0, 20, 0))
                }
                stopped.get(3, TimeUnit.SECONDS)
                assertEquals(!forced, runtime.shutdownComplete)
                assertEquals(forced, call.result.toCompletableFuture().isCancelled)
                if (forced) assertEquals(Duration.ZERO, closeBudget)
                assertFailsWith<MemberAuthorityUnavailableException> { runtime.authority.execute(command) }
            } finally {
                pending.cancel(true)
                executor.shutdownNow()
                runtime.close()
                original.close()
            }
        }
    }

    @Test
    fun `an admitted analysis request is drained before the clients close`() {
        val pending = CompletableFuture<AnalysisRelayResult>()
        val calls = AtomicInteger()
        val draining = CountDownLatch(1)
        val original = prepared()
        val selected = PreparedOwnerQuery(original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            accountListProxy = null,
            analysisProxies = mapOf(AnalysisOperation.RUN_READ to ProxyAnalysisUseCase {
                calls.incrementAndGet()
                AnalysisRelayCall(pending, Duration.ofSeconds(2)) { pending.cancel(true) }
            })) { assertTrue(pending.isDone) }
        val runtime = OwnerQueryRuntime(selected, Duration.ofSeconds(2)) { draining.countDown(); System.nanoTime() }
        val read = AnalysisProxyCommand(AnalysisRequest.RunRead("71"), null, null)
        fun refused(command: AnalysisProxyCommand) = assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,
            assertIs<AnalysisRelayResult.Failure>(runtime.analysisProxy.execute(command).result.toCompletableFuture().join()).kind)
        refused(read)
        runtime.start()
        refused(AnalysisProxyCommand(AnalysisRequest.ReviewRead("71"), null, null))
        assertEquals(0, calls.get())
        runtime.analysisProxy.execute(read)

        val executor = Executors.newSingleThreadExecutor()
        try {
            val stopped = executor.submit { runtime.close() }
            assertTrue(draining.await(1, TimeUnit.SECONDS))
            refused(read)
            assertSame(response, runtime.authority.execute(command))
            assertFailsWith<TimeoutException> { stopped.get(30, TimeUnit.MILLISECONDS) }
            pending.complete(AnalysisRelayResult.Relay(200, byteArrayOf()))
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
            assertEquals(1, calls.get())
        } finally {
            pending.cancel(true)
            executor.shutdownNow()
            runtime.close()
            original.close()
        }
    }

    @Test
    fun `an admitted LedgerRevision list is drained and an unselected read is refused`() {
        val released = CountDownLatch(1)
        val draining = CountDownLatch(1)
        val original = prepared()
        val selected = PreparedOwnerQuery(original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            accountListProxy = null,
            ledgerRevisionListProxy = ProxyLedgerRevisionListUseCase {
                StagedRelayCall(Duration.ofSeconds(2), { released.await(3, TimeUnit.SECONDS); null }, {})
            }) {}
        val runtime = OwnerQueryRuntime(selected, Duration.ofSeconds(4)) { draining.countDown(); System.nanoTime() }
        val query = LedgerRevisionListProxyQuery(31, 0, 20, null, null)
        val sink = object : StagedRelaySink {
            override fun begin(status: Int, length: Long) = java.io.OutputStream.nullOutputStream()
            override fun abort() = Unit
        }
        fun refused() = assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, runtime.ledgerRevisionListProxy.execute(query).send(sink))
        refused()
        runtime.start()
        val unselected = runtime.ledgerRevisionGetProxy.execute(LedgerRevisionGetProxyQuery("3f2a9c10-5b7e-4d21-9a44-0c1d2e3f4a5b", null, null))
        assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,
            assertIs<LedgerRevisionRelayResult.Failure>(unselected.result.toCompletableFuture().join()).kind)

        val admitted = runtime.ledgerRevisionListProxy.execute(query)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val sending = executor.submit<OwnerMetadataFailure?> { admitted.send(sink) }
            val stopped = executor.submit { runtime.close() }
            assertTrue(draining.await(1, TimeUnit.SECONDS))
            refused()
            assertFailsWith<TimeoutException> { stopped.get(30, TimeUnit.MILLISECONDS) }
            released.countDown()
            assertEquals(null, sending.get(3, TimeUnit.SECONDS))
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
        } finally {
            released.countDown()
            executor.shutdownNow()
            runtime.close()
            original.close()
        }
    }

    @Test
    fun `Account create drains an admitted POST while authority can complete`() {
        val pending = CompletableFuture<AccountCreateResult>()
        val original = prepared()
        val draining = CountDownLatch(1)
        val closed = AtomicInteger()
        val selected = PreparedOwnerQuery(
            original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            accountListProxy = null,
            accountCreateProxy = ProxyAccountCreateUseCase {
                AccountCreateCall(pending, Duration.ofSeconds(2)) { pending.cancel(true) }
            },
        ) { assertTrue(pending.isDone); closed.incrementAndGet() }
        val runtime = OwnerQueryRuntime(selected, Duration.ofSeconds(2)) { draining.countDown(); System.nanoTime() }
        val input = AccountCreateProxyCommand("BINANCE", "test", "same-key", null, null)
        runtime.start()
        val originalCall = runtime.accountCreateProxy.execute(input)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val stopped = executor.submit { runtime.close() }
            assertTrue(draining.await(1, TimeUnit.SECONDS))
            val late = runtime.accountCreateProxy.execute(input).result.toCompletableFuture().join()
            assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, assertIs<AccountCreateResult.Failure>(late).kind)
            assertSame(response, runtime.authority.execute(command))
            pending.complete(AccountCreateResult.Relay(201, "{}".toByteArray()))
            assertEquals(201, assertIs<AccountCreateResult.Relay>(originalCall.result.toCompletableFuture().join()).status)
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
            assertEquals(1, closed.get())
            assertFailsWith<MemberAuthorityUnavailableException> { runtime.authority.execute(command) }
        } finally {
            pending.cancel(true)
            executor.shutdownNow()
            runtime.close()
            original.close()
        }
    }

    @Test
    fun `list forced drain preserves counting and one remaining close budget`() {
        val original = prepared()
        var closeBudget: Duration? = null
        val pending = CompletableFuture<AccountListResult>()
        val selected = PreparedOwnerQuery(original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase {
                AccountListCall(pending, Duration.ofSeconds(2)) { pending.cancel(true) }
            }) { closeBudget = it; pending.cancel(true) }
        val runtime = OwnerQueryRuntime(selected, Duration.ofMillis(10))
        runtime.start()
        runtime.accountListProxy.execute(com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery(0, 20, null, null))
        runtime.close()
        assertEquals(Duration.ZERO, closeBudget)
        assertEquals(false, runtime.shutdownComplete)
        assertTrue(pending.isCancelled)
        original.close()
    }

    @Test
    fun `list exception releases admission before runtime close`() {
        val original = prepared()
        val selected = PreparedOwnerQuery(original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase { error("synthetic list failure") }) {}
        val runtime = OwnerQueryRuntime(selected, Duration.ofMillis(50))
        runtime.start()
        assertFailsWith<IllegalStateException> {
            runtime.accountListProxy.execute(com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery(0, 20, null, null))
        }
        runtime.close()
        assertEquals(true, runtime.shutdownComplete)
        original.close()
    }

    @Test
    fun `start admission close and non-restartability have explicit states`() {
        val closed = AtomicInteger()
        val runtime = OwnerQueryRuntime(prepared(close = { closed.incrementAndGet() }), Duration.ofSeconds(1))
        assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, assertIs<OwnerMetadataResult.Failure>(read(runtime).result.toCompletableFuture().join()).kind)
        assertFailsWith<MemberAuthorityUnavailableException> { runtime.authority.execute(command) }
        runtime.start()
        assertTrue(runtime.isRunning)
        assertEquals(OwnerMetadataFailure.RESOURCE_NOT_FOUND, assertIs<OwnerMetadataResult.Failure>(read(runtime).result.toCompletableFuture().join()).kind)
        assertSame(response, runtime.authority.execute(command))
        runtime.close()
        runtime.close()
        assertEquals(1, closed.get())
        assertEquals(true, runtime.shutdownComplete)
        assertFalse(runtime.isRunning)
        assertFails { runtime.start() }
        assertTrue(runtime.phase > WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE)
    }

    @Test
    fun `proxy drain denies new reads while allowing its authority callback`() {
        val result = CompletableFuture<OwnerMetadataResult>()
        val draining = CountDownLatch(1)
        val runtime = OwnerQueryRuntime(prepared(OwnerMetadataReader { _, _, _ -> OwnerMetadataCall(result, Duration.ofSeconds(5)) {} }),
            Duration.ofSeconds(2)) { draining.countDown(); System.nanoTime() }
        runtime.start()
        read(runtime)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val stopped = executor.submit { runtime.close() }
            assertTrue(draining.await(1, TimeUnit.SECONDS))
            assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, assertIs<OwnerMetadataResult.Failure>(read(runtime).result.toCompletableFuture().join()).kind)
            assertSame(response, runtime.authority.execute(command))
            result.complete(OwnerMetadataResult.Failure(OwnerMetadataFailure.RESOURCE_NOT_FOUND))
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
            assertFailsWith<MemberAuthorityUnavailableException> { runtime.authority.execute(command) }
        } finally {
            result.complete(OwnerMetadataResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(4, TimeUnit.SECONDS))
            runtime.close()
        }
    }

    @Test
    fun `Book create drain keeps in-flight authority available under one budget`() {
        val pending = CompletableFuture<BookCreateResult>()
        val closing = CountDownLatch(1)
        val original = prepared()
        val request = BookCreateProxyCommand(1, "fixture", "LINEAR_PERPETUAL", "ONE_WAY", "USDT", "Asia/Seoul", "book-key", null, null)
        val selected = PreparedOwnerQuery(
            original.issuer, original.authority, original.authorityCaller, original.reader, original.requestTimeout,
            accountListProxy = null,
            bookCreateProxy = ProxyBookCreateUseCase {
                BookCreateCall(pending, Duration.ofSeconds(2)) { pending.cancel(true) }
            },
        ) { budget ->
            assertTrue(pending.isDone)
            assertTrue(requireNotNull(budget) <= Duration.ofSeconds(2))
        }
        val runtime = OwnerQueryRuntime(selected, Duration.ofSeconds(2)) { closing.countDown(); System.nanoTime() }
        runtime.start()
        runtime.bookCreateProxy.execute(request)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val stopped = executor.submit { runtime.close() }
            assertTrue(closing.await(1, TimeUnit.SECONDS))
            val rejected = runtime.bookCreateProxy.execute(request).result.toCompletableFuture().join()
            assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, assertIs<BookCreateResult.Failure>(rejected).kind)
            assertFalse(stopped.isDone)
            assertSame(response, runtime.authority.execute(command))
            pending.complete(BookCreateResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
            stopped.get(3, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
            assertFailsWith<MemberAuthorityUnavailableException> { runtime.authority.execute(command) }
        } finally {
            pending.cancel(true)
            executor.shutdownNow()
            runtime.close()
            original.close()
        }
    }

    @Test
    fun `authority users finish before the owned client closes`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val returned = AtomicInteger()
        val runtime = OwnerQueryRuntime(prepared(check = CheckMemberAuthorityUseCase {
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            returned.incrementAndGet()
            response
        }, close = { assertEquals(1, returned.get()) }), Duration.ofSeconds(2))
        val executor = Executors.newFixedThreadPool(2)
        runtime.start()
        try {
            val query = executor.submit<MemberAuthorityResult> { runtime.authority.execute(command) }
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            val stopped = executor.submit { runtime.close() }
            assertFailsWith<TimeoutException> { stopped.get(50, TimeUnit.MILLISECONDS) }
            release.countDown()
            query.get(2, TimeUnit.SECONDS)
            stopped.get(2, TimeUnit.SECONDS)
            assertEquals(true, runtime.shutdownComplete)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(4, TimeUnit.SECONDS))
            runtime.close()
        }
    }

    @Test
    fun `expired drain forces cancellation and reports incomplete without granting a fresh close budget`() {
        val pending = CompletableFuture<OwnerMetadataResult>()
        var budget: Duration? = null
        val runtime = OwnerQueryRuntime(prepared(OwnerMetadataReader { _, _, _ -> OwnerMetadataCall(pending, Duration.ofSeconds(5)) {} }, close = {
            budget = it
            pending.complete(OwnerMetadataResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
        }), Duration.ofMillis(10))
        runtime.start()
        read(runtime)
        runtime.close()
        assertEquals(Duration.ZERO, budget)
        assertEquals(false, runtime.shutdownComplete)
        assertFalse(runtime.isRunning)
    }

    @Test
    fun `uncooperative authority is reported as incomplete rather than a successful join`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val runtime = OwnerQueryRuntime(prepared(check = CheckMemberAuthorityUseCase {
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            response
        }), Duration.ofMillis(10))
        val executor = Executors.newSingleThreadExecutor()
        runtime.start()
        try {
            val query = executor.submit<MemberAuthorityResult> { runtime.authority.execute(command) }
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            runtime.close()
            assertEquals(false, runtime.shutdownComplete)
            assertFalse(query.isDone)
            release.countDown()
            query.get(2, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(4, TimeUnit.SECONDS))
            runtime.close()
        }
    }

    @Test
    fun `cleanup failure preserves interruption and always completes the lifecycle callback`() {
        val callback = AtomicInteger()
        val runtime = OwnerQueryRuntime(prepared(close = { throw InterruptedException("synthetic") }), Duration.ofSeconds(1))
        runtime.start()
        try {
            runtime.stop { callback.incrementAndGet() }
            assertEquals(1, callback.get())
            assertEquals(false, runtime.shutdownComplete)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `invalid close budget does not consume the prepared owner`() {
        val closed = AtomicInteger()
        val prepared = prepared(close = { closed.incrementAndGet() })
        assertFailsWith<OwnerQueryPreparationException> { prepared.close(Duration.ofSeconds(-1)) }
        prepared.close()
        assertEquals(1, closed.get())
    }

    @Test
    fun `Spring lifecycle drains the runtime before connector stop and resource destruction`() {
        val events = mutableListOf<String>()
        GenericApplicationContext().use { context ->
            context.registerBean("resource", AutoCloseable::class.java, Supplier { AutoCloseable { events.add("resource") } },
                BeanDefinitionCustomizer { it.setDestroyMethodName("close") })
            context.registerBean("runtime", OwnerQueryRuntime::class.java, Supplier {
                OwnerQueryRuntime(prepared(close = { events.add("client") }), Duration.ofSeconds(1))
            }, BeanDefinitionCustomizer { it.setDependsOn("resource"); it.setDestroyMethodName("close") })
            context.registerBean("connector", SmartLifecycle::class.java, Supplier { object : SmartLifecycle {
                private var running = false
                override fun getPhase() = WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE
                override fun start() { running = true }
                override fun isRunning() = running
                override fun stop() { running = false; events.add("connector") }
            } })
            context.refresh()
        }
        assertEquals(listOf("client", "connector", "resource"), events)
    }
}
