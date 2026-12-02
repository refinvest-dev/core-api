package com.refinvest.core.tradingreview.adapter.reviewapi

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.databind.json.JsonMapper

class ImportSessionListPageDecoderTest {
    private val request = ImportSessionListPageDecoder.Request("9223372036854775807", page = 0, size = 1)
    private val json = JsonMapper.builder().build()
    private val sample = requireNotNull(javaClass.getResourceAsStream("/import-session-list-sizing.json"))
        .bufferedReader().use { it.readText() }

    @Test
    fun `accepts exact byte session and page budgets and rejects one over each`() {
        val bytes = sample.toByteArray()
        val itemTokens = countTokens(item())
        val pageTokens = countTokens(sample)
        assertEquals(ImportSessionListReadBudget.PAGE_ENVELOPE_TOKENS, pageTokens - itemTokens)
        val exact = ImportSessionListReadBudget(bytes.size, itemTokens, pageTokens)
        ImportSessionListPageDecoder(exact).validate(bytes.inputStream(), request)

        val byteFailure = assertThrows(IllegalArgumentException::class.java) {
            ImportSessionListPageDecoder(exact.copy(pageBytes = bytes.size - 1)).validate(bytes.inputStream(), request)
        }
        assertEquals("ImportSession list page byte limit exceeded", byteFailure.message)
        val itemFailure = assertThrows(IllegalArgumentException::class.java) {
            ImportSessionListPageDecoder(exact.copy(sessionTokens = itemTokens - 1)).validate(bytes.inputStream(), request)
        }
        assertEquals("ImportSession item token limit exceeded", itemFailure.message)
        assertThrows(StreamConstraintsException::class.java) {
            ImportSessionListPageDecoder(exact.copy(pageTokens = pageTokens - 1)).validate(bytes.inputStream(), request)
        }
    }

    @Test
    fun `enforces the item token window before an incomplete item is materialized`() {
        val body = """{"items":[{"tooMany":[1,1,1,1,1"""
        val decoder = ImportSessionListPageDecoder(ImportSessionListReadBudget(sessionTokens = 6))
        val failure = assertThrows(IllegalArgumentException::class.java) {
            decoder.validate(body.byteInputStream(), request)
        }
        assertEquals("ImportSession item token limit exceeded", failure.message)
    }

    @Test
    fun `checks all items for distinct ids ownership order and allowed fields`() {
        val current = item()
        val older = current.replace("\"id\":\"100\"", "\"id\":\"99\"")
        fun page(items: String) = """{"items":[$items],"page":0,"size":2,"total":2}"""
        val input = request.copy(size = 2)
        val decoder = ImportSessionListPageDecoder()
        decoder.validate(page("$current,$older").byteInputStream(), input)
        for (invalid in listOf(
            "$older,$current", "$current,$current", "$current,${older.replace(request.book, "17")}",
            "$current,${older.dropLast(1)},\"rawObjectKey\":\"private\"}", current,
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                decoder.validate(page(invalid).byteInputStream(), input)
            }
        }
    }

    @Test
    fun `preserves wide dynamic map keys and int64 without a floating point conversion`() {
        val current = item()
        val base = current.replace("\"ignoredNonTradingRowCounts\":{}", "\"ignoredNonTradingRowCounts\":{\"${"a".repeat(1024)}\":0}")
        check(base != current)
        val decoder = ImportSessionListPageDecoder()
        val page = """{"items":[$base],"page":2147483647,"size":1,"total":9223372036854775807}"""
        decoder.validate(page.byteInputStream(), request.copy(page = Int.MAX_VALUE))
        assertThrows(Exception::class.java) {
            decoder.validate(page.replace("\"total\":9223372036854775807", "\"total\":9223372036854775808").byteInputStream(),
                request.copy(page = Int.MAX_VALUE))
        }
    }

    @Test
    fun `accepts a known version set with an empty reconstruction terms map`() {
        val current = item()
        val emptyTerms = current.replace("\"instrumentTermsVersionByInstrument\":{\"instrument-example\":\"TERMS_V1\"}",
            "\"instrumentTermsVersionByInstrument\":{}")
        check(emptyTerms != current)
        ImportSessionListPageDecoder().validate("""{"items":[$emptyTerms],"page":0,"size":1,"total":1}""".byteInputStream(), request)
    }

    @Test
    fun `cancellation aborts validation of an item`() {
        val decoder = ImportSessionListPageDecoder()
        var checks = 0
        val body = """{"items":[{"values":[${List(4000) { "1" }.joinToString(",")}]}],"page":0,"size":1,"total":1}"""
        val failure = assertThrows(IllegalArgumentException::class.java) {
            decoder.validate(body.byteInputStream(), request) { ++checks == 7 }
        }
        assertEquals("ImportSession list decoding cancelled", failure.message)
    }

    private fun item(): String = json.readTree(sample)["items"][0].toString()

    private fun countTokens(value: String): Long = json.createParser(value).use { parser ->
        var count = 0L
        while (parser.nextToken() != null) count++
        count
    }
}
