package com.refinvest.core.tradingreview.port.inbound.importsession.validate

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall

fun interface ProxyImportValidateUseCase {
    fun execute(command: ImportValidateProxyCommand): ImportSessionRelayCall
}
