package com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall

fun interface ProxyImportArtifactDeleteUseCase {
    fun execute(command: ImportArtifactDeleteProxyCommand): SubtreeDeleteCall
}
