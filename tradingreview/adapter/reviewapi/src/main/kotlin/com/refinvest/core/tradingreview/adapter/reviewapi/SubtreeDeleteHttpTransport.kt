package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

internal enum class DeletionSubtree(
    val collection: String,
    val targetType: String,
    val scope: String,
    val outcomeCode: String,
    val outcomeMessage: String,
    val extraCodes: Map<Int, Set<String>> = emptyMap(),
    val retryableCodes: Set<String> = emptySet(),
    val legacyScope: String? = null,
) {
    BOOK("books", "TRADING_BOOK", "BOOK_SUBTREE", "DELETE_BOOK_OUTCOME_UNKNOWN",
        "Book 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 Book으로 다시 시도해 주세요."),
    ACCOUNT("accounts", "TRADING_ACCOUNT", "ACCOUNT_SUBTREE", "DELETE_ACCOUNT_OUTCOME_UNKNOWN",
        "Account 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 Account로 다시 시도해 주세요."),

    // Raw-only has its own receipt and one more retryable 409 (rollback-proven CONCURRENT_MODIFICATION).
    RAW_ARTIFACT("source-artifacts", "TRADING_SOURCE_ARTIFACT", "RAW_ONLY", "DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN",
        "원본 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 원본으로 다시 시도해 주세요.",
        extraCodes = mapOf(409 to setOf("CONCURRENT_MODIFICATION")), retryableCodes = setOf("CONCURRENT_MODIFICATION")),

    // A request admitted before the handover keeps its stored IMPORT_SUBTREE spelling.
    IMPORT_SESSION("import-sessions", "TRADING_IMPORT_SESSION", "IMPORT_SESSION_SUBTREE", "DELETE_IMPORT_SESSION_OUTCOME_UNKNOWN",
        "가져오기 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 가져오기로 다시 시도해 주세요.",
        extraCodes = mapOf(409 to setOf("CONCURRENT_MODIFICATION")), retryableCodes = setOf("CONCURRENT_MODIFICATION"),
        legacyScope = "IMPORT_SUBTREE"),
}

internal class SubtreeDeleteHttpTransport(options: OwnerMetadataHttpOptions, private val subtree: DeletionSubtree) : AutoCloseable {
    init {
        val retry = System.getProperty("jdk.httpclient.enableAllMethodRetry")
        require(retry != "" && !retry.equals("true", ignoreCase = true)) { "Automatic write retries are disabled for deletion" }
    }

    private val transport = OwnerQueryHttpTransport<SubtreeDeleteResult>(options, SubtreeDeleteResult::Failure)
    private val decoder = SubtreeDeleteResponseDecoder(subtree)

    fun delete(
        id: Long, key: String, traceParent: String?, traceState: String?, delegation: OwnerQueryDelegation, budget: Duration,
    ): SubtreeDeleteCall {
        if (id <= 0 || !keyPattern.matches(key)) {
            return SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            "/internal/trading-review/v1/${subtree.collection}/$id", traceParent, traceState,
            delegation, budget, OwnerResponseFraming.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder -> builder.header("Idempotency-Key", key).DELETE() },
        ) { status, body, trace, cancelled ->
            decoder.decode(status, body, trace, id, cancelled)
        }

        return SubtreeDeleteCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
