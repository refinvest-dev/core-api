package com.refinvest.core.tradingreview.port.inbound.account.create

import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall

fun interface ProxyAccountCreateUseCase {
    fun execute(command: AccountCreateProxyCommand): AccountCreateCall
}
