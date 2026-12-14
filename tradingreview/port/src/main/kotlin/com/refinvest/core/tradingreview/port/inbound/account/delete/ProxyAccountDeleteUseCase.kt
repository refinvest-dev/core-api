package com.refinvest.core.tradingreview.port.inbound.account.delete

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall

fun interface ProxyAccountDeleteUseCase {
    fun execute(command: AccountDeleteProxyCommand): SubtreeDeleteCall
}
