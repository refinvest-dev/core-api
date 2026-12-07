package com.refinvest.core.tradingreview.port.inbound.book.delete

import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteCall

fun interface ProxyBookDeleteUseCase {
    fun execute(command: BookDeleteProxyCommand): BookDeleteCall
}
