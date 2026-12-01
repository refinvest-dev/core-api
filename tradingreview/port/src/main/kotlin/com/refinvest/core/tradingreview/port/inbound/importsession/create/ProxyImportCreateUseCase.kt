package com.refinvest.core.tradingreview.port.inbound.importsession.create

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall

fun interface ProxyImportCreateUseCase {
    fun execute(command: ImportCreateProxyCommand): ImportSessionRelayCall
}
