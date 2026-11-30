package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse
import java.time.OffsetDateTime

internal class AccountCreateResponseDecoder {
    private val framing = OwnerWriteResponseFraming(codes, "CREATE_ACCOUNT_OUTCOME_UNKNOWN", unknownMessage,
        conflictMessage = "같은 키의 입력이 다릅니다.")

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, cancelled: () -> Boolean = { false }): AccountCreateResult = try {
        framing.validate(status, body, trace, cancelled, accountFields, ::checkAccount)
        AccountCreateResult.Relay(status, body)
    } catch (_: Exception) {
        AccountCreateResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    private fun checkAccount(values: Map<String, Any>) {
        val id = values.getValue("id") as String
        val number = id.toLongOrNull()
        val name = values.getValue("displayName") as String
        val created = values.getValue("createdAt") as String
        if (number == null || number <= 0 || number.toString() != id || values["venue"] != "BINANCE" ||
            values["status"] !in setOf("ACTIVE", "ARCHIVED") || name.codePointCount(0, name.length) !in 1..100 ||
            !utcTime.matches(created) || OffsetDateTime.parse(created).year !in 1..9999
        ) invalid()
    }

    private fun invalid(): Nothing = throw IllegalArgumentException("Invalid account creation response")

    companion object {
        const val MAX_BYTES = OwnerWriteResponseFraming.MAX_BYTES
        private const val unknownMessage = "계정 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요."
        private val utcTime = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z""")
        private val accountFields = setOf("id", "venue", "displayName", "status", "createdAt")
        private val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "CREATE_ACCOUNT_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
    }
}
