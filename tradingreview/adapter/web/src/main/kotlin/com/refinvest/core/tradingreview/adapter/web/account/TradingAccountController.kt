package com.refinvest.core.tradingreview.adapter.web.account

import com.refinvest.core.tradingreview.adapter.web.deletion.SubtreeDeleteWebProxy
import com.refinvest.core.tradingreview.adapter.web.deletion.TradingDeletionResponse
import com.refinvest.core.tradingreview.adapter.web.ownerquery.AccountListWebProxy
import com.refinvest.core.tradingreview.adapter.web.ownerquery.OwnerMetadataWebProxy
import com.refinvest.core.tradingreview.adapter.web.pagination.TradingPageResponse
import com.refinvest.core.tradingreview.domain.valueobject.TradingAccountId
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResource
import com.refinvest.core.tradingreview.port.inbound.account.create.CreateTradingAccountCommand
import com.refinvest.core.tradingreview.port.inbound.account.create.CreateTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.AccountDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.account.delete.DeleteTradingAccountCommand
import com.refinvest.core.tradingreview.port.inbound.account.delete.DeleteTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.account.get.GetTradingAccountQuery
import com.refinvest.core.tradingreview.port.inbound.account.get.GetTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.list.ListTradingAccountsQuery
import com.refinvest.core.tradingreview.port.inbound.account.list.ListTradingAccountsUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyOwnerMetadataUseCase
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.util.NumberUtils
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/trading-accounts")
class TradingAccountController(
    private val createAccount: CreateTradingAccountUseCase,
    private val getAccount: GetTradingAccountUseCase,
    private val listAccounts: ListTradingAccountsUseCase,
    private val deleteAccount: DeleteTradingAccountUseCase,
    private val ownerQueryProxy: ProxyOwnerMetadataUseCase? = null,
    private val accountListProxy: ProxyAccountListUseCase? = null,
    private val accountCreateProxy: ProxyAccountCreateUseCase? = null,
    private val accountDeleteProxy: ProxyAccountDeleteUseCase? = null,
) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        @Valid @RequestBody request: CreateTradingAccountRequest,
        servletRequest: HttpServletRequest,
    ): Any {
        accountCreateProxy?.let { return AccountCreateWebProxy.respond(it, request, servletRequest) }

        val legacyKey = requireNotNull(key)
        return TradingAccountResponse.from(createAccount.execute(CreateTradingAccountCommand(request.venue, request.displayName, legacyKey)))
    }

    @GetMapping("/{tradingAccountId}")
    // Transitional adapter boundary: retain the synchronous legacy DTO unless the explicit proxy is prepared.
    fun get(@PathVariable tradingAccountId: Long, request: HttpServletRequest): Any =
        ownerQueryProxy?.let { OwnerMetadataWebProxy.respond(it, OwnerMetadataResource.ACCOUNT, tradingAccountId, request) }
            ?: TradingAccountResponse.from(getAccount.execute(GetTradingAccountQuery(TradingAccountId(tradingAccountId))))

    @GetMapping
    fun list(request: HttpServletRequest): Any {
        accountListProxy?.let { return AccountListWebProxy.respond(it, request) }

        // Preserve the legacy first-value/default numeric conversion until list preparation is explicitly selected.
        fun legacyNumber(name: String, default: Int): Int {
            val value = request.getParameter(name)?.takeIf { it.isNotEmpty() } ?: return default
            return NumberUtils.parseNumber(value, Int::class.javaObjectType).toInt()
        }
        return list(legacyNumber("page", 0), legacyNumber("size", 20))
    }

    fun list(page: Int, size: Int): TradingPageResponse<TradingAccountResponse> {
        val result = listAccounts.execute(ListTradingAccountsQuery(page, size))
        return TradingPageResponse(result.items.map(TradingAccountResponse::from), result.page, result.size, result.total)
    }

    @DeleteMapping("/{tradingAccountId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun delete(
        @PathVariable tradingAccountId: String,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        request: HttpServletRequest,
    ): Any {
        accountDeleteProxy?.let { proxy ->
            return SubtreeDeleteWebProxy.respond(tradingAccountId, "/trading-accounts", request) { id, keyValue, parent, state ->
                proxy.execute(AccountDeleteProxyCommand(id, keyValue, parent, state))
            }
        }

        val id = NumberUtils.parseNumber(tradingAccountId, Long::class.javaObjectType)
        return TradingDeletionResponse.from(deleteAccount.execute(DeleteTradingAccountCommand(TradingAccountId(id), requireNotNull(key))))
    }
}
