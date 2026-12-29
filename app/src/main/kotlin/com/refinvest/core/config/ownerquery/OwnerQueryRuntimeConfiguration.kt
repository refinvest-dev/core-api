package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.port.inbound.authority.AuthenticateAuthorityCallerUseCase
import com.refinvest.core.auth.port.inbound.authority.CheckMemberAuthorityUseCase
import com.refinvest.core.auth.port.inbound.delegation.IssueOwnerQueryDelegationUseCase
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.auth.adapter.web.authority.MemberAuthorityController
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyOwnerMetadataUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxyRoute
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxySelected
import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionProxyRoute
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
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportValidateProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportRetryProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportValidateProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportRetryProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportValidateController
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportRetryController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportArtifactUploadProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportArtifactUploadProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportArtifactUploadController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.TradingBookImportController
import com.refinvest.core.tradingreview.adapter.web.book.BookCreateProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportCreateProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportCreateProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportCreateController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionGetProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionGetProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportSessionGetController
import com.refinvest.core.tradingreview.adapter.web.account.AccountCreateProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.ownerquery.AccountListProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.ownerquery.BookListProxyHeadersFilter
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerMetadataReader
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.multipart.MultipartResolver
import java.time.Clock
import javax.sql.DataSource

@Configuration(proxyBeanMethods = false)
class OwnerQueryRuntimeConfiguration {
    @Bean
    fun ownerQueryBootSettings(environment: Environment): OwnerQueryBootSettings = OwnerQueryBootSettings.read(environment)

