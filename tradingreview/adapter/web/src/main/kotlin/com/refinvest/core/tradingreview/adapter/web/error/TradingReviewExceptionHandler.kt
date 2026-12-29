package com.refinvest.core.tradingreview.adapter.web.error

import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.account.AccountCreateWebProxy
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisAdmitProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisMetricPairsListProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisMetricReadProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxyRoute
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisReviewReadProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisReviewUnitEvidenceReadProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisReviewUnitReadProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisReviewUnitsListProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisRunReadProxyController
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisRunsListProxyController
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.tradingreview.adapter.web.artifact.TradingSourceArtifactController
import com.refinvest.core.tradingreview.adapter.web.artifactgrant.TradingArtifactGrantController
import com.refinvest.core.tradingreview.adapter.web.book.BookCreateWebProxy
import com.refinvest.core.tradingreview.adapter.web.book.TradingAccountBookController
import com.refinvest.core.tradingreview.adapter.web.book.TradingBookController
import com.refinvest.core.tradingreview.adapter.web.deletion.TradingDeletionController
import com.refinvest.core.tradingreview.adapter.web.importsession.TradingBookImportController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportCreateProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportRetryProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportValidateProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportRetryController
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportValidateController
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportArtifactUploadProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportArtifactUploadController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionGetProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListQueryParser
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionRelayResponse
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportSessionGetController
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportCreateController
import com.refinvest.core.tradingreview.adapter.web.importsession.TradingImportSessionController
import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionGetProxyController
import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionListProxyController
import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionProxyRoute
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.port.common.failure.TradingFailure
import com.refinvest.core.tradingreview.port.common.failure.TradingFailureKind
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyOwnerMetadataUseCase
import com.refinvest.core.tradingreview.adapter.web.ownerquery.OwnerMetadataWebProxy
import jakarta.servlet.http.HttpServletRequest
import java.time.Instant
import java.util.UUID
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = [TradingAccountController::class, TradingAccountBookController::class, TradingBookController::class,
    TradingDeletionController::class, TradingBookImportController::class, LegacyTradingImportCreateController::class, ImportCreateProxyController::class,
    TradingImportSessionController::class, LegacyTradingImportSessionGetController::class, ImportSessionGetProxyController::class,
    ImportSessionListProxyController::class, ImportArtifactUploadProxyController::class, LegacyTradingImportArtifactUploadController::class,
    ImportValidateProxyController::class, LegacyTradingImportValidateController::class,
    ImportRetryProxyController::class, LegacyTradingImportRetryController::class, TradingSourceArtifactController::class, TradingArtifactGrantController::class,
    AnalysisAdmitProxyController::class, AnalysisRunReadProxyController::class, AnalysisRunsListProxyController::class,
    AnalysisReviewReadProxyController::class, AnalysisMetricReadProxyController::class, AnalysisMetricPairsListProxyController::class,
    AnalysisReviewUnitsListProxyController::class, AnalysisReviewUnitReadProxyController::class,
    AnalysisReviewUnitEvidenceReadProxyController::class, LedgerRevisionGetProxyController::class, LedgerRevisionListProxyController::class])
