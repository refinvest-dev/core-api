package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpClient
import java.net.http.HttpHeaders
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class BookCreateResponseDecoderTest {
    private val decoder = BookCreateResponseDecoder()
    private val trace = "12345678901234567890123456789012"
    private val parent = 9223372036854775806L
    private val zone = "SystemV/EST5"
    private val book = """{ "status":"ACTIVE","createdAt":"2026-11-30T00:00:00.000001Z","id":"9223372036854775807","tradingAccountId":"$parent","venue":"BINANCE","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"$zone" }"""
    private val unknown = error("CREATE_BOOK_OUTCOME_UNKNOWN", "Book 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.", true)

    @Test
    fun `exact Book result and public errors retain original bytes`() {
        val valid = mapOf(
            201 to " $book\n ",
            403 to error("MEMBER_ACCESS_DENIED"),
            404 to error("RESOURCE_NOT_FOUND"),
            409 to error("IDEMPOTENCY_PAYLOAD_CONFLICT"),
            410 to error("RESOURCE_DELETED"),
            422 to error("REVIEW_TIMEZONE_INVALID"),
            500 to error("INTERNAL_ERROR"),
            503 to unknown,
            504 to error("REQUEST_DEADLINE_EXCEEDED", retryable = true),
        )

        for ((status, raw) in valid) {
            val bytes = raw.toByteArray()
            val result = assertIs<BookCreateResult.Relay>(decoder.decode(status, bytes, trace, parent, zone))
            assertEquals(status, result.status)
            assertContentEquals(bytes, result.body)
        }
    }

    @Test
    fun `mismatched ownership fields and internal failures produce safe bad gateway`() {
        val malformed = listOf(
            201 to book.replace("\"$parent\"", "\"17\""),
            201 to book.replace("\"$parent\"", "$parent"),
            201 to book.replace("9223372036854775807", "9223372036854775808"),
            201 to book.replace(zone, "UTC"),
            201 to book.replace("ACTIVE", "ARCHIVED"),
            201 to book.replace("000001Z", "000001+01:00"),
            201 to book.replace("\"status\"", "\"displayName\""),
            201 to book.replace("\"status\":\"ACTIVE\"", "\"status\":\"ACTIVE\", \"status\":\"ACTIVE\""),
            201 to book + "{}",
            401 to error("SERVICE_AUTHENTICATION_FAILED"),
            403 to error("CALLER_NOT_ALLOWED"),
            404 to error("RESOURCE_DELETED"),
            503 to error("CREATE_ACCOUNT_OUTCOME_UNKNOWN", retryable = true),
            503 to unknown.replace(trace, "unbound-trace"),
            503 to unknown.replace("true", "false"),
            503 to unknown.replace("Book 생성 결과를 확인할 수 없습니다.", "internal diagnostic"),
        )
        for ((status, raw) in malformed) {
            val result = assertIs<BookCreateResult.Failure>(decoder.decode(status, raw.toByteArray(), trace, parent, zone))
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, result.kind)
        }
    }

    @Test
    fun `response headers reject redirects auth challenges encoding and oversized bodies`() {
        val valid = mapOf("content-type" to listOf("application/json"), "cache-control" to listOf("no-store"))
        decoder.checkHeaders(info(201, valid))
        for ((key, value) in listOf("location" to "/elsewhere", "www-authenticate" to "Bearer", "content-encoding" to "gzip",
            "content-length" to "16385", "cache-control" to "private")) {
            assertFailsWith<IllegalArgumentException> { decoder.checkHeaders(info(201, valid + (key to listOf(value)))) }
        }
        assertFailsWith<IllegalArgumentException> { decoder.checkHeaders(info(307, valid)) }
    }

    private fun error(code: String, message: String = "요청을 처리할 수 없습니다.", retryable: Boolean = false) =
        """{ "traceId":"$trace", "message":"$message","code":"$code","retryable":$retryable }"""

    private fun info(status: Int, headers: Map<String, List<String>>): HttpResponse.ResponseInfo = object : HttpResponse.ResponseInfo {
        override fun statusCode() = status
        override fun headers() = HttpHeaders.of(headers) { _, _ -> true }
        override fun version() = HttpClient.Version.HTTP_1_1
    }
}