    @Bean
    fun ownerQueryModeConsistency(settings: OwnerQueryBootSettings, factory: ListableBeanFactory): SmartInitializingSingleton = SmartInitializingSingleton {
        val count = factory.getBeanNamesForType(OwnerQueryRuntime::class.java).size
        if (count != if (settings.enabled) 1 else 0) throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES)
        if ((!settings.accountListEnabled && factory.getBeanNamesForType(ProxyAccountListUseCase::class.java).isNotEmpty()) ||
            (!settings.bookListEnabled && factory.getBeanNamesForType(ProxyBookListUseCase::class.java).isNotEmpty()) ||
            (!settings.accountCreateEnabled && factory.getBeanNamesForType(ProxyAccountCreateUseCase::class.java).isNotEmpty()) ||
            (!settings.bookCreateEnabled && factory.getBeanNamesForType(ProxyBookCreateUseCase::class.java).isNotEmpty()) ||
            (!settings.bookDeleteEnabled && factory.getBeanNamesForType(ProxyBookDeleteUseCase::class.java).isNotEmpty()) ||
            (!settings.accountDeleteEnabled && factory.getBeanNamesForType(ProxyAccountDeleteUseCase::class.java).isNotEmpty()) ||
            (!settings.importArtifactDeleteEnabled && factory.getBeanNamesForType(ProxyImportArtifactDeleteUseCase::class.java).isNotEmpty()) ||
            (!settings.importSessionDeleteEnabled && factory.getBeanNamesForType(ProxyImportSessionDeleteUseCase::class.java).isNotEmpty()) ||
            (!settings.importCreateEnabled && factory.getBeanNamesForType(ProxyImportCreateUseCase::class.java).isNotEmpty()) ||
            (!settings.importSessionGetEnabled && factory.getBeanNamesForType(ProxyImportSessionGetUseCase::class.java).isNotEmpty()) ||
            (!settings.importArtifactUploadEnabled && factory.getBeanNamesForType(ProxyImportArtifactUploadUseCase::class.java).isNotEmpty()) ||
            (!settings.importValidateEnabled && factory.getBeanNamesForType(ProxyImportValidateUseCase::class.java).isNotEmpty()) ||
            (!settings.importRetryEnabled && factory.getBeanNamesForType(ProxyImportRetryUseCase::class.java).isNotEmpty()) ||
            (settings.analysisOperations.isEmpty() && factory.getBeanNamesForType(ProxyAnalysisUseCase::class.java).isNotEmpty()) ||
            (!settings.ledgerRevisionGetEnabled && factory.getBeanNamesForType(ProxyLedgerRevisionGetUseCase::class.java).isNotEmpty()) ||
            (settings.ledgerRevisionListStaging == null && factory.getBeanNamesForType(ProxyLedgerRevisionListUseCase::class.java).isNotEmpty()) ||
            (settings.importSessionListStaging == null && factory.getBeanNamesForType(ProxyImportSessionListUseCase::class.java).isNotEmpty())
        ) {
            throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES)
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "trading-review.owner-query-runtime", name = ["enabled"], havingValue = "true")
    class Enabled {
        @Bean(destroyMethod = "close")
        fun ownerQueryRuntime(settings: OwnerQueryBootSettings, primary: DataSource, member: CurrentMemberIdProvider, clock: Clock): OwnerQueryRuntime {
            val prepared = OwnerQueryPreparation.prepare(
                requireNotNull(settings.snapshotFile), primary, member, clock, requireNotNull(settings.preparationTimeout),
                metadata = settings.metadataEnabled,
                accountList = settings.accountListEnabled,
                bookList = settings.bookListEnabled,
                accountCreate = settings.accountCreateEnabled,
                bookCreate = settings.bookCreateEnabled,
                bookDelete = settings.bookDeleteEnabled,
                accountDelete = settings.accountDeleteEnabled,
                importArtifactDelete = settings.importArtifactDeleteEnabled,
                importSessionDelete = settings.importSessionDeleteEnabled,
                importCreate = settings.importCreateEnabled,
                importSessionGet = settings.importSessionGetEnabled,
                importSessionList = settings.importSessionListStaging,
                importArtifactUpload = settings.importArtifactUploadEnabled,
                importValidate = settings.importValidateEnabled,
                importRetry = settings.importRetryEnabled,
                analysis = settings.analysisOperations,
                ledgerRevisionGet = settings.ledgerRevisionGetEnabled,
                ledgerRevisionList = settings.ledgerRevisionListStaging,
            )
            return try {
                OwnerQueryRuntime(prepared, requireNotNull(settings.drainTimeout))
            } catch (_: Exception) {
                prepared.close()
                throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES)
            }
        }

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.owner-query-proxy", name = ["enabled"], havingValue = "true")
        fun ownerQueryIssuer(runtime: OwnerQueryRuntime): IssueOwnerQueryDelegationUseCase = runtime.issuer
        @Bean fun ownerQueryAuthority(runtime: OwnerQueryRuntime): CheckMemberAuthorityUseCase = runtime.authority
        @Bean fun ownerQueryAuthorityCaller(runtime: OwnerQueryRuntime): AuthenticateAuthorityCallerUseCase = runtime.authorityCaller
        @Bean
        @ConditionalOnProperty(prefix = "trading-review.owner-query-proxy", name = ["enabled"], havingValue = "true")
        fun ownerQueryReader(runtime: OwnerQueryRuntime): OwnerMetadataReader = runtime.reader

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.account-list-proxy", name = ["enabled"], havingValue = "true")
        fun accountListProxy(runtime: OwnerQueryRuntime): ProxyAccountListUseCase = runtime.accountListProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.book-list-proxy", name = ["enabled"], havingValue = "true")
        fun bookListProxy(runtime: OwnerQueryRuntime): ProxyBookListUseCase = runtime.bookListProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.account-create-proxy", name = ["enabled"], havingValue = "true")
        fun accountCreateProxy(runtime: OwnerQueryRuntime): ProxyAccountCreateUseCase = runtime.accountCreateProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.book-create-proxy", name = ["enabled"], havingValue = "true")
        fun bookCreateProxy(runtime: OwnerQueryRuntime): ProxyBookCreateUseCase = runtime.bookCreateProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.book-delete-proxy", name = ["enabled"], havingValue = "true")
        fun bookDeleteProxy(runtime: OwnerQueryRuntime): ProxyBookDeleteUseCase = runtime.bookDeleteProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.account-delete-proxy", name = ["enabled"], havingValue = "true")
        fun accountDeleteProxy(runtime: OwnerQueryRuntime): ProxyAccountDeleteUseCase = runtime.accountDeleteProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-artifact-delete-proxy", name = ["enabled"], havingValue = "true")
        fun importArtifactDeleteProxy(runtime: OwnerQueryRuntime): ProxyImportArtifactDeleteUseCase = runtime.importArtifactDeleteProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-session-delete-proxy", name = ["enabled"], havingValue = "true")
        fun importSessionDeleteProxy(runtime: OwnerQueryRuntime): ProxyImportSessionDeleteUseCase = runtime.importSessionDeleteProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-create-proxy", name = ["enabled"], havingValue = "true")
        fun importCreateProxy(runtime: OwnerQueryRuntime): ProxyImportCreateUseCase = runtime.importCreateProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-session-get-proxy", name = ["enabled"], havingValue = "true")
        fun importSessionGetProxy(runtime: OwnerQueryRuntime): ProxyImportSessionGetUseCase = runtime.importSessionGetProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-session-list-proxy", name = ["enabled"], havingValue = "true")
        fun importSessionListProxy(runtime: OwnerQueryRuntime): ProxyImportSessionListUseCase = runtime.importSessionListProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-artifact-upload-proxy", name = ["enabled"], havingValue = "true")
        fun importArtifactUploadProxy(runtime: OwnerQueryRuntime): ProxyImportArtifactUploadUseCase = runtime.importArtifactUploadProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-validate-proxy", name = ["enabled"], havingValue = "true")
        fun importValidateProxy(runtime: OwnerQueryRuntime): ProxyImportValidateUseCase = runtime.importValidateProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.import-retry-proxy", name = ["enabled"], havingValue = "true")
        fun importRetryProxy(runtime: OwnerQueryRuntime): ProxyImportRetryUseCase = runtime.importRetryProxy

        // One Bean serves the selected operations; the runtime refuses the others.
        @Bean
        @Conditional(AnalysisProxySelected::class)
        fun analysisProxy(runtime: OwnerQueryRuntime): ProxyAnalysisUseCase = runtime.analysisProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.ledger-revision-get-proxy", name = ["enabled"], havingValue = "true")
        fun ledgerRevisionGetProxy(runtime: OwnerQueryRuntime): ProxyLedgerRevisionGetUseCase = runtime.ledgerRevisionGetProxy

        @Bean
        @ConditionalOnProperty(prefix = "trading-review.ledger-revision-list-proxy", name = ["enabled"], havingValue = "true")
        fun ledgerRevisionListProxy(runtime: OwnerQueryRuntime): ProxyLedgerRevisionListUseCase = runtime.ledgerRevisionListProxy

        @Bean
        fun ownerQueryTopology(factory: ListableBeanFactory, runtime: OwnerQueryRuntime, settings: OwnerQueryBootSettings): SmartInitializingSingleton = SmartInitializingSingleton {
            try {
                val uploadSelected = settings.importArtifactUploadEnabled
                require(factory.getBeanNamesForType(ProxyImportArtifactUploadUseCase::class.java).size == if (uploadSelected) 1 else 0)
                require(factory.getBeanNamesForType(ImportArtifactUploadProxyHeadersFilter::class.java).size == if (uploadSelected) 1 else 0)
                if (uploadSelected) {
                    require(factory.getBean(ProxyImportArtifactUploadUseCase::class.java) === runtime.importArtifactUploadProxy)
                    require(factory.getBeanNamesForType(ImportArtifactUploadProxyController::class.java).size == 1)
                    require(factory.getBeanNamesForType(LegacyTradingImportArtifactUploadController::class.java).isEmpty())
                    require(factory.getBeanNamesForType(MultipartResolver::class.java).isEmpty())
                }
                for (type in listOf(CheckMemberAuthorityUseCase::class.java,
                    AuthenticateAuthorityCallerUseCase::class.java, MemberAuthorityController::class.java)) {
                    require(factory.getBeanNamesForType(type).size == 1)
                }
                require(factory.getBeanNamesForType(SecurityFilterChain::class.java).count { it == "authoritySecurityChain" } == 1)
                for (type in listOf(IssueOwnerQueryDelegationUseCase::class.java, OwnerMetadataReader::class.java, ProxyOwnerMetadataUseCase::class.java)) {
                    require(factory.getBeanNamesForType(type).size == if (settings.metadataEnabled) 1 else 0)
                }
                require(factory.getBeanNamesForType(ProxyAccountListUseCase::class.java).size == if (settings.accountListEnabled) 1 else 0)
                if (settings.metadataEnabled) {
                    require(factory.getBean(IssueOwnerQueryDelegationUseCase::class.java) === runtime.issuer)
                    require(factory.getBean(OwnerMetadataReader::class.java) === runtime.reader)
                }
                require(factory.getBeanNamesForType(AccountListProxyHeadersFilter::class.java).size == if (settings.accountListEnabled) 1 else 0)
                if (settings.accountListEnabled) require(factory.getBean(ProxyAccountListUseCase::class.java) === runtime.accountListProxy)
                require(factory.getBeanNamesForType(ProxyBookListUseCase::class.java).size == if (settings.bookListEnabled) 1 else 0)
                require(factory.getBeanNamesForType(BookListProxyHeadersFilter::class.java).size == if (settings.bookListEnabled) 1 else 0)
                if (settings.bookListEnabled) require(factory.getBean(ProxyBookListUseCase::class.java) === runtime.bookListProxy)
                require(factory.getBeanNamesForType(ProxyAccountCreateUseCase::class.java).size == if (settings.accountCreateEnabled) 1 else 0)
                require(factory.getBeanNamesForType(AccountCreateProxyHeadersFilter::class.java).size == if (settings.accountCreateEnabled) 1 else 0)
                if (settings.accountCreateEnabled) require(factory.getBean(ProxyAccountCreateUseCase::class.java) === runtime.accountCreateProxy)
                require(factory.getBeanNamesForType(ProxyBookCreateUseCase::class.java).size == if (settings.bookCreateEnabled) 1 else 0)
                require(factory.getBeanNamesForType(BookCreateProxyHeadersFilter::class.java).size == if (settings.bookCreateEnabled) 1 else 0)
                if (settings.bookCreateEnabled) require(factory.getBean(ProxyBookCreateUseCase::class.java) === runtime.bookCreateProxy)
                require(factory.getBeanNamesForType(ProxyBookDeleteUseCase::class.java).size == if (settings.bookDeleteEnabled) 1 else 0)
                if (settings.bookDeleteEnabled) require(factory.getBean(ProxyBookDeleteUseCase::class.java) === runtime.bookDeleteProxy)
                require(factory.getBeanNamesForType(ProxyAccountDeleteUseCase::class.java).size == if (settings.accountDeleteEnabled) 1 else 0)
                if (settings.accountDeleteEnabled) require(factory.getBean(ProxyAccountDeleteUseCase::class.java) === runtime.accountDeleteProxy)
                require(factory.getBeanNamesForType(ProxyImportArtifactDeleteUseCase::class.java).size == if (settings.importArtifactDeleteEnabled) 1 else 0)
                if (settings.importArtifactDeleteEnabled) {
                    require(factory.getBean(ProxyImportArtifactDeleteUseCase::class.java) === runtime.importArtifactDeleteProxy)
                }
                require(factory.getBeanNamesForType(ProxyImportSessionDeleteUseCase::class.java).size == if (settings.importSessionDeleteEnabled) 1 else 0)
                if (settings.importSessionDeleteEnabled) {
                    require(factory.getBean(ProxyImportSessionDeleteUseCase::class.java) === runtime.importSessionDeleteProxy)
                }
                require(factory.getBeanNamesForType(ProxyImportCreateUseCase::class.java).size == if (settings.importCreateEnabled) 1 else 0)
                require(factory.getBeanNamesForType(ImportCreateProxyHeadersFilter::class.java).size == if (settings.importCreateEnabled) 1 else 0)
                if (settings.importCreateEnabled) {
                    require(factory.getBean(ProxyImportCreateUseCase::class.java) === runtime.importCreateProxy)
                    require(factory.getBeanNamesForType(ImportCreateProxyController::class.java).size == 1)
                    require(factory.getBeanNamesForType(LegacyTradingImportCreateController::class.java).isEmpty())
                }
                require(factory.getBeanNamesForType(ProxyImportSessionGetUseCase::class.java).size == if (settings.importSessionGetEnabled) 1 else 0)
                require(factory.getBeanNamesForType(ImportSessionGetProxyHeadersFilter::class.java).size == if (settings.importSessionGetEnabled) 1 else 0)
                if (settings.importSessionGetEnabled) {
                    require(factory.getBean(ProxyImportSessionGetUseCase::class.java) === runtime.importSessionGetProxy)
                    require(factory.getBeanNamesForType(ImportSessionGetProxyController::class.java).size == 1)
                    require(factory.getBeanNamesForType(LegacyTradingImportSessionGetController::class.java).isEmpty())
                }
                require(factory.getBeanNamesForType(ProxyImportValidateUseCase::class.java).size == if (settings.importValidateEnabled) 1 else 0)
                require(factory.getBeanNamesForType(ImportValidateProxyHeadersFilter::class.java).size == if (settings.importValidateEnabled) 1 else 0)
                if (settings.importValidateEnabled) {
                    require(factory.getBean(ProxyImportValidateUseCase::class.java) === runtime.importValidateProxy)
                    require(factory.getBeanNamesForType(ImportValidateProxyController::class.java).size == 1)
                    require(factory.getBeanNamesForType(LegacyTradingImportValidateController::class.java).isEmpty())
                }
                require(factory.getBeanNamesForType(ProxyImportRetryUseCase::class.java).size == if (settings.importRetryEnabled) 1 else 0)
                require(factory.getBeanNamesForType(ImportRetryProxyHeadersFilter::class.java).size == if (settings.importRetryEnabled) 1 else 0)
                if (settings.importRetryEnabled) {
                    require(factory.getBean(ProxyImportRetryUseCase::class.java) === runtime.importRetryProxy)
                    require(factory.getBeanNamesForType(ImportRetryProxyController::class.java).size == 1)
                    require(factory.getBeanNamesForType(LegacyTradingImportRetryController::class.java).isEmpty())
                }
                val analysisSelected = settings.analysisOperations.isNotEmpty()
                require(factory.getBeanNamesForType(ProxyAnalysisUseCase::class.java).size == if (analysisSelected) 1 else 0)
                require(factory.getBeanNamesForType(AnalysisProxyHeadersFilter::class.java).size == if (analysisSelected) 1 else 0)
                if (analysisSelected) require(factory.getBean(ProxyAnalysisUseCase::class.java) === runtime.analysisProxy)
                for (route in AnalysisProxyRoute.entries) {
                    require(factory.getBeanNamesForType(route.controller).size == if (route.operation in settings.analysisOperations) 1 else 0)
                }
                val revisionGet = settings.ledgerRevisionGetEnabled
                val revisionList = settings.ledgerRevisionListStaging != null
                require(factory.getBeanNamesForType(LedgerRevisionProxyHeadersFilter::class.java).size == if (revisionGet || revisionList) 1 else 0)
                require(factory.getBeanNamesForType(ProxyLedgerRevisionGetUseCase::class.java).size == if (revisionGet) 1 else 0)
                require(factory.getBeanNamesForType(LedgerRevisionProxyRoute.GET.controller).size == if (revisionGet) 1 else 0)
                if (revisionGet) require(factory.getBean(ProxyLedgerRevisionGetUseCase::class.java) === runtime.ledgerRevisionGetProxy)
                require(factory.getBeanNamesForType(ProxyLedgerRevisionListUseCase::class.java).size == if (revisionList) 1 else 0)
                require(factory.getBeanNamesForType(LedgerRevisionProxyRoute.LIST.controller).size == if (revisionList) 1 else 0)
                if (revisionList) require(factory.getBean(ProxyLedgerRevisionListUseCase::class.java) === runtime.ledgerRevisionListProxy)
                val listSelected = settings.importSessionListStaging != null
                require(factory.getBeanNamesForType(ProxyImportSessionListUseCase::class.java).size == if (listSelected) 1 else 0)
                require(factory.getBeanNamesForType(ImportSessionListProxyHeadersFilter::class.java).size == if (listSelected) 1 else 0)
                if (listSelected) {
                    require(factory.getBean(ProxyImportSessionListUseCase::class.java) === runtime.importSessionListProxy)
                    require(factory.getBeanNamesForType(ImportSessionListProxyController::class.java).size == 1)
                    require(factory.getBeanNamesForType(TradingBookImportController::class.java).isEmpty())
                }
            } catch (_: Exception) {
                throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES)
            }
        }
    }
}
