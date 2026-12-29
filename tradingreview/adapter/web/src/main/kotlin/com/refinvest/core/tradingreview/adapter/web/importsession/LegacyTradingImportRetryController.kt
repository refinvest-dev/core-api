package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.domain.valueobject.TradingImportSessionId
import com.refinvest.core.tradingreview.port.inbound.importsession.get.GetTradingImportSessionQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.get.GetTradingImportSessionUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.retry.RetryTradingImportSessionCommand
import com.refinvest.core.tradingreview.port.inbound.normalization.retry.RetryTradingImportSessionUseCase
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

// Core's own retry. It is the default and is replaced entirely (no fallback) when the Go relay is selected.
@RestController
@ConditionalOnProperty(prefix = "trading-review.import-retry-proxy", name = ["enabled"], havingValue = "false", matchIfMissing = true)
class LegacyTradingImportRetryController(
    private val getImport: GetTradingImportSessionUseCase,
    private val retryImport: RetryTradingImportSessionUseCase,
    private val mapper: ObjectMapper,
) {
    @PostMapping("/trading-import-sessions/{importSessionId}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun retry(@PathVariable importSessionId: Long, @RequestHeader("Idempotency-Key") key: String):
        TradingImportSessionResponse {
        retryImport.execute(RetryTradingImportSessionCommand(TradingImportSessionId(importSessionId), key))
        return TradingImportSessionResponse.from(getImport.execute(GetTradingImportSessionQuery(TradingImportSessionId(importSessionId))), mapper)
    }
}
