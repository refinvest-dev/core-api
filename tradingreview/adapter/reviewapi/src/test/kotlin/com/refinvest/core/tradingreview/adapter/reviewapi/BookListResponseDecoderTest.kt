package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.BookListReader
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.jupiter.api.Test

class BookListResponseDecoderTest {
    private val decoder = BookListResponseDecoder()
    private val trace = "12345678901234567890123456789012"
    private val item = """{"id":"9223372036854775807","tradingAccountId":"9223372036854775806","venue":"BINANCE","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"계정 <&>","status":"ARCHIVED","createdAt":"2026-11-28T00:00:00.123456Z"}"""
    private val query = BookListReader.Request(9223372036854775806, 0, 1, null, null)

    private fun page(items: String = item, page: String = "0", size: String = "1", total: String = "1") =
        """{"items":[$items],"page":$page,"size":$size,"total":$total}"""

    private fun rejected(bytes: ByteArray, request: BookListReader.Request = query) {
        assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR,
            assertIs<BookListResult.Failure>(decoder.decode(200, bytes, request, trace)).kind)
    }

    @Test
    fun `bigint IDs and total never pass through floating point`() {
        val result = assertIs<BookListResult.Page>(decoder.decode(200, page(total = Long.MAX_VALUE.toString()).toByteArray(), query, trace))
        assertEquals(Long.MAX_VALUE, result.total)
        assertEquals(Long.MAX_VALUE.toString(), result.items.single().id)
        assertEquals("2026-11-28T00:00:00.123456Z", result.items.single().createdAt.toString())
        assertEquals(1, result.size)

        val empty = assertIs<BookListResult.Page>(decoder.decode(200,
            page(items = "", page = Int.MAX_VALUE.toString(), size = "100", total = "2").toByteArray(), query.copy(page = Int.MAX_VALUE, size = 100), trace))
        assertEquals(emptyList(), empty.items)
        assertEquals(2, empty.total)
    }

    @Test
    fun `strict shape numeric text metadata and cross field relations reject corruption`() {
        val good = page()
        for (bad in listOf(
            good.replace("\"tradingAccountId\":\"9223372036854775806\"", "\"tradingAccountId\":\"1\""),
            good.replace("LINEAR_PERPETUAL", "SPOT"), good.replace("ONE_WAY", "HEDGE"),
            good.replace("\"USDT\"", "\"BTC\""),
            good.replace("\"reviewTimezone\":", "\"displayName\":\"private\",\"reviewTimezone\":"),
            good.replace("\"status\":", "\"latestRevisionId\":null,\"status\":"),
        )) rejected(bad.toByteArray())
        val cases = listOf(
            good.dropLast(1) + ",\"page\":0}", good.dropLast(1) + ",\"extra\":0}", good.replace(",\"total\":1", ""),
            page(page="1"),page(size="2"),page(total="-1"),page(total="9223372036854775808"),page(total="1.0"),page(total="1e0"),page(total="-0"),
            page(total="\"1\""),page(items=""),page(items="$item,$item"),page(items="null"),good+"{}",
            good.replace("9223372036854775807","9223372036854775808"),good.replace("9223372036854775807","01"),
            good.replace("9223372036854775807","0"),good.replace("\"BINANCE\"","\"other\""),good.replace("ARCHIVED","DELETION_PENDING"),
            good.replace("계정 <&>",""),good.replace("계정 <&>","bad\\nname"),good.replace("계정 <&>","\\uD800"),
            good.replace("2026-11-28T00:00:00.123456Z","2026-11-28T09:00:00+09:00"),
            good.replace("2026-11-28T00:00:00.123456Z","2026-02-30T00:00:00Z"),
            good.replace("2026-11-28T00:00:00.123456Z","2026-11-28T00:00:60Z"),
            good.replace("\"id\":", "\"id\":\"1\",\"id\":"),good.replace("[$item]","[[$item]]"),
        )
        cases.forEachIndexed { index, value ->
            try { rejected(value.toByteArray()) } catch (error: AssertionError) { throw AssertionError("case $index", error) }
        }
        rejected(good.toByteArray() + byteArrayOf(-1))
    }

    @Test
    fun `raw item bytes include whitespace and escape sequences`() {
        val plain = item.replace("계정 <&>","x")
        val padding = 16384 - plain.toByteArray().size
        val exact = plain.dropLast(1) + " ".repeat(padding) + "}"
        assertEquals(16384, exact.toByteArray().size)
        assertIs<BookListResult.Page>(decoder.decode(200,page(items=exact).toByteArray(),query,trace))
        rejected(page(items=exact.dropLast(1)+" }").toByteArray())
        rejected(page(items=plain.replace("\"x\"","\""+"\\u003c".repeat(2800)+"\"")).toByteArray())
    }

    @Test
    fun `valid hundred item page uses depth and token budget while total bytes stay bounded`() {
        val items = (100 downTo 1).joinToString(",") { item.replace(Long.MAX_VALUE.toString(),it.toString()).replace("계정 <&>","x".repeat(16000)) }
        val bytes = page(items=items,size="100",total="100").toByteArray()
        val request = query.copy(size=100)
        assertIs<BookListResult.Page>(decoder.decode(200,bytes,request,trace))
        val cap = 2 * 1024 * 1024
        val exact = bytes + ByteArray(cap - bytes.size) { 32 }
        assertIs<BookListResult.Page>(decoder.decode(200,exact,request,trace))
        rejected(exact+byteArrayOf(32),request)
        rejected(page(items=(1..101).joinToString(","){item.replace(Long.MAX_VALUE.toString(),it.toString())},size="100",total="101").toByteArray(),request)
        rejected(page(items=item+","+item.replace(Long.MAX_VALUE.toString(),"1").replace("2026-11-28","2026-11-29"),size="2",total="2").toByteArray(),query.copy(size=2))
        rejected(page(items=item.replace(Long.MAX_VALUE.toString(),"1")+","+item,size="2",total="2").toByteArray(),query.copy(size=2))
    }

    @Test
    fun `registry is exact and cancellation cannot return a page`() {
        val error="""{"code":"MEMBER_ACCESS_DENIED","message":"Access denied","traceId":"$trace","retryable":false}"""
        assertEquals(OwnerMetadataFailure.MEMBER_ACCESS_DENIED,assertIs<BookListResult.Failure>(decoder.decode(403,error.toByteArray(),query,trace)).kind)
        for (raw in listOf(error.replace("Access denied","sensitive detail"),error.replace(trace,"wrong"),error.replace("false","true"))) {
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR,assertIs<BookListResult.Failure>(decoder.decode(403,raw.toByteArray(),query,trace)).kind)
        }
        assertIs<BookListResult.Failure>(decoder.decode(200,page().toByteArray(),query,trace){true})
    }
}
