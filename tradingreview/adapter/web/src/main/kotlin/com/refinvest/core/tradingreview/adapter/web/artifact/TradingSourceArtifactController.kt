package com.refinvest.core.tradingreview.adapter.web.artifact

import com.refinvest.core.tradingreview.adapter.web.deletion.SubtreeDeleteWebProxy
import com.refinvest.core.tradingreview.adapter.web.deletion.TradingDeletionResponse
import com.refinvest.core.tradingreview.domain.valueobject.TradingSourceArtifactId
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.DeleteTradingSourceArtifactCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.DeleteTradingSourceArtifactUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ImportArtifactDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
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
@RequestMapping("/trading-source-artifacts")
class TradingSourceArtifactController(
    private val deleteArtifact: DeleteTradingSourceArtifactUseCase,
    private val artifactDeleteProxy: ProxyImportArtifactDeleteUseCase? = null,
) {
    @DeleteMapping("/{artifactId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun delete(
        @PathVariable artifactId: String,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        request: HttpServletRequest,
    ): Any {
        // Selected: Go owns the write. The Kotlin use case is never reached and there is no fallback to it.
        artifactDeleteProxy?.let { proxy ->
            return SubtreeDeleteWebProxy.respond(artifactId, "/trading-source-artifacts", request, legacyIdForms = true) { id, keyValue, parent, state ->
                proxy.execute(ImportArtifactDeleteProxyCommand(id, keyValue, parent, state))
            }
        }

        val id = NumberUtils.parseNumber(artifactId, Long::class.javaObjectType)
        return TradingDeletionResponse.from(deleteArtifact.execute(DeleteTradingSourceArtifactCommand(TradingSourceArtifactId(id), requireNotNull(key))))
    }
}
