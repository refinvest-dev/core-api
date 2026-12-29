package com.refinvest

import com.refinvest.core.tradingreview.application.ledgerrevision.get.ProxyLedgerRevisionGetService
import com.refinvest.core.tradingreview.application.ledgerrevision.list.ProxyLedgerRevisionListService
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.get.LedgerRevisionGetGateway
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.list.LedgerRevisionListGateway
import com.refinvest.core.tradingreview.application.analysis.relay.ProxyAnalysisService
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.refinvest.core.tradingreview.port.outbound.analysis.relay.AnalysisGateway
import com.refinvest.core.tradingreview.adapter.web.account.AccountCreateBodyAdvice
import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.book.BookCreateBodyAdvice
import com.refinvest.core.tradingreview.adapter.web.book.TradingAccountBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.application.account.create.ProxyAccountCreateService
import com.refinvest.core.tradingreview.application.account.delete.ProxyAccountDeleteService
import com.refinvest.core.tradingreview.application.book.create.ProxyBookCreateService
import com.refinvest.core.tradingreview.application.book.delete.ProxyBookDeleteService
import com.refinvest.core.tradingreview.application.importsession.delete.ProxyImportSessionDeleteService
import com.refinvest.core.tradingreview.application.importsession.deleteartifact.ProxyImportArtifactDeleteService
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import com.refinvest.core.tradingreview.application.importsession.create.ProxyImportCreateService
import com.refinvest.core.tradingreview.application.importsession.get.ProxyImportSessionGetService
import com.refinvest.core.tradingreview.application.importsession.list.ProxyImportSessionListService
import com.refinvest.core.tradingreview.application.importsession.upload.ProxyImportArtifactUploadService
import com.refinvest.core.tradingreview.application.importsession.retry.ProxyImportRetryService
import com.refinvest.core.tradingreview.application.importsession.validate.ProxyImportValidateService
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.retry.ImportRetryGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.validate.ImportValidateGateway
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.outbound.importsession.get.ImportSessionGetGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.list.ImportSessionListGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.upload.ImportArtifactUploadGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.create.ImportCreateGateway
import com.refinvest.core.tradingreview.port.outbound.account.create.AccountCreateGateway
import com.refinvest.core.tradingreview.port.outbound.account.delete.AccountDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.book.create.BookCreateGateway
import com.refinvest.core.tradingreview.port.outbound.book.delete.BookDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.delete.ImportSessionDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.deleteartifact.ImportArtifactDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice

class TradingApplicationStructureTest {
    @Test
    fun `resource controllers stay in separate packages and share the safe failure advice`() {
        val sourceRoot = workspaceRoot().resolve("tradingreview/adapter/web/src/main/kotlin")
        val types = kotlinClasses(sourceRoot)
        val controllers = types.filter { it.isAnnotationPresent(RestController::class.java) }
        assertEquals(30, controllers.size)
        controllers.forEach { controller ->
            assertTrue(controller.packageName != "com.refinvest.core.tradingreview.adapter.web", controller.name)
            assertTrue(controller.constructors.filterNot { it.isSynthetic }.single().parameterTypes.all {
                it.name.startsWith("com.refinvest.core.tradingreview.port.inbound.") ||
                    it.name == "tools.jackson.databind.ObjectMapper"
            }, controller.name)
            val file = sourceRoot.resolve(controller.name.replace('.', '/') + ".kt")
            assertTrue(Files.exists(file), "Each resource controller must have its own source file: $controller")
        }
        val advice = types.filter { it.isAnnotationPresent(RestControllerAdvice::class.java) }.toSet()
        assertEquals(
            setOf(TradingReviewExceptionHandler::class.java, AccountCreateBodyAdvice::class.java, BookCreateBodyAdvice::class.java),
            advice,
        )
        fun scopedControllers(type: Class<*>) =
            type.getAnnotation(RestControllerAdvice::class.java).assignableTypes.map { it.java }.toSet()
        assertEquals(controllers.toSet(), scopedControllers(TradingReviewExceptionHandler::class.java))
        assertEquals(setOf(TradingAccountController::class.java), scopedControllers(AccountCreateBodyAdvice::class.java))
        assertEquals(setOf(TradingAccountBookController::class.java), scopedControllers(BookCreateBodyAdvice::class.java))
    }

