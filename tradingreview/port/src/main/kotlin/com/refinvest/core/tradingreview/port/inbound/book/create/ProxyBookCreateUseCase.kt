package com.refinvest.core.tradingreview.port.inbound.book.create

import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall

fun interface ProxyBookCreateUseCase {
    fun execute(command: BookCreateProxyCommand): BookCreateCall
}
