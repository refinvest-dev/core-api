package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.authority.AuthenticateAuthorityCallerService
import com.refinvest.core.auth.application.authority.CheckMemberAuthorityService
import com.refinvest.core.auth.application.delegation.IssueOwnerQueryDelegationService
import com.refinvest.core.auth.adapter.out.persistence.JdbcMemberAuthorityReader
import com.refinvest.core.auth.port.inbound.authority.AuthenticateAuthorityCallerUseCase
import com.refinvest.core.auth.port.inbound.authority.CheckMemberAuthorityUseCase
import com.refinvest.core.auth.port.inbound.delegation.IssueOwnerQueryDelegationUseCase
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataCall
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpClient
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerMetadataReader
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import javax.sql.DataSource

class PreparedOwnerQuery internal constructor(
    val issuer: IssueOwnerQueryDelegationUseCase,
    val authority: CheckMemberAuthorityUseCase,
    val authorityCaller: AuthenticateAuthorityCallerUseCase,
    val reader: OwnerMetadataReader,
    val requestTimeout: Duration,
    val accountListProxy: ProxyAccountListUseCase?,
    val bookListProxy: ProxyBookListUseCase? = null,
    val accountCreateProxy: ProxyAccountCreateUseCase? = null,
    val bookCreateProxy: ProxyBookCreateUseCase? = null,
    val importCreateProxy: ProxyImportCreateUseCase? = null,
    val importSessionGetProxy: ProxyImportSessionGetUseCase? = null,
    val importSessionListProxy: ProxyImportSessionListUseCase? = null,
    val importArtifactUploadProxy: ProxyImportArtifactUploadUseCase? = null,
    val bookDeleteProxy: ProxyBookDeleteUseCase? = null,
    val accountDeleteProxy: ProxyAccountDeleteUseCase? = null,
    val importArtifactDeleteProxy: ProxyImportArtifactDeleteUseCase? = null,
    val importValidateProxy: ProxyImportValidateUseCase? = null,
    val importRetryProxy: ProxyImportRetryUseCase? = null,
    val importSessionDeleteProxy: ProxyImportSessionDeleteUseCase? = null,
    val analysisProxies: Map<AnalysisOperation, ProxyAnalysisUseCase> = emptyMap(),
    val ledgerRevisionGetProxy: ProxyLedgerRevisionGetUseCase? = null,
    val ledgerRevisionListProxy: ProxyLedgerRevisionListUseCase? = null,
    private val closeClient: (Duration?) -> Unit,
) : AutoCloseable {
    internal constructor(
        issuer: IssueOwnerQueryDelegationUseCase, authority: CheckMemberAuthorityUseCase,
        authorityCaller: AuthenticateAuthorityCallerUseCase, reader: OwnerMetadataReader,
        requestTimeout: Duration, closeClient: (Duration?) -> Unit,
    ) : this(issuer, authority, authorityCaller, reader, requestTimeout, closeClient = closeClient,
        accountListProxy = null)

    private val closed = AtomicBoolean()

    /** Caller must stop admission and drain users before closing this owner. No datasource ownership. */
    override fun close() = closeOnce(null)

    fun close(timeout: Duration) {
        if (timeout < Duration.ZERO || timeout > Duration.ofSeconds(60)) throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.INPUT)
        closeOnce(timeout)
    }

    private fun closeOnce(timeout: Duration?) {
        if (closed.compareAndSet(false, true)) {
            try {
                closeClient(timeout)
            } catch (error: Exception) {
                if (error is InterruptedException) Thread.currentThread().interrupt()
                throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CLEANUP)
            }
        }
    }

    override fun toString(): String = "PreparedOwnerQuery(redacted)"
}

