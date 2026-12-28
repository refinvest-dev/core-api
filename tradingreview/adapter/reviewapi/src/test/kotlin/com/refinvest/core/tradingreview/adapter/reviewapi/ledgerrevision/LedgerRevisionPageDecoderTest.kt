package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.BOOK
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.broken
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.bytes
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.page
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.revision
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionPageDecoder.Request
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.ObjectNode

class LedgerRevisionPageDecoderTest {
    private val decoder = LedgerRevisionPageDecoder()

    @Test
    fun `accepts a page that holds every Revision its total leaves for it`() {
        validate(page(listOf(revision(9), revision(8), revision(2))))
        validate(page(emptyList()))
        validate(page(listOf(revision(3), revision(2)), page = 1, size = 2, total = 7), Request(BOOK, 1, 2))
        validate(page(listOf(revision(1)), page = 3, size = 2, total = 7), Request(BOOK, 3, 2))
        validate(page(emptyList(), page = Int.MAX_VALUE, size = 100, total = 7), Request(BOOK, Int.MAX_VALUE, 100))
    }

    @Test
    fun `refuses another page a cut page and a broken order`() {
        val items = listOf(revision(9), revision(8))
        val refused = mapOf(
            "another page" to page(items, page = 1, total = 22),
            "another size" to page(items, size = 21),
            "a cut page" to page(items, total = 3),
            "too many" to page(items, total = 1),
            "ascending" to page(items.reversed()),
            "one number twice" to page(listOf(revision(9), revision(8).put("revisionNumber", 9))),
            "one ID twice" to page(listOf(revision(9), revision(9).put("revisionNumber", 8))),
            "another Book" to page(listOf(revision(9), revision(8).put("tradingBookId", "202"))),
            "an extra field" to page(items).put("hasNext", false),
            "no total" to page(items).apply { remove("total") },
        )
        for ((name, node) in refused) assertFails(name) { validate(node) }
        for ((name, change) in broken) assertFails(name) { validate(page(listOf(revision(9), revision(8).apply(change)))) }
        assertFails("a second value") { decoder.validate((bytes(page(items)) + "{}".toByteArray()).inputStream(), Request(BOOK, 0, 20)) }
        assertFails("more than was asked for") { validate(page(items, size = 1, total = 2), Request(BOOK, 0, 1)) }
    }

    @Test
    fun `the byte limit is exact and cancellation stops the check`() {
        val body = bytes(page(listOf(revision(9))))
        LedgerRevisionPageDecoder(body.size).validate(body.inputStream(), Request(BOOK, 0, 20))
        assertFails { LedgerRevisionPageDecoder(body.size - 1).validate(body.inputStream(), Request(BOOK, 0, 20)) }
        assertFails { decoder.validate(body.inputStream(), Request(BOOK, 0, 20)) { true } }
    }

    @Test
    fun `quality reports of one mebibyte in their densest form fit the token budget`() {
        // Two tokens in the fewest bytes a distinct name allows.
        val counts = generateSequence(0) { it + 1 }.map { it.toString(36) }
        val dense = StringBuilder()
        for (name in counts) {
            if (dense.length + name.length + 5 > 1 shl 20) break
            if (dense.isNotEmpty()) dense.append(',')
            dense.append('"').append(name).append("\":1")
        }
        assertTrue(dense.length > (1 shl 20) - 16)
        val marker = "\"excludedReasonCounts\":{}"
        fun item(number: Long) = bytes(revision(number)).decodeToString().also { assertTrue(marker in it) }
            .replace(marker, "\"excludedReasonCounts\":{$dense}")
        val body = """{"items":[${item(3)},${item(2)},${item(1)}],"page":0,"size":3,"total":3}""".toByteArray()
        assertEquals(3, Regex("\"excludedReasonCounts\"").findAll(body.decodeToString()).count())
        decoder.validate(body.inputStream(), Request(BOOK, 0, 3))
    }

    private fun validate(node: ObjectNode, request: Request = Request(BOOK, 0, 20)) =
        decoder.validate(bytes(node).inputStream(), request)
}
