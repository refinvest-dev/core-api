package com.refinvest.core.tradingreview.application.importsession

import com.refinvest.core.tradingreview.application.importsession.validate.ProxyImportValidateService
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ImportValidateProxyCommand
import com.refinvest.core.tradingreview.port.outbound.importsession.validate.ImportValidateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProxyImportValidateServiceTest {
    private val now = Instant.parse("2026-12-18T00:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val command = ImportValidateProxyCommand(31, """{"targetVersionSet":null}""".toByteArray(), "Key.1", "00-trace", "vendor=1")

    @Test
    fun `passes the command unchanged to the gateway once within the shorter of request and token budgets`() {
        for ((lifetime, expected) in listOf(60L to Duration.ofMillis(900), 0L to null, 1L to Duration.ofMillis(900))) {
            var tick = 0L
            var calls = 0
            val service = ProxyImportValidateService(OwnerQueryDelegationIssuer {
                tick = 100_000_000
                OwnerQueryDelegation("validate-token", now.plusSeconds(lifetime))
            }, ImportValidateGateway { request, delegation, budget ->
                calls++
                assertEquals(31L, request.sessionId)
                assertContentEquals(command.body, request.body)
                assertEquals("Key.1", request.idempotencyKey)
                assertEquals("00-trace", request.traceParent)
                assertEquals("vendor=1", request.traceState)
                assertEquals("validate-token", delegation.compactToken)
                assertEquals(expected, budget)
                ImportSessionRelayCall.completed(ImportSessionRelayResult.Relay(202, byteArrayOf()))
            }, Duration.ofSeconds(1), clock, { tick })
            val result = service.execute(command).result.toCompletableFuture().join()
            if (expected == null) {
                assertEquals(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, (result as ImportSessionRelayResult.Failure).kind)
                assertEquals(0, calls)
            } else {
                assertTrue(result is ImportSessionRelayResult.Relay)
                assertEquals(1, calls)
            }
        }
    }

    @Test
    fun `a token shorter than the request budget bounds the exchange`() {
        var seen: Duration? = null
        val service = ProxyImportValidateService(OwnerQueryDelegationIssuer { OwnerQueryDelegation("t", now.plusMillis(250)) },
            ImportValidateGateway { _, _, budget ->
                seen = budget
                ImportSessionRelayCall.completed(ImportSessionRelayResult.Relay(202, byteArrayOf()))
            }, Duration.ofSeconds(30), clock)
        service.execute(command).result.toCompletableFuture().join()
        assertEquals(Duration.ofMillis(250), seen)
    }

    @Test
    fun `a signer failure or a clock that moved backwards never reaches the gateway`() {
        val signer = ProxyImportValidateService(OwnerQueryDelegationIssuer { throw OwnerQueryDelegationUnavailable() },
            ImportValidateGateway { _, _, _ -> error("must not relay") }, Duration.ofSeconds(1), clock)
        val failure = signer.execute(command).result.toCompletableFuture().join() as ImportSessionRelayResult.Failure
        assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, failure.kind)

        var tick = 10L
        val backwards = ProxyImportValidateService(OwnerQueryDelegationIssuer {
            tick = 0
            OwnerQueryDelegation("t", now.plusSeconds(60))
        }, ImportValidateGateway { _, _, _ -> error("must not relay") }, Duration.ofSeconds(1), clock, { tick })
        assertEquals(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED,
            (backwards.execute(command).result.toCompletableFuture().join() as ImportSessionRelayResult.Failure).kind)
    }

    @Test
    fun `the gateway call keeps its own cancellation handle`() {
        val result = CompletableFuture<ImportSessionRelayResult>()
        val call = ImportSessionRelayCall(result, Duration.ofSeconds(1)) { result.cancel(true) }
        val service = ProxyImportValidateService(OwnerQueryDelegationIssuer { OwnerQueryDelegation("t", now.plusSeconds(60)) },
            ImportValidateGateway { _, _, _ -> call }, Duration.ofSeconds(1), clock)
        assertSame(call, service.execute(command))
        call.cancel()
        assertTrue(result.isCancelled)
    }

    @Test
    fun `the request budget must be positive and at most one minute`() {
        for (bad in listOf(Duration.ZERO, Duration.ofSeconds(61))) {
            assertFailsWith<IllegalArgumentException> {
                ProxyImportValidateService(OwnerQueryDelegationIssuer { throw OwnerQueryDelegationUnavailable() },
                    ImportValidateGateway { _, _, _ -> error("unused") }, bad, clock)
            }
        }
    }
}
