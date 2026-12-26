package com.refinvest.core.tradingreview.application.analysis

import com.refinvest.core.tradingreview.application.analysis.relay.ProxyAnalysisService
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.AnalysisProxyCommand
import com.refinvest.core.tradingreview.port.outbound.analysis.relay.AnalysisGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class ProxyAnalysisServiceTest {
    private val now = Instant.parse("2026-12-27T00:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val command = AnalysisProxyCommand(AnalysisRequest.RunRead("71"), "00-trace", "vendor=1")
    private val unused = AnalysisGateway { _, _, _, _, _ -> error("must not relay") }

    private fun service(
        issuer: OwnerQueryDelegationIssuer, gateway: AnalysisGateway, timeout: Duration = Duration.ofSeconds(1), nanoTime: () -> Long = { 0 },
    ) = ProxyAnalysisService(AnalysisOperation.RUN_READ, issuer, gateway, timeout, clock, nanoTime)

    private fun failure(service: ProxyAnalysisService) =
        assertIs<AnalysisRelayResult.Failure>(service.execute(command).result.toCompletableFuture().join()).kind

    @Test
    fun `relays the request once within the shorter of the request and token budgets`() {
        for ((lifetime, budget) in listOf(60_000L to 900L, 250L to 250L)) {
            var tick = 0L
            val call = AnalysisRelayCall.completed(AnalysisRelayResult.Relay(200, byteArrayOf()))
            var calls = 0
            val service = service({
                tick = 100_000_000
                OwnerQueryDelegation("run-token", now.plusMillis(lifetime))
            }, { request, traceParent, traceState, delegation, seen ->
                calls++
                assertSame(command.request, request)
                assertEquals("00-trace", traceParent)
                assertEquals("vendor=1", traceState)
                assertEquals("run-token", delegation.compactToken)
                assertEquals(Duration.ofMillis(budget), seen)
                call
            }) { tick }
            assertSame(call, service.execute(command))
            assertEquals(1, calls)
        }
    }

    @Test
    fun `a failed signature an expired token and a spent budget never reach Go`() {
        assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, failure(service({ throw OwnerQueryDelegationUnavailable() }, unused)))
        assertEquals(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, failure(service({ OwnerQueryDelegation("t", now) }, unused)))
        for (after in listOf(1_000_000_000L, -1L)) {
            var tick = 0L
            val slow = service({
                tick = after
                OwnerQueryDelegation("t", now.plusSeconds(60))
            }, unused) { tick }
            assertEquals(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, failure(slow))
        }
    }

    @Test
    fun `serves only its own operation and never signs for another`() {
        val service = service({ error("must not sign") }, unused)
        assertFailsWith<IllegalArgumentException> { service.execute(AnalysisProxyCommand(AnalysisRequest.ReviewRead("71"), null, null)) }
        for (bad in listOf(Duration.ZERO, Duration.ofSeconds(61))) {
            assertFailsWith<IllegalArgumentException> { service({ error("unused") }, unused, bad) }
        }
    }
}
