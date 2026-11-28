package com.refinvest.core.tradingreview.application.ownerquery

import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery
import com.refinvest.core.tradingreview.port.outbound.ownerquery.AccountListReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProxyAccountListServiceTest {
    private val now=Instant.parse("2026-11-28T00:00:00Z")
    private val clock=Clock.fixed(now,ZoneOffset.UTC)
    private val query=AccountListQuery(Int.MAX_VALUE,100,null,null)

    @Test fun `issuer time and token lifetime reduce request budget on the principal thread`() {
        var tick=0L
        val caller=Thread.currentThread()
        val service=ProxyAccountListService(OwnerQueryDelegationIssuer {
            assertSame(caller,Thread.currentThread());tick=100_000_000
            OwnerQueryDelegation("list-token",now.plusSeconds(60))
        },AccountListReader {request,token,budget ->
            assertEquals(Int.MAX_VALUE,request.page)
            assertEquals(100,request.size)
            assertEquals("list-token",token.compactToken)
            assertEquals(Duration.ofMillis(900),budget)
            AccountListCall.completed(AccountListResult.Page(emptyList(),request.page,request.size,2))
        },Duration.ofSeconds(1),clock,{tick})
        assertIsPage(service.execute(query))
    }

    @Test fun `bad paging signer failure and expiry never call reader`() {
        for(kind in listOf("page","size","signer","expiry")) {
            var issued=0
            val service=ProxyAccountListService(OwnerQueryDelegationIssuer {
                issued++
                if(kind=="signer")throw OwnerQueryDelegationUnavailable()
                OwnerQueryDelegation("token",now)
            },AccountListReader {_,_,_->error("must not read")},Duration.ofSeconds(1),clock)
            val input=when(kind){"page"->query.copy(page=-1);"size"->query.copy(size=0);else->query}
            val result=service.execute(input).result.toCompletableFuture().join() as AccountListResult.Failure
            val expected=when(kind){"page","size"->OwnerMetadataFailure.INVALID_REQUEST;"signer"->OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR;else->OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED}
            assertEquals(expected,result.kind)
            assertEquals(if(kind in listOf("page","size"))0 else 1,issued)
        }
    }

    @Test fun `cancel handle remains attached to the actual asynchronous operation`() {
        val result=CompletableFuture<AccountListResult>()
        val call=AccountListCall(result,Duration.ofSeconds(1)){result.cancel(true)}
        val service=ProxyAccountListService(OwnerQueryDelegationIssuer{OwnerQueryDelegation("list-token",now.plusSeconds(60))},
            AccountListReader{_,_,_->call},Duration.ofSeconds(1),clock)
        assertSame(call,service.execute(query))
        call.cancel()
        assertTrue(result.isCancelled)
    }

    private fun assertIsPage(call:AccountListCall) {assertTrue(call.result.toCompletableFuture().join() is AccountListResult.Page)}
}
