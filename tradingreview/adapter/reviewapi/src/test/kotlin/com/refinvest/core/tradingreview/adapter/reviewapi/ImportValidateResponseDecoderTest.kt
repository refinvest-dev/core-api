package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.TRACE
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.UNKNOWN_MESSAGE
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.error
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.session
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

// One row per entry of the ADR-099 response/error table, plus the shapes that must NOT be relayed.
class ImportValidateResponseDecoderTest {
    private val decoder = ImportValidateResponseDecoder()

    private fun decode(status: Int, body: String, trace: String = TRACE, id: Long = 21) =
        decoder.decode(status, body.toByteArray(), trace, id) { false }

    private fun assertRelayed(status: Int, body: String) {
        val relay = assertInstanceOf(ImportSessionRelayResult.Relay::class.java, decode(status, body), "$status $body")
        assertEquals(status, relay.status)
        assertArrayEquals(body.toByteArray(), relay.body)
    }

    private fun assertHidden(status: Int, body: String, trace: String = TRACE, id: Long = 21) {
        val failure = assertInstanceOf(ImportSessionRelayResult.Failure::class.java, decode(status, body, trace, id), "$status $body")
        assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, failure.kind)
    }

    @Test
    fun `202 relays the current Session byte for byte in every state a replay can return`() {
        for (state in listOf("VALIDATING", "ACCEPTED", "REJECTED", "PROCESSING_FAILED")) assertRelayed(202, session(state))
        // A replay after the original admission may already be terminal, or follow a Raw-only deletion of one slot.
        assertRelayed(202, session("VALIDATING", rawDeleted = true))
        assertRelayed(202, session("ACCEPTED", rawDeleted = true))
    }

    @Test
    fun `202 is bound to the path Session and no other success status is relayed`() {
        assertHidden(202, session("VALIDATING", id = "22"))
        assertHidden(200, session("VALIDATING"))
        assertHidden(201, session("VALIDATING"))
        // The exact int64 maximum is a legal Session ID and is compared as its canonical decimal text.
        val max = session("VALIDATING", id = "9223372036854775807", book = "5")
        assertInstanceOf(ImportSessionRelayResult.Relay::class.java, decoder.decode(202, max.toByteArray(), TRACE, Long.MAX_VALUE) { false })
        assertHidden(202, max)
    }

    @Test
    fun `malformed or leaking 202 bodies are hidden`() {
        val wire = session("ACCEPTED")
        for (invalid in listOf("", "{}", wire + "{}", wire.replace("\"status\":\"ACCEPTED\"", "\"status\":\"DONE\""),
            wire.replace("\"qualitySummary\":", "\"objectKey\":\"private\",\"qualitySummary\":"),
            wire.replace("\"createdLedgerRevisionId\":\"1a5df506-27c3-46a9-bfa0-ccf1f8b25a81\"", "\"createdLedgerRevisionId\":null"),
            session("VALIDATING").replace("\"failure\":null", "\"failure\":{\"code\":\"X\"}"),
            session("VALIDATING").replace("\"id\":\"21\"", "\"id\":\"21\",\"id\":\"21\""))) {
            assertHidden(202, invalid)
        }
    }

    @Test
    fun `registered ADR-099 errors are relayed with their own retryable flag`() {
        val table = listOf(
            400 to ("REQUEST_INVALID" to false), 400 to ("IDEMPOTENCY_KEY_INVALID" to false),
            403 to ("MEMBER_ACCESS_DENIED" to false), 404 to ("RESOURCE_NOT_FOUND" to false),
            409 to ("IDEMPOTENCY_PAYLOAD_CONFLICT" to false), 409 to ("RESOURCE_STATE_CONFLICT" to false),
            409 to ("ARTIFACT_ROLE_CONFLICT" to false), 409 to ("CONCURRENT_MODIFICATION" to true),
            410 to ("RESOURCE_DELETED" to false), 410 to ("SOURCE_ARTIFACT_EXPIRED" to false), 410 to ("SOURCE_ARTIFACT_DELETED" to false),
            422 to ("MISSING_REQUIRED_ARTIFACT" to false), 422 to ("VERSION_UNAVAILABLE" to false),
            500 to ("INTERNAL_ERROR" to false),
            503 to ("AUTHORITY_UNAVAILABLE" to true), 503 to ("TRADING_REVIEW_UNAVAILABLE" to true),
            504 to ("REQUEST_DEADLINE_EXCEEDED" to true),
        )
        for ((status, entry) in table) assertRelayed(status, error(entry.first, entry.second))
        assertRelayed(503, error("VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN", true, UNKNOWN_MESSAGE))
    }

    @Test
    fun `a wrong retryable flag is never relayed or rewritten`() {
        // Only CONCURRENT_MODIFICATION is a retryable 4xx. Every other 4xx and 500 is false; 503 and 504 are true.
        for (status in listOf(400, 403, 404, 409, 410, 422, 500)) {
            val code = mapOf(400 to "REQUEST_INVALID", 403 to "MEMBER_ACCESS_DENIED", 404 to "RESOURCE_NOT_FOUND",
                409 to "RESOURCE_STATE_CONFLICT", 410 to "RESOURCE_DELETED", 422 to "VERSION_UNAVAILABLE", 500 to "INTERNAL_ERROR").getValue(status)
            assertHidden(status, error(code, true))
        }
        assertHidden(409, error("CONCURRENT_MODIFICATION", false))
        assertHidden(409, error("IDEMPOTENCY_PAYLOAD_CONFLICT", true))
        for (code in listOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE")) assertHidden(503, error(code, false))
        assertHidden(503, error("VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN", false, UNKNOWN_MESSAGE))
        assertHidden(504, error("REQUEST_DEADLINE_EXCEEDED", false))
    }

    @Test
    fun `internal service delegation and caller failures become the opaque upstream error`() {
        assertHidden(401, error("SERVICE_AUTHENTICATION_FAILED", false))
        assertHidden(401, error("USER_DELEGATION_INVALID", false))
        assertHidden(403, error("CALLER_NOT_ALLOWED", false))
    }

    @Test
    fun `codes outside the table for their status, other operations' outcomes and altered text are hidden`() {
        for ((status, code, retryable) in listOf(
            Triple(410, "MEMBER_ACCESS_DENIED", false), Triple(422, "REQUEST_INVALID", false), Triple(404, "RESOURCE_DELETED", false),
            Triple(409, "VERSION_UNAVAILABLE", false), Triple(500, "UNKNOWN", false), Triple(400, "SOURCE_ARTIFACT_EXPIRED", false),
            // Another operation's outcome-unknown code, or an unregistered 429/302/501.
            Triple(503, "CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN", true), Triple(503, "UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN", true),
            Triple(503, "DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN", true), Triple(429, "REQUEST_INVALID", true),
            Triple(302, "REQUEST_INVALID", false), Triple(501, "INTERNAL_ERROR", false),
        )) assertHidden(status, error(code, retryable))
        assertHidden(503, error("VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN", true, "다른 메시지"))
        assertHidden(409, error("IDEMPOTENCY_PAYLOAD_CONFLICT", false, "다른 메시지"))
        assertHidden(400, error("REQUEST_INVALID", false, trace = "f".repeat(32)))
        assertHidden(400, error("REQUEST_INVALID", false).replace("}", ",\"detail\":\"x\"}"))
        assertHidden(400, "")
    }
}