class TradingReviewExceptionHandler(
    private val ownerQueryProxy: ProxyOwnerMetadataUseCase? = null,
    private val accountCreateProxy: ProxyAccountCreateUseCase? = null,
    private val bookCreateProxy: ProxyBookCreateUseCase? = null,
    private val importSessionGetProxy: ProxyImportSessionGetUseCase? = null,
    private val importSessionListProxy: ProxyImportSessionListUseCase? = null,
    private val importArtifactUploadProxy: ProxyImportArtifactUploadUseCase? = null,
    private val importValidateProxy: ProxyImportValidateUseCase? = null,
    private val importRetryProxy: ProxyImportRetryUseCase? = null,
    private val analysisProxy: ProxyAnalysisUseCase? = null,
    private val ledgerRevisionGetProxy: ProxyLedgerRevisionGetUseCase? = null,
    private val ledgerRevisionListProxy: ProxyLedgerRevisionListUseCase? = null,
) {
    @ExceptionHandler(TradingFailure::class)
    fun failure(error: TradingFailure): ResponseEntity<TradingErrorResponse> =
        response(when (error.kind) {
            TradingFailureKind.INVALID_REQUEST -> HttpStatus.BAD_REQUEST
            TradingFailureKind.INPUT_REJECTED -> HttpStatus.UNPROCESSABLE_ENTITY
            TradingFailureKind.NOT_FOUND -> HttpStatus.NOT_FOUND
            TradingFailureKind.NO_LONGER_AVAILABLE -> HttpStatus.GONE
            TradingFailureKind.CONFLICT -> HttpStatus.CONFLICT
            TradingFailureKind.PAYLOAD_TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE
            TradingFailureKind.UNSUPPORTED_MEDIA -> HttpStatus.UNSUPPORTED_MEDIA_TYPE
            TradingFailureKind.DEPENDENCY_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE
        }, error.code, error.retryable, error.userAction)

    @ExceptionHandler(IllegalArgumentException::class, HttpMessageNotReadableException::class,
        MethodArgumentNotValidException::class, MissingRequestHeaderException::class,
        MethodArgumentTypeMismatchException::class)
    fun invalid(@Suppress("UNUSED_PARAMETER") error: Exception, request: HttpServletRequest): ResponseEntity<*> =
        when {
            accountCreateProxy != null && AccountCreateWebProxy.isCreate(request) -> AccountCreateWebProxy.invalid(request)
            bookCreateProxy != null && BookCreateWebProxy.isCreate(request) -> BookCreateWebProxy.invalid(request)
            ownerQueryProxy != null && OwnerMetadataWebProxy.isMetadataRead(request) -> OwnerMetadataWebProxy.invalid(request)
            importSessionGetProxy != null && ImportSessionGetProxyController.matches(request) ->
                ImportSessionRelayResponse.error(400, "REQUEST_INVALID", ImportSessionGetProxyController.trace(request).traceId)
            importSessionListProxy != null && ImportSessionListQueryParser.matches(request) ->
                ImportSessionRelayResponse.error(400, "REQUEST_INVALID", ImportSessionRelayResponse.trace(request).traceId)
            importArtifactUploadProxy != null && ImportArtifactUploadProxyController.matches(request) ->
                ImportSessionRelayResponse.error(400, "REQUEST_INVALID", ImportSessionRelayResponse.trace(request).traceId)
            importValidateProxy != null && ImportValidateProxyController.matches(request) ->
                ImportSessionRelayResponse.error(400, "REQUEST_INVALID", ImportSessionRelayResponse.trace(request).traceId)
            importRetryProxy != null && ImportRetryProxyController.matches(request) ->
                ImportSessionRelayResponse.error(400, "REQUEST_INVALID", ImportSessionRelayResponse.trace(request).traceId)
            analysisProxy != null && AnalysisProxyRoute.entries.any { it.matches(request) } ||
                ledgerRevisionGetProxy != null && LedgerRevisionProxyRoute.GET.matches(request) ||
                ledgerRevisionListProxy != null && LedgerRevisionProxyRoute.LIST.matches(request) ->
                ImportSessionRelayResponse.error(400, "REQUEST_INVALID", ImportSessionRelayResponse.trace(request).traceId)
            else -> response(HttpStatus.BAD_REQUEST, "REQUEST_INVALID", false)
        }

    @ExceptionHandler(HttpMediaTypeNotSupportedException::class)
    fun unsupportedMedia(error: HttpMediaTypeNotSupportedException, request: HttpServletRequest): ResponseEntity<*> {
        if (bookCreateProxy != null && BookCreateWebProxy.isCreate(request)) return BookCreateWebProxy.invalid(request)
        throw error
    }

    private fun response(status: HttpStatus, code: String, retryable: Boolean, userAction: String? = null) =
        ResponseEntity.status(status).body(TradingErrorResponse(code, code, UUID.randomUUID().toString(),
            retryable, userAction, if (userAction != null) Instant.now() else null))
}
