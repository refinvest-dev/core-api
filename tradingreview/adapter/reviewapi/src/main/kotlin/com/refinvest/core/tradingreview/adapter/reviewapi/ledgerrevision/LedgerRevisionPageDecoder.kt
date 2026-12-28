package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.JsonShape
import com.refinvest.core.tradingreview.adapter.reviewapi.RelayPageConstraints
import com.refinvest.core.tradingreview.adapter.reviewapi.RelayPageInput
import com.refinvest.core.tradingreview.adapter.reviewapi.TradingShapes
import com.refinvest.core.tradingreview.adapter.reviewapi.readOnly
import java.io.InputStream

/** Checks a page of Revisions while it is read, one item at a time. */
internal class LedgerRevisionPageDecoder(private val pageBytes: Int = MAX_PAGE_BYTES) {
    data class Request(val bookId: Long, val page: Int, val size: Int)

    init {
        require(pageBytes in 1..MAX_PAGE_BYTES)
    }

    /** Throws unless [source] is the page of [request]. The caller owns the source. */
    fun validate(source: InputStream, request: Request, cancelled: () -> Boolean = { false }) {
        val constraints = RelayPageConstraints(
            ITEM_TOKENS, ENVELOPE_TOKENS + request.size * ITEM_TOKENS, MAX_NAME_LENGTH, cancelled,
        )
        val item = JsonShape { parser -> constraints.item(parser) { LedgerRevisionShapes.revision.read(parser) } }
        val page = TradingShapes.page(item, request.page, request.size) { requireOrder(it, request.bookId.toString()) }

        constraints.parser(RelayPageInput(source, pageBytes, cancelled)).use(page::readOnly)
        require(!cancelled())
    }

    private fun requireOrder(items: List<Any?>, bookId: String) {
        val revisions = items.map { it as LedgerRevisionShapes.Identity }
        require(revisions.all { it.bookId == bookId } && revisions.distinctBy { it.id }.size == revisions.size)
        require(revisions.zipWithNext().all { (newer, older) -> newer.revisionNumber > older.revisionNumber })
    }

    companion object {
        const val MAX_PAGE_BYTES = 128 shl 20
        private const val ENVELOPE_TOKENS = 11L
        private const val MAX_NAME_LENGTH = 256

        // A compact map entry uses at least five bytes for two tokens and every other value more per token.
        // An item cannot be larger than what the single read relays.
        private const val ITEM_TOKENS = (LedgerRevisionGetHttpClient.MAX_BYTES * 2L + 4) / 5
    }
}
