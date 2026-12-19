package com.refinvest.core.tradingreview.port.inbound.importsession.delete

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall

fun interface ProxyImportSessionDeleteUseCase {
    fun execute(command: ImportSessionDeleteProxyCommand): SubtreeDeleteCall
}
