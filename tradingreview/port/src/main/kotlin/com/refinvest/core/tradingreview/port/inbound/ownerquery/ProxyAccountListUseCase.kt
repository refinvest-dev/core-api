package com.refinvest.core.tradingreview.port.inbound.ownerquery

import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall

fun interface ProxyAccountListUseCase {
    fun execute(query: AccountListQuery): AccountListCall
}
