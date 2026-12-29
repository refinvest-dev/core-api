package com.refinvest.core.tradingreview.port.inbound.importsession.retry

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall

fun interface ProxyImportRetryUseCase {
    fun execute(command: ImportRetryProxyCommand): ImportSessionRelayCall
}