/** Explicit call only. No component, Bean, environment access, DB probe or listener registration. */
object OwnerQueryPreparation {
    fun prepare(
        path: Path, primary: DataSource, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration,
        metadata: Boolean = true, accountList: Boolean = false, bookList: Boolean = false,
        accountCreate: Boolean = false, bookCreate: Boolean = false, importCreate: Boolean = false, importSessionGet: Boolean = false,
        importSessionList: RelayStaging? = null,
        importArtifactUpload: Boolean = false,
        bookDelete: Boolean = false,
        accountDelete: Boolean = false,
        importArtifactDelete: Boolean = false,
        importValidate: Boolean = false,
        importRetry: Boolean = false,
        importSessionDelete: Boolean = false,
        analysis: Set<AnalysisOperation> = emptySet(),
        ledgerRevisionGet: Boolean = false,
        ledgerRevisionList: RelayStaging? = null,
    ): PreparedOwnerQuery = prepareSelected(path, primary, member, clock, timeout, System::nanoTime,
        ::OwnerMetadataHttpClient, metadata, accountList, bookList, accountCreate, bookCreate, importCreate, importSessionGet,
        importSessionList, importArtifactUpload, bookDelete, accountDelete, importArtifactDelete, importValidate, importRetry, importSessionDelete, analysis,
        ledgerRevisionGet, ledgerRevisionList)

    internal fun prepare(
        path: Path, primary: DataSource, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration,
        nanoTime: () -> Long, createClient: (OwnerMetadataHttpOptions) -> OwnerMetadataHttpClient,
    ): PreparedOwnerQuery = prepareSelected(path, primary, member, clock, timeout, nanoTime, createClient, true, false, false, false, false,
        false, false, null, false, false, false, false, false, false, false, emptySet(), false, null)

    private fun prepareSelected(
        path: Path, primary: DataSource, member: CurrentMemberIdProvider, clock: Clock, timeout: Duration,
        nanoTime: () -> Long, createClient: (OwnerMetadataHttpOptions) -> OwnerMetadataHttpClient,
        metadata: Boolean, accountList: Boolean, bookList: Boolean, accountCreate: Boolean, bookCreate: Boolean, importCreate: Boolean, importSessionGet: Boolean,
        importSessionList: RelayStaging?,
        importArtifactUpload: Boolean,
        bookDelete: Boolean,
        accountDelete: Boolean,
        importArtifactDelete: Boolean,
        importValidate: Boolean,
        importRetry: Boolean,
        importSessionDelete: Boolean,
        analysis: Set<AnalysisOperation>,
        ledgerRevisionGet: Boolean,
        ledgerRevisionList: RelayStaging?,
    ): PreparedOwnerQuery {
        if (!metadata && !accountList && !bookList && !accountCreate && !bookCreate && !importCreate && !importSessionGet &&
            importSessionList == null && !importArtifactUpload && !bookDelete && !accountDelete && !importArtifactDelete && !importValidate && !importRetry && !importSessionDelete &&
            analysis.isEmpty() && !ledgerRevisionGet && ledgerRevisionList == null) {
            throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.INPUT)
        }
        val budget = PreparationBudget(timeout, nanoTime)
        val bytes = OwnerQuerySnapshotFile.read(path, budget)
        val snapshot = try {
            OwnerQuerySnapshot.decode(bytes, budget)
        } finally {
            bytes.fill(0)
        }

