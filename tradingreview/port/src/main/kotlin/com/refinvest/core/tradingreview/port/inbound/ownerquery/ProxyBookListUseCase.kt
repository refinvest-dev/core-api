package com.refinvest.core.tradingreview.port.inbound.ownerquery

import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall

fun interface ProxyBookListUseCase {
    fun execute(query: BookListQuery): BookListCall
}
