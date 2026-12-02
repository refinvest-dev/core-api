package com.refinvest.core.tradingreview.port.inbound.importsession.list

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionListCall

fun interface ProxyImportSessionListUseCase {
    fun execute(query: ImportSessionListProxyQuery): ImportSessionListCall
}
