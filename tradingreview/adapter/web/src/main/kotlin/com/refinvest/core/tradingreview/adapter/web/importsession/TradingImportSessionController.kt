package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.adapter.web.deletion.SubtreeDeleteWebProxy
import com.refinvest.core.tradingreview.adapter.web.deletion.TradingDeletionResponse
import com.refinvest.core.tradingreview.domain.valueobject.TradingImportSessionId
import com.refinvest.core.tradingreview.port.common.failure.TradingFailure
import com.refinvest.core.tradingreview.port.common.failure.TradingFailureKind
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.DeleteTradingImportSessionCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.DeleteTradingImportSessionUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ImportSessionDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.util.NumberUtils
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/trading-import-sessions")
class TradingImportSessionController(
    private val deleteImport: DeleteTradingImportSessionUseCase,
    private val sessionDeleteProxy: ProxyImportSessionDeleteUseCase? = null,
) {
    @DeleteMapping("/{importSessionId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun delete(
        @PathVariable importSessionId: String,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        request: HttpServletRequest,
    ): Any {
        // Selected: Go owns the write. The Kotlin use case is never reached and there is no fallback to it.
        sessionDeleteProxy?.let { proxy ->
            return SubtreeDeleteWebProxy.respond(importSessionId, "/trading-import-sessions", request, legacyIdForms = true) { id, keyValue, parent, state ->
                proxy.execute(ImportSessionDeleteProxyCommand(id, keyValue, parent, state))
            }
        }

        val id = NumberUtils.parseNumber(importSessionId, Long::class.javaObjectType)
        return TradingDeletionResponse.from(deleteImport.execute(DeleteTradingImportSessionCommand(TradingImportSessionId(id), requireNotNull(key))))
    }
}
