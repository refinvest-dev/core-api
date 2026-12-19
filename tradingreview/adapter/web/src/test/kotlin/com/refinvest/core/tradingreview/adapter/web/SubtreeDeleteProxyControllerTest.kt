package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.artifact.TradingSourceArtifactController
import com.refinvest.core.tradingreview.adapter.web.book.TradingBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.adapter.web.importsession.TradingImportSessionController
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.shared.kernel.member.MemberId
import com.refinvest.core.tradingreview.port.inbound.account.delete.DeleteTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.deletion.TradingDeletion
import com.refinvest.core.tradingreview.port.inbound.book.delete.DeleteTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.get.GetTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.DeleteTradingImportSessionUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.DeleteTradingSourceArtifactUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper

class SubtreeDeleteProxyControllerTest {
    private val book = Long.MAX_VALUE
    private val trace = "12345678901234567890123456789012"
    private val path = "/trading-books/$book"

    @Test
    fun `selected DELETE relays status and body and does not fall back on failure`() {
        val raw = """{ "marker":"preserve 원문" }""".toByteArray()
        for (code in listOf(202, 503)) {
            val mvc = mvc { command ->
                assertEquals(book, command.bookId)
                assertEquals("same.Key", command.idempotencyKey)
                assertEquals(trace, command.traceParent?.split('-')?.get(1))
                SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(code, raw))
            }
            val pending = mvc.perform(delete(path).header("Idempotency-Key", "same.Key")
                .header("traceparent", "00-$trace-1234567890123456-01"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
        }
        val unavailable = mvc { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)) }
        val pending = unavailable.perform(delete(path).header("Idempotency-Key", "same.Key"))
            .andExpect(request().asyncStarted()).andReturn()
        unavailable.perform(asyncDispatch(pending)).andExpect(status().isBadGateway)
            .andExpect(jsonPath("$.code").value("UPSTREAM_SERVICE_ERROR")).andExpect(jsonPath("$.retryable").value(true))
    }

    @Test
    fun `invalid path body and key never reach either write path`() {
        val mvc = mvc { error("Invalid request reached Go relay") }
        for (target in listOf("0", "01", "-1", "+1", "%31", "9223372036854775808", "$book?scope=raw")) {
            mvc.perform(delete(URI("/trading-books/$target")).header("Idempotency-Key", "same.Key"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        mvc.perform(delete(path).header("Idempotency-Key", "same.Key").content("{}"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        for (keys in listOf(emptyArray(), arrayOf("one", "two"), arrayOf("one,two"))) {
            val request = delete(path)
            if (keys.isNotEmpty()) request.header("Idempotency-Key", *keys)
            mvc.perform(request).andExpect(status().isBadRequest).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        }
    }

    @Test
    fun `selected Account DELETE preserves the response and never calls legacy deletion`() {
        val raw = """{ "marker":"접수 원문" }""".toByteArray()
        for (code in listOf(202, 409, 503)) {
            val mvc = accountMvc(ProxyAccountDeleteUseCase { command ->
                assertEquals(book, command.accountId)
                assertEquals("same.Key", command.idempotencyKey)
                assertEquals(trace, command.traceParent?.split('-')?.get(1))
                SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(code, raw))
            })
            val pending = mvc.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "same.Key")
                .header("traceparent", "00-$trace-1234567890123456-01"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
        }
        val invalid = accountMvc(ProxyAccountDeleteUseCase { error("Invalid request reached Go relay") })
        invalid.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "one", "two"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        invalid.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "same.Key").content("{}"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
    }

    @Test
    fun `unselected Account DELETE keeps the legacy response and missing key error`() {
        val now = Instant.parse("2026-12-03T03:00:00Z")
        val legacy = accountMvc(null, DeleteTradingAccountUseCase { command ->
            assertEquals(book, command.id.value)
            assertEquals("same.Key", command.key)
            TradingDeletion(19, MemberId(1), "TRADING_ACCOUNT", book, "ACCOUNT_SUBTREE", "REQUESTED",
                1, 1, 3, now, now, now, now.plusSeconds(720 * 3600))
        })
        legacy.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "same.Key"))
            .andExpect(status().isAccepted).andExpect(jsonPath("$.id").value("19"))
        legacy.perform(delete("/trading-accounts/$book"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
    }

    @Test
    fun `selected Raw-only DELETE preserves status body and the key and never calls legacy deletion`() {
        val raw = """{ "marker":"접수 원문" }""".toByteArray()
        for (code in listOf(202, 403, 404, 409, 410, 500, 503, 504)) {
            val seen = mutableListOf<Triple<Long, String, String?>>()
            val mvc = artifactMvc(ProxyImportArtifactDeleteUseCase { command ->
                seen += Triple(command.artifactId, command.idempotencyKey, command.traceParent?.split('-')?.get(1))
                SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(code, raw))
            })
            val pending = mvc.perform(delete("/trading-source-artifacts/$book").header("Idempotency-Key", "Same.Key")
                .header("traceparent", "00-$trace-1234567890123456-01"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
            // The largest ID is relayed without loss and the key keeps its case.
            assertEquals(listOf(Triple<Long, String, String?>(book, "Same.Key", trace)), seen)
        }
    }

    @Test
    fun `selected Raw-only DELETE relays the canonical ID for the old numeric spellings`() {
        val ids = mutableListOf<Long>()
        val mvc = artifactMvc(ProxyImportArtifactDeleteUseCase { command ->
            ids += command.artifactId
            SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(202, "{}".toByteArray()))
        })
        for (spelling in listOf("007", "+7", "7", "0x7")) {
            mvc.perform(delete("/trading-source-artifacts/$spelling").header("Idempotency-Key", "k")).andExpect(request().asyncStarted())
        }
        assertEquals(listOf(7L, 7L, 7L, 7L), ids)

        val rejected = artifactMvc(ProxyImportArtifactDeleteUseCase { error("Invalid ID reached Go relay") })
        for (invalid in listOf("0", "-7", "abc", "9223372036854775808", "1.5", "7;x=1")) {
            rejected.perform(delete("/trading-source-artifacts/$invalid").header("Idempotency-Key", "k"))
                .andExpect(status().isBadRequest).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
    }

    @Test
    fun `selected Raw-only DELETE rejects bad requests before Go and hides internal failures`() {
        val invalid = artifactMvc(ProxyImportArtifactDeleteUseCase { error("Invalid request reached Go relay") })
        val path = "/trading-source-artifacts/$book"
        invalid.perform(delete(path)).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        invalid.perform(delete(path).header("Idempotency-Key", "one", "two"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        invalid.perform(delete(path).header("Idempotency-Key", "한글"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        invalid.perform(delete(path).header("Idempotency-Key", "k").content("{}"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        invalid.perform(delete("$path?force=true").header("Idempotency-Key", "k"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))

        val expected = listOf(
            OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to (502 to true),
            OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE to (503 to true),
            OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to (504 to true),
        )
        for ((kind, outcome) in expected) {
            val mvc = artifactMvc(ProxyImportArtifactDeleteUseCase { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(kind)) })
            val pending = mvc.perform(delete(path).header("Idempotency-Key", "k")).andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(outcome.first))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.retryable").value(outcome.second)).andExpect(jsonPath("$.traceId").isString)
                .andExpect(jsonPath("$.code").isString).andExpect(jsonPath("$.message").isString)
        }
    }

    @Test
    fun `unselected Raw-only DELETE keeps the legacy response and missing key error`() {
        val now = Instant.parse("2026-12-03T03:00:00Z")
        val seen = mutableListOf<Pair<Long, String>>()
        val legacy = artifactMvc(null, DeleteTradingSourceArtifactUseCase { command ->
            seen += command.id.value to command.key
            TradingDeletion(19, MemberId(1), "TRADING_SOURCE_ARTIFACT", command.id.value, "RAW_ONLY", "REQUESTED",
                1, 0, 0, now, now, now, now.plusSeconds(720 * 3600), artifactCount = 1)
        })
        legacy.perform(delete("/trading-source-artifacts/$book").header("Idempotency-Key", "Same.Key"))
            .andExpect(status().isAccepted).andExpect(jsonPath("$.id").value("19"))
        legacy.perform(delete("/trading-source-artifacts/007").header("Idempotency-Key", "k")).andExpect(status().isAccepted)
        assertEquals(listOf(book to "Same.Key", 7L to "k"), seen)
        legacy.perform(delete("/trading-source-artifacts/$book"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
    }

    @Test
    fun `selected ImportSession DELETE relays the canonical ID and never calls legacy deletion`() {
        val raw = """{ "marker":"접수 원문" }""".toByteArray()
        for (code in listOf(202, 409, 503)) {
            val seen = mutableListOf<Pair<Long, String>>()
            val mvc = sessionMvc(ProxyImportSessionDeleteUseCase { command ->
                seen += command.sessionId to command.idempotencyKey
                SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(code, raw))
            })
            val pending = mvc.perform(delete("/trading-import-sessions/$book").header("Idempotency-Key", "Same.Key"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
            assertEquals(listOf(book to "Same.Key"), seen)
        }

        val ids = mutableListOf<Long>()
        val spellings = sessionMvc(ProxyImportSessionDeleteUseCase { command ->
            ids += command.sessionId
            SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(202, "{}".toByteArray()))
        })
        for (spelling in listOf("007", "+7", "7", "0x7")) {
            spellings.perform(delete("/trading-import-sessions/$spelling").header("Idempotency-Key", "k")).andExpect(request().asyncStarted())
        }
        assertEquals(listOf(7L, 7L, 7L, 7L), ids)

        val rejected = sessionMvc(ProxyImportSessionDeleteUseCase { error("Invalid request reached Go relay") })
        for (invalid in listOf("0", "-7", "abc", "9223372036854775808", "7;x=1")) {
            rejected.perform(delete("/trading-import-sessions/$invalid").header("Idempotency-Key", "k"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        rejected.perform(delete("/trading-import-sessions/$book"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        rejected.perform(delete("/trading-import-sessions/$book").header("Idempotency-Key", "k").content("{}"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
    }

    @Test
    fun `unselected ImportSession DELETE keeps the legacy response and missing key error`() {
        val now = Instant.parse("2026-12-03T03:00:00Z")
        val seen = mutableListOf<Pair<Long, String>>()
        val legacy = sessionMvc(null, DeleteTradingImportSessionUseCase { command ->
            seen += command.id.value to command.key
            TradingDeletion(19, MemberId(1), "TRADING_IMPORT_SESSION", command.id.value, "IMPORT_SESSION_SUBTREE", "REQUESTED",
                1, 0, 0, now, now, now, now.plusSeconds(720 * 3600), artifactCount = 2)
        })
        legacy.perform(delete("/trading-import-sessions/$book").header("Idempotency-Key", "Same.Key"))
            .andExpect(status().isAccepted).andExpect(jsonPath("$.id").value("19"))
        legacy.perform(delete("/trading-import-sessions/007").header("Idempotency-Key", "k")).andExpect(status().isAccepted)
        assertEquals(listOf(book to "Same.Key", 7L to "k"), seen)
        for (path in listOf("/trading-import-sessions/$book", "/trading-import-sessions/abc")) {
            legacy.perform(delete(path)).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
    }

    private fun sessionMvc(
        proxy: ProxyImportSessionDeleteUseCase?,
        legacy: DeleteTradingImportSessionUseCase = DeleteTradingImportSessionUseCase { error("Legacy delete selected") },
    ) = MockMvcBuilders.standaloneSetup(TradingImportSessionController(
        { error("Unexpected Session get") }, { error("Unexpected Session retry") }, legacy, JsonMapper.builder().build(), proxy,
    )).setControllerAdvice(TradingReviewExceptionHandler()).build()

    private fun artifactMvc(
        proxy: ProxyImportArtifactDeleteUseCase?,
        legacy: DeleteTradingSourceArtifactUseCase = DeleteTradingSourceArtifactUseCase { error("Legacy delete selected") },
    ) = MockMvcBuilders.standaloneSetup(TradingSourceArtifactController(legacy, proxy))
        .setControllerAdvice(TradingReviewExceptionHandler()).build()

    private fun accountMvc(
        proxy: ProxyAccountDeleteUseCase?,
        legacy: DeleteTradingAccountUseCase = DeleteTradingAccountUseCase { error("Legacy delete selected") },
    ) = MockMvcBuilders.standaloneSetup(TradingAccountController(
        { error("Unexpected Account create") }, { error("Unexpected Account get") }, { error("Unexpected Account list") },
        legacy, accountDeleteProxy = proxy,
    )).setControllerAdvice(TradingReviewExceptionHandler()).build()

    private fun mvc(proxy: ProxyBookDeleteUseCase) = MockMvcBuilders.standaloneSetup(TradingBookController(
        GetTradingBookUseCase { error("Book metadata selected") },
        DeleteTradingBookUseCase { error("Legacy delete selected") },
        bookDeleteProxy = proxy,
    )).setControllerAdvice(TradingReviewExceptionHandler()).build()
}
