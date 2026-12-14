package com.refinvest.core.tradingreview.port.inbound.book.delete

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall

fun interface ProxyBookDeleteUseCase {
    fun execute(command: BookDeleteProxyCommand): SubtreeDeleteCall
}
