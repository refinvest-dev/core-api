package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AccountCreateResponseDecoderTest {
    private val decoder = AccountCreateResponseDecoder()
    private val trace = "12345678901234567890123456789012"
    private val body = """{"id":"9223372036854775807","venue":"BINANCE","displayName":"원문 😀","status":"ARCHIVED","createdAt":"2026-11-30T00:00:00.000001Z"}"""
    private val unknown = """{"code":"CREATE_ACCOUNT_OUTCOME_UNKNOWN","message":"계정 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.","traceId":"$trace","retryable":true}"""

    @Test
    fun `passes original bytes only for validated public shapes`() {
        for ((status, raw) in listOf(201 to " $body ", 503 to unknown)) {
            val result = assertIs<AccountCreateResult.Relay>(decoder.decode(status, raw.toByteArray(), trace))
            assertEquals(status, result.status)
            assertContentEquals(raw.toByteArray(), result.body)
        }
    }

    @Test
    fun `invalid shapes and internal authentication codes are bad gateway`() {
        for ((status, raw) in listOf(
            201 to body.replace("9223372036854775807", "9223372036854775808"),
            201 to body.replace("원문 😀", """\uD800"""),
            201 to body.replace("\"venue\"", "\"ownerId\""),
            201 to body.replace("\"ARCHIVED\"", "\"DELETION_PENDING\""),
            503 to unknown.replace(trace, "different-trace"),
            503 to unknown.replace("true", "false"),
            503 to unknown.replace("계정 생성 결과를 확인할 수 없습니다.", "private database diagnostic"),
            503 to unknown + "{}",
            401 to unknown,
            403 to """{"code":"CALLER_NOT_ALLOWED","message":"요청을 처리할 수 없습니다.","traceId":"$trace","retryable":false}""",
        )) {
            val failure = assertIs<AccountCreateResult.Failure>(decoder.decode(status, raw.toByteArray(), trace))
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, failure.kind)
        }
    }
}
