package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.domain.valueobject.TradingImportSessionId
import com.refinvest.core.tradingreview.port.inbound.importsession.get.GetTradingImportSessionQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.get.GetTradingImportSessionUseCase
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
@ConditionalOnProperty(prefix = "trading-review.import-session-get-proxy", name = ["enabled"], havingValue = "false", matchIfMissing = true)
class LegacyTradingImportSessionGetController(
    private val getImport: GetTradingImportSessionUseCase,
    private val mapper: ObjectMapper,
) {
    @GetMapping("/trading-import-sessions/{importSessionId}")
    fun get(@PathVariable importSessionId: Long) = TradingImportSessionResponse.from(
        getImport.execute(GetTradingImportSessionQuery(TradingImportSessionId(importSessionId))), mapper,
    )
}