    @Test
    fun `account book and import services each implement one use case in its feature package`() {
        val root = workspaceRoot()
        val prefix = "com.refinvest.core.tradingreview"
        val contracts = kotlinClasses(root.resolve("tradingreview/port/src/main/kotlin"))
            .filter { it.isInterface && it.simpleName.endsWith("UseCase") &&
                it !in setOf(
                    ProxyAccountCreateUseCase::class.java, ProxyBookCreateUseCase::class.java,
                    ProxyAccountDeleteUseCase::class.java, ProxyBookDeleteUseCase::class.java,
                    ProxyImportArtifactDeleteUseCase::class.java, ProxyImportSessionDeleteUseCase::class.java,
                    ProxyImportCreateUseCase::class.java, ProxyImportSessionGetUseCase::class.java,
                    ProxyImportSessionListUseCase::class.java,
                    ProxyImportArtifactUploadUseCase::class.java, ProxyImportValidateUseCase::class.java,
                    ProxyImportRetryUseCase::class.java,
                ) &&
                listOf("account", "book", "importsession").any { feature ->
                    it.packageName.startsWith("$prefix.port.inbound.$feature.")
                } }
        assertEquals(14, contracts.size)
        val services = kotlinClasses(root.resolve("tradingreview/application/src/main/kotlin"))
            .filter { type -> contracts.any { it.isAssignableFrom(type) } }
        contracts.forEach { contract ->
            val service = services.single { contract.isAssignableFrom(it) }
            assertEquals(listOf(contract), service.interfaces.toList(), service.name)
            assertEquals(contract.packageName.replace(".port.inbound.", ".application."), service.packageName)
            assertTrue(service.constructors.single().parameterTypes.all {
                it.name.startsWith("$prefix.port.outbound.") ||
                    it == Clock::class.java || it == TransactionTemplate::class.java
            }, "Service must own orchestration through outbound ports: ${service.name}")
            val execute = service.declaredMethods.single { it.name == "execute" }
            val transaction = execute.getAnnotation(Transactional::class.java)
            if (contract.simpleName == "UploadTradingImportArtifactUseCase") {
                assertEquals(null, transaction, "File I/O must remain outside the short upload transaction")
                assertEquals(null, service.getAnnotation(Transactional::class.java))
            } else {
                assertTrue(transaction != null, "Missing transaction: ${service.name}")
                assertEquals(contract.simpleName.startsWith("Get") || contract.simpleName.startsWith("List"),
                    transaction.readOnly, service.name)
            }
        }
    }

