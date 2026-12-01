package com.refinvest.core.tradingreview.port.inbound.importsession.create

import com.refinvest.core.tradingreview.port.common.importcreate.ImportCreateCall

fun interface ProxyImportCreateUseCase {
    fun execute(command: ImportCreateProxyCommand): ImportCreateCall
}
