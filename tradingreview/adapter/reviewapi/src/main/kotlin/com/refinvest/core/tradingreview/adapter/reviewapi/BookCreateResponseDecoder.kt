package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse
import java.time.OffsetDateTime

internal class BookCreateResponseDecoder {
    private val framing = OwnerWriteResponseFraming(
        codes, "CREATE_BOOK_OUTCOME_UNKNOWN", "Book 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.",
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(
        status: Int, body: ByteArray, trace: String, accountId: Long, reviewTimezone: String, cancelled: () -> Boolean = { false },
    ): BookCreateResult = try {
        framing.validate(status, body, trace, cancelled, bookFields) { values ->
            val id = values.getValue("id") as String
            val number = id.toLongOrNull()
            val created = values.getValue("createdAt") as String
            require(accountId > 0 && values["tradingAccountId"] == accountId.toString() &&
                number != null && number > 0 && number.toString() == id && values["venue"] == "BINANCE" &&
                values["productFamily"] == "LINEAR_PERPETUAL" && values["positionMode"] == "ONE_WAY" &&
                values["settlementAsset"] == "USDT" && values["status"] == "ACTIVE" &&
                reviewTimezone.isNotBlank() && values["reviewTimezone"] == reviewTimezone &&
                utcTime.matches(created) && OffsetDateTime.parse(created).year in 1..9999)
        }
        BookCreateResult.Relay(status, body)
    } catch (_: Exception) {
        BookCreateResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    private companion object {
        val utcTime = Regex("""[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z""")
        val bookFields = setOf("id", "tradingAccountId", "venue", "productFamily", "positionMode", "settlementAsset", "reviewTimezone", "status", "createdAt")
        val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT"),
            410 to setOf("RESOURCE_DELETED"),
            422 to setOf("REVIEW_TIMEZONE_INVALID"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "CREATE_BOOK_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
    }
}