    @Test
    fun `Account POST relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyAccountCreateUseCase::class.java, ProxyAccountCreateService::class.java, AccountCreateGateway::class.java,
        )
    }

    @Test
    fun `Book POST relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyBookCreateUseCase::class.java, ProxyBookCreateService::class.java, BookCreateGateway::class.java,
        )
    }

    @Test
    fun `Account DELETE relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyAccountDeleteUseCase::class.java, ProxyAccountDeleteService::class.java, AccountDeleteGateway::class.java,
        )
    }

    @Test
    fun `Raw-only artifact DELETE relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportArtifactDeleteUseCase::class.java, ProxyImportArtifactDeleteService::class.java,
            ImportArtifactDeleteGateway::class.java,
        )
    }

    @Test
    fun `ImportSession DELETE relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportSessionDeleteUseCase::class.java, ProxyImportSessionDeleteService::class.java,
            ImportSessionDeleteGateway::class.java,
        )
    }

    @Test
    fun `Book DELETE relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyBookDeleteUseCase::class.java, ProxyBookDeleteService::class.java, BookDeleteGateway::class.java,
        )
    }

    @Test
    fun `Import POST relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportCreateUseCase::class.java, ProxyImportCreateService::class.java, ImportCreateGateway::class.java,
        )
    }

    @Test
    fun `Import GET relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportSessionGetUseCase::class.java, ProxyImportSessionGetService::class.java, ImportSessionGetGateway::class.java,
        )
    }

    @Test
    fun `Import list relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportSessionListUseCase::class.java, ProxyImportSessionListService::class.java, ImportSessionListGateway::class.java,
        )
    }

    @Test
    fun `Import validate relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportValidateUseCase::class.java, ProxyImportValidateService::class.java, ImportValidateGateway::class.java,
        )
    }

    @Test
    fun `Import retry relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportRetryUseCase::class.java, ProxyImportRetryService::class.java, ImportRetryGateway::class.java,
        )
    }

    @Test
    fun `Import Artifact upload relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyImportArtifactUploadUseCase::class.java, ProxyImportArtifactUploadService::class.java, ImportArtifactUploadGateway::class.java,
        )
    }

    @Test
    fun `analysis relay owns its contract and does not open a Core transaction`() {
        assertRelay(
            ProxyAnalysisUseCase::class.java, ProxyAnalysisService::class.java, AnalysisGateway::class.java, AnalysisOperation::class.java,
        )
    }

    @Test
    fun `LedgerRevision relays own their contracts and do not open a Core transaction`() {
        assertRelay(
            ProxyLedgerRevisionGetUseCase::class.java, ProxyLedgerRevisionGetService::class.java, LedgerRevisionGetGateway::class.java,
        )
        assertRelay(
            ProxyLedgerRevisionListUseCase::class.java, ProxyLedgerRevisionListService::class.java, LedgerRevisionListGateway::class.java,
        )
    }

    private fun assertRelay(contract: Class<*>, expectedService: Class<*>, gateway: Class<*>, vararg selection: Class<*>) {
        val services = kotlinClasses(workspaceRoot().resolve("tradingreview/application/src/main/kotlin"))
        val service = services.single { contract.isAssignableFrom(it) }
        assertEquals(expectedService, service)
        assertEquals(listOf(contract), service.interfaces.toList())
        assertEquals(contract.packageName.replace(".port.inbound.", ".application."), service.packageName)
        assertEquals(selection.toList() + listOf(
            OwnerQueryDelegationIssuer::class.java, gateway, Duration::class.java,
            Clock::class.java, Function0::class.java,
        ), service.constructors.single { !it.isSynthetic }.parameterTypes.toList())
        assertEquals(null, service.getAnnotation(Transactional::class.java))
        assertEquals(null, service.declaredMethods.single { it.name == "execute" }.getAnnotation(Transactional::class.java))
    }

    @Test
    fun `normalization entry points own distinct use cases and share only admission support`() {
        val root = workspaceRoot()
        val prefix = "com.refinvest.core.tradingreview"
        val contracts = kotlinClasses(root.resolve("tradingreview/port/src/main/kotlin"))
            .filter { it.simpleName in setOf("ValidateTradingImportSessionUseCase", "RetryTradingImportSessionUseCase") }
        assertEquals(2, contracts.size)
        val application = kotlinClasses(root.resolve("tradingreview/application/src/main/kotlin"))
        val services = application.filter { type -> contracts.any { it.isAssignableFrom(type) } }
        assertEquals(2, services.size)
        contracts.forEach { contract ->
            val service = services.single { contract.isAssignableFrom(it) }
            assertEquals(listOf(contract), service.interfaces.toList(), service.name)
            assertEquals(contract.packageName.replace(".port.inbound.", ".application."), service.packageName)
            assertTrue(service.constructors.single().parameterTypes.all {
                it.name.startsWith("$prefix.port.outbound.") || it == Clock::class.java ||
                    it.name in setOf("$prefix.application.normalization.NormalizationAdmissionGuard",
                        "$prefix.application.normalization.NormalizationAdmissionFactory")
            }, "Use cases must own orchestration without delegating to another service: ${service.name}")
            val transaction = service.declaredMethods.single { it.name == "execute" }
                .getAnnotation(Transactional::class.java)
            assertTrue(transaction != null && !transaction.readOnly, service.name)
        }
        assertTrue(application.none { it.simpleName == "TradingNormalizationService" })
        val factory = application.single { it.simpleName == "NormalizationAdmissionFactory" }
        assertTrue(factory.interfaces.isEmpty())
        assertTrue(factory.constructors.single().parameterTypes.none {
            it == Clock::class.java || it.name.contains(".persistence.") || it.name.contains(".idempotency.")
        }, "Input creation must not lock, store, claim idempotency, or choose the current time")
    }

    @Test
    fun `normalization dispatch and poll own separate orchestration and short transaction boundaries`() {
        val root = workspaceRoot()
        val prefix = "com.refinvest.core.tradingreview"
        val contracts = kotlinClasses(root.resolve("tradingreview/port/src/main/kotlin"))
            .filter { it.simpleName in setOf("DispatchTradingNormalizationUseCase", "PollTradingNormalizationUseCase") }
        assertEquals(2, contracts.size)
        val application = kotlinClasses(root.resolve("tradingreview/application/src/main/kotlin"))
        val workers = application.filter { type -> contracts.any { it.isAssignableFrom(type) } }
        assertEquals(2, workers.size)
        contracts.forEach { contract ->
            val worker = workers.single { contract.isAssignableFrom(it) }
            assertEquals(listOf(contract), worker.interfaces.toList(), worker.name)
            assertEquals(contract.packageName.replace(".port.inbound.", ".application."), worker.packageName)
            assertEquals(null, worker.getAnnotation(Transactional::class.java), worker.name)
            assertTrue(worker.declaredMethods.none { it.isAnnotationPresent(Transactional::class.java) }, worker.name)
            assertTrue(worker.constructors.single().parameterTypes.all {
                it.name.startsWith("$prefix.port.outbound.") || it == Clock::class.java ||
                    it == TransactionTemplate::class.java || it.name == "tools.jackson.databind.ObjectMapper" ||
                    it.name in setOf("$prefix.application.normalization.NormalizationRetrySchedule",
                        "$prefix.application.normalization.NormalizationWorkerLifecycle")
            }, worker.name)
            val source = Files.readString(root.resolve("tradingreview/application/src/main/kotlin")
                .resolve(worker.name.replace('.', '/') + ".kt"))
            assertEquals(1, Regex("UUID\\.randomUUID\\(\\)").findAll(source).count(),
                "Only the per-claim lease owner is generated locally: ${worker.name}")
        }
        assertTrue(application.none { it.simpleName == "TradingNormalizationDispatcher" })
        val schedule = application.single { it.simpleName == "NormalizationRetrySchedule" }
        assertTrue(schedule.constructors.single().parameterTypes.none {
            it == Clock::class.java || it.name.contains(".persistence.") || it.name.contains(".compute.")
        }, "Pinned retry calculation must not choose a time or perform I/O")
    }

    @Test
    fun `artifact grants separate persistence signing and storage with suspended caller transactions`() {
        val root = workspaceRoot()
        val prefix = "com.refinvest.core.tradingreview"
        val application = kotlinClasses(root.resolve("tradingreview/application/src/main/kotlin"))
        val security = kotlinClasses(root.resolve("tradingreview/adapter/security/src/main/kotlin"))
        val persistenceRoot = root.resolve("tradingreview/adapter/persistence/src/main/kotlin")
        val persistence = kotlinClasses(persistenceRoot)
        for ((name, contract) in listOf("JdbcArtifactGrantIssueStore" to "ArtifactGrantIssueStore",
                "JdbcArtifactGrantRedemptionStore" to "ArtifactGrantRedemptionStore")) {
            val type = persistence.single { it.simpleName == name }
            assertEquals(listOf("$prefix.port.outbound.persistence.artifactgrant.$contract"), type.interfaces.map { it.name })
            val source = Files.readString(persistenceRoot.resolve(type.name.replace('.', '/') + ".kt"))
            assertTrue(!Regex("RawArtifactStorage|java\\.security|javax\\.crypto|InputStream|Clock|@Value")
                .containsMatchIn(source), "Persistence must only implement its database capability: $name")
        }
        assertTrue(persistence.none { it.simpleName == "JdbcArtifactAccessGrants" })
        val tokens = security.single { it.simpleName == "HmacArtifactGrantTokens" }
        assertTrue(tokens.constructors.single().parameterTypes.all { it == String::class.java })
        val redemption = application.single { it.simpleName == "RedeemTradingArtifactGrantService" }
        assertEquals("$prefix.application.artifactgrant.redeem", redemption.packageName)
        assertEquals(listOf("$prefix.port.inbound.artifactgrant.redeem.RedeemTradingArtifactGrantUseCase"),
            redemption.interfaces.map { it.name })
        val issuer = security.single { it.simpleName == "SignedArtifactAccessGrantIssuer" }
        for ((type, operation) in listOf(redemption to "execute", issuer to "issueReadGrant")) {
            assertTrue(type.constructors.single().parameterTypes.all {
                it.name.startsWith("$prefix.port.outbound.") || it == Clock::class.java
            }, type.name)
            val transaction = type.declaredMethods.single { it.name.startsWith(operation) }
                .getAnnotation(Transactional::class.java)
            assertEquals(org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED,
                transaction?.propagation, "External storage must suspend the caller transaction: ${type.name}")
        }
    }

    @Test
    fun `deletion purge remediation and external work have independent responsibilities`() {
        val root = workspaceRoot()
        val prefix = "com.refinvest.core.tradingreview"
        val application = kotlinClasses(root.resolve("tradingreview/application/src/main/kotlin"))
        val purge = application.single { it.simpleName == "PurgeTradingDeletionService" }
        val remediation = application.single { it.simpleName == "RemediateTradingDeletionService" }
        for ((type, contract, feature) in listOf(
                Triple(purge, "PurgeTradingDeletionUseCase", "purge"),
                Triple(remediation, "RemediateTradingDeletionUseCase", "remediate"))) {
            assertEquals(listOf("$prefix.port.inbound.deletion.$feature.$contract"), type.interfaces.map { it.name })
            assertEquals("$prefix.application.deletion.$feature", type.packageName)
            assertTrue(type.constructors.single().parameterTypes.all {
                it.name.startsWith("$prefix.port.outbound.") || it == Clock::class.java ||
                    it == TransactionTemplate::class.java ||
                    it.name == "$prefix.application.deletion.purge.DeletionExternalPurger"
            }, type.name)
        }
        assertEquals(org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED,
            purge.getDeclaredMethod("purgePending").getAnnotation(Transactional::class.java)?.propagation)
        val repairTransaction = remediation.declaredMethods.single { it.name == "execute" }
            .getAnnotation(Transactional::class.java)
        assertTrue(repairTransaction != null && !repairTransaction.readOnly)
        assertEquals(org.springframework.transaction.annotation.Propagation.REQUIRED, repairTransaction.propagation)
        val external = application.single { it.simpleName == "DeletionExternalPurger" }
        assertTrue(external.constructors.single().parameterTypes.all {
            it.name.startsWith("$prefix.port.outbound.storage.") || it.name.startsWith("$prefix.port.outbound.compute.")
        }, "External purge must not own persistence, clocks or root transitions")
        assertTrue(application.none { it.simpleName == "TradingDeletionService" })
        val persistence = kotlinClasses(root.resolve("tradingreview/adapter/persistence/src/main/kotlin"))
        for ((name, contract) in listOf("JdbcTradingDeletionWorkStore" to "TradingDeletionWorkStore",
                "JdbcTradingDeletionRemediationAdapter" to "TradingDeletionRemediation")) {
            val type = persistence.single { it.simpleName == name }
            assertEquals(listOf("$prefix.port.outbound.persistence.deletion.$contract"), type.interfaces.map { it.name })
        }
        assertTrue(persistence.single { it.simpleName == "JdbcTradingDeletionWorkStore" }.declaredMethods
            .none { it.name.startsWith("remediate") })
    }

    private fun kotlinClasses(root: Path): List<Class<*>> = Files.walk(root).use { files ->
        files.filter { it.toString().endsWith(".kt") }.flatMap { file ->
            val source = Files.readString(file)
            val pkg = Regex("(?m)^package ([\\w.]+)").find(source)!!.groupValues[1]
            Regex("(?m)^(?:(?:open|internal|data|sealed|fun) )*(?:class|interface) (\\w+)")
                .findAll(source).map { Class.forName("$pkg.${it.groupValues[1]}") }.toList().stream()
        }.toList()
    }

    private fun workspaceRoot(): Path = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
        .first { Files.exists(it.resolve("settings.gradle.kts")) }
}
