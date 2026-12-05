package com.refinvest.core.tradingreview.port.inbound.importsession.upload

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall

fun interface ProxyImportArtifactUploadUseCase {
    fun execute(command: ImportArtifactUploadProxyCommand): ImportSessionRelayCall
}