        var client: OwnerMetadataHttpClient? = null
        var list: PreparedAccountList? = null
        var books: PreparedBookList? = null
        var create: PreparedAccountCreate? = null
        var createBook: PreparedBookCreate? = null
        var createImport: PreparedImportCreate? = null
        var getImportSession: PreparedImportSessionGet? = null
        var listImportSessions: PreparedImportSessionList? = null
        var uploadArtifact: PreparedImportArtifactUpload? = null
        var deleteBook: PreparedBookDelete? = null
        var deleteAccount: PreparedAccountDelete? = null
        var deleteArtifact: PreparedImportArtifactDelete? = null
        var validateImport: PreparedImportValidate? = null
        var retryImport: PreparedImportRetry? = null
        var deleteSession: PreparedImportSessionDelete? = null
        val analyses = mutableListOf<PreparedAnalysis>()
        var getLedgerRevision: PreparedLedgerRevisionGet? = null
        var listLedgerRevisions: PreparedLedgerRevisionList? = null
        try {
            budget.check()
            val issuer: IssueOwnerQueryDelegationUseCase = if (metadata) IssueOwnerQueryDelegationService(member, snapshot.signer, clock)
                else IssueOwnerQueryDelegationUseCase { throw DelegationSigningException(DelegationSigningException.Reason.SIGNING_UNAVAILABLE) }
            val authority = CheckMemberAuthorityService(snapshot.verifier, JdbcMemberAuthorityReader(primary, snapshot.queryTimeoutSeconds), clock)
            val caller = AuthenticateAuthorityCallerService(snapshot.authorityCaller)
            client = if (metadata) createClient(snapshot.clientOptions) else null
            list = if (accountList) AccountListPreparation.fromSnapshot(snapshot, member, clock, budget, checkAfter = false) else null
            books = if (bookList) BookListPreparation.fromSnapshot(snapshot, member, clock, budget, checkAfter = false) else null
            create = if (accountCreate) AccountCreatePreparation.fromSnapshot(snapshot, member, clock, budget, checkAfter = false) else null
            createBook = if (bookCreate) BookCreatePreparation.fromSnapshot(snapshot, member, clock, budget, checkAfter = false) else null
            createImport = if (importCreate) ImportCreatePreparation.fromSnapshot(snapshot, member, clock, budget) else null
            getImportSession = if (importSessionGet) ImportSessionGetPreparation.fromSnapshot(snapshot, member, clock, budget) else null
            listImportSessions = importSessionList?.let { PreparedImportSessionList(snapshot, member, clock, it) }
            uploadArtifact = if (importArtifactUpload) prepareImportArtifactUpload(snapshot, member, clock, budget) else null
            deleteBook = if (bookDelete) BookDeletePreparation.fromSnapshot(snapshot, member, clock, budget) else null
            deleteAccount = if (accountDelete) AccountDeletePreparation.fromSnapshot(snapshot, member, clock, budget) else null
            deleteArtifact = if (importArtifactDelete) ImportArtifactDeletePreparation.fromSnapshot(snapshot, member, clock, budget) else null
            validateImport = if (importValidate) ImportValidatePreparation.fromSnapshot(snapshot, member, clock, budget) else null
            retryImport = if (importRetry) ImportRetryPreparation.fromSnapshot(snapshot, member, clock, budget) else null
            deleteSession = if (importSessionDelete) ImportSessionDeletePreparation.fromSnapshot(snapshot, member, clock, budget) else null
            for (operation in analysis) analyses += AnalysisPreparation.fromSnapshot(operation, snapshot, member, clock, budget)
            getLedgerRevision = if (ledgerRevisionGet) PreparedLedgerRevisionGet(snapshot, member, clock) else null
            listLedgerRevisions = ledgerRevisionList?.let { PreparedLedgerRevisionList(snapshot, member, clock, it) }
            budget.check()

            val ownedClient = client
            val ownedList = list
            val ownedBooks = books
            val ownedCreate = create
            val ownedCreateBook = createBook
            val ownedCreateImport = createImport
            val ownedGetImportSession = getImportSession
            val ownedListImportSessions = listImportSessions
            val ownedUploadArtifact = uploadArtifact
            val ownedDeleteBook = deleteBook
            val ownedDeleteAccount = deleteAccount
            val ownedDeleteArtifact = deleteArtifact
            val ownedValidateImport = validateImport
            val ownedRetryImport = retryImport
            val ownedDeleteSession = deleteSession
            val ownedGetLedgerRevision = getLedgerRevision
            val ownedListLedgerRevisions = listLedgerRevisions
            val reader = ownedClient ?: OwnerMetadataReader { _, _, _ ->
                OwnerMetadataCall.completed(OwnerMetadataResult.Failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
            }
            return PreparedOwnerQuery(
                issuer, authority, caller, reader, snapshot.requestTimeout, ownedList?.proxy, ownedBooks?.proxy, ownedCreate?.proxy,
                ownedCreateBook?.proxy, ownedCreateImport?.proxy, ownedGetImportSession?.proxy, ownedListImportSessions?.proxy,
                ownedUploadArtifact?.proxy, ownedDeleteBook?.proxy, ownedDeleteAccount?.proxy, ownedDeleteArtifact?.proxy,
                ownedValidateImport?.proxy, ownedRetryImport?.proxy, ownedDeleteSession?.proxy, analyses.associate { it.operation to it.proxy },
                ownedGetLedgerRevision?.proxy, ownedListLedgerRevisions?.proxy,
            ) { remaining ->
                closeOwned(ownedClient, ownedList, ownedBooks, ownedCreate, ownedCreateBook, ownedCreateImport,
                    ownedGetImportSession, ownedListImportSessions, ownedUploadArtifact, ownedDeleteBook, ownedDeleteAccount, ownedDeleteArtifact,
                    ownedValidateImport, ownedRetryImport, ownedDeleteSession, analyses, ownedGetLedgerRevision, ownedListLedgerRevisions, remaining ?: snapshot.clientOptions.shutdownTimeout)
            }
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            closeOwned(client, list, books, create, createBook, createImport, getImportSession, listImportSessions, uploadArtifact, deleteBook, deleteAccount, deleteArtifact,
                validateImport, retryImport, deleteSession, analyses, getLedgerRevision, listLedgerRevisions, snapshot.clientOptions.shutdownTimeout)
            if (error is OwnerQueryPreparationException) throw OwnerQueryPreparationException(error.stage)
            throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES)
        }
    }

    // Every owned client is attempted under one remaining shutdown budget, including failure cleanup.
    private fun closeOwned(
        metadata: OwnerMetadataHttpClient?,
        accounts: PreparedAccountList?,
        books: PreparedBookList?,
        create: PreparedAccountCreate?,
        createBook: PreparedBookCreate?,
        createImport: PreparedImportCreate?,
        getImportSession: PreparedImportSessionGet?,
        listImportSessions: PreparedImportSessionList?,
        uploadArtifact: PreparedImportArtifactUpload?,
        deleteBook: PreparedBookDelete?,
        deleteAccount: PreparedAccountDelete?,
        deleteArtifact: PreparedImportArtifactDelete?,
        validateImport: PreparedImportValidate?,
        retryImport: PreparedImportRetry?,
        deleteSession: PreparedImportSessionDelete?,
        analyses: List<PreparedAnalysis>,
        getLedgerRevision: PreparedLedgerRevisionGet?,
        listLedgerRevisions: PreparedLedgerRevisionList?,
        timeout: Duration,
    ) {
        val started = System.nanoTime()
        var failed = false
        val closers = buildList<(Duration) -> Unit> {
            if (metadata != null) add { metadata.close(it) }
            if (accounts != null) add { accounts.close(it) }
            if (books != null) add { books.close(it) }
            if (create != null) add { create.close(it) }
            if (createBook != null) add { createBook.close(it) }
            if (createImport != null) add { createImport.close(it) }
            if (getImportSession != null) add { getImportSession.close(it) }
            if (listImportSessions != null) add { listImportSessions.close(it) }
            if (uploadArtifact != null) add { uploadArtifact.close(it) }
            if (deleteBook != null) add { deleteBook.close(it) }
            if (deleteAccount != null) add { deleteAccount.close(it) }
            if (deleteArtifact != null) add { deleteArtifact.close(it) }
            if (validateImport != null) add { validateImport.close(it) }
            if (retryImport != null) add { retryImport.close(it) }
            if (deleteSession != null) add { deleteSession.close(it) }
            for (analysis in analyses) add { analysis.close(it) }
            if (getLedgerRevision != null) add { getLedgerRevision.close(it) }
            if (listLedgerRevisions != null) add { listLedgerRevisions.close(it) }
        }
        for (close in closers) {
            val remaining = (timeout.toNanos() - (System.nanoTime() - started).coerceAtLeast(0)).coerceAtLeast(0)
            try {
                close(Duration.ofNanos(remaining))
            } catch (error: Exception) {
                if (error is InterruptedException) Thread.currentThread().interrupt()
                failed = true
            }
        }
        if (failed) throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CLEANUP)
    }
}
