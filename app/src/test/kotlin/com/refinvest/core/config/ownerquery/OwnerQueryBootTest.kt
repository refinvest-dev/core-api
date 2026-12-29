package com.refinvest.core.config.ownerquery

import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.ledgerrevision.LedgerRevisionProxyRoute
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxyRoute
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.AnalysisProxyCommand
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.MACSigner
import com.refinvest.OwnerQueryProxyConfigurationTest
import com.refinvest.core.auth.adapter.web.authority.MemberAuthorityController
import com.refinvest.core.auth.adapter.web.authority.MemberAuthoritySecurityConfiguration
import com.refinvest.core.auth.adapter.web.config.SecurityConfiguration
import com.refinvest.core.auth.adapter.web.cookie.AuthCookieWriter
import com.refinvest.core.auth.port.inbound.authority.CheckMemberAuthorityUseCase
import com.refinvest.core.auth.port.inbound.delegation.IssueOwnerQueryDelegationUseCase
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.config.OwnerQueryProxyConfiguration
import com.refinvest.core.shared.kernel.member.MemberId
import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.book.TradingBookController
import com.refinvest.core.tradingreview.adapter.web.book.TradingAccountBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportArtifactUploadProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportArtifactUploadProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportArtifactUploadController
import com.refinvest.core.tradingreview.adapter.web.importsession.TradingBookImportController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportRetryProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportValidateProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportRetryProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportValidateProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportRetryController
import com.refinvest.core.tradingreview.adapter.web.importsession.LegacyTradingImportValidateController
import com.refinvest.core.tradingreview.port.inbound.importsession.get.GetTradingImportSessionUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.retry.RetryTradingImportSessionUseCase
import com.refinvest.core.tradingreview.port.inbound.normalization.validate.ValidateTradingImportSessionUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ListTradingImportsUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.UploadTradingImportArtifactUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerMetadataReader
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import com.refinvest.core.tradingreview.adapter.web.ownerquery.AccountListProxyHeadersFilter
import com.refinvest.core.tradingreview.adapter.web.ownerquery.BookListProxyHeadersFilter
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.adapter.web.account.AccountCreateProxyHeadersFilter
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import com.refinvest.core.tradingreview.adapter.web.book.BookCreateProxyHeadersFilter
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.*
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader
import org.springframework.core.env.MapPropertySource
import org.springframework.mock.web.MockServletContext
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.GenericWebApplicationContext
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier
import javax.sql.DataSource
import kotlin.test.*

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OwnerQueryBootTest {
    private lateinit var snapshot: Path
    private val primary = mock(DataSource::class.java)

    @Test
    fun `book delete relay selects its own capability with the legacy deletion worker off`() {
        val settings = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put("trading-review.book-delete-proxy.enabled", "true")
        }
        context(settings).use { ctx -> assertFails { ctx.refresh() } }
        settings["refinvest.trading-review.deletion-enabled"] = "false"
        context(settings).use { ctx ->
            ctx.refresh()
            assertSame(ctx.getBean(OwnerQueryRuntime::class.java).bookDeleteProxy, ctx.getBean(ProxyBookDeleteUseCase::class.java))
            assertTrue(ctx.getBeansOfType(ProxyBookCreateUseCase::class.java).isEmpty())
        }
    }

    @Test
    fun `account delete relay selects its own capability with the legacy deletion worker off`() {
        val settings = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put("trading-review.account-delete-proxy.enabled", "true")
        }
        context(settings).use { ctx -> assertFails { ctx.refresh() } }
        val disabledRuntime = settings.toMutableMap().apply {
            put("trading-review.owner-query-runtime.enabled", "false")
        }
        assertFails { OwnerQueryBootSettings.read(org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", disabledRuntime))
        }) }
        settings["refinvest.trading-review.deletion-enabled"] = "false"
        context(settings).use { ctx ->
            ctx.refresh()
            assertSame(ctx.getBean(OwnerQueryRuntime::class.java).accountDeleteProxy, ctx.getBean(ProxyAccountDeleteUseCase::class.java))
            assertTrue(ctx.getBeansOfType(ProxyBookDeleteUseCase::class.java).isEmpty())
        }
    }

    @Test
    fun `raw artifact delete relay selects its own capability with the legacy deletion worker off`() {
        val settings = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put("trading-review.import-artifact-delete-proxy.enabled", "true")
        }
        // The Core deletion Worker must be explicitly stopped: absent or true is refused.
        context(settings).use { ctx -> assertFails { ctx.refresh() } }
        settings["refinvest.trading-review.deletion-enabled"] = "true"
        context(settings).use { ctx -> assertFails { ctx.refresh() } }
        // Selection needs the owner-query runtime (and its TLS and protected snapshot).
        val disabledRuntime = settings.toMutableMap().apply {
            put("refinvest.trading-review.deletion-enabled", "false")
            put("trading-review.owner-query-runtime.enabled", "false")
        }
        assertFails { OwnerQueryBootSettings.read(org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", disabledRuntime))
        }) }
        settings["refinvest.trading-review.deletion-enabled"] = "false"
        context(settings).use { ctx ->
            ctx.refresh()
            assertSame(ctx.getBean(OwnerQueryRuntime::class.java).importArtifactDeleteProxy,
                ctx.getBean(ProxyImportArtifactDeleteUseCase::class.java))
            // Selecting one deletion never selects another operation.
            assertTrue(ctx.getBeansOfType(ProxyAccountDeleteUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyBookDeleteUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyImportArtifactUploadUseCase::class.java).isEmpty())
        }
        // Other deletion capabilities do not select this one.
        val account = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put("trading-review.account-delete-proxy.enabled", "true")
            put("refinvest.trading-review.deletion-enabled", "false")
        }
        context(account).use { ctx ->
            ctx.refresh()
            assertTrue(ctx.getBeansOfType(ProxyImportArtifactDeleteUseCase::class.java).isEmpty())
        }
    }

    @Test
    fun `import session delete relay selects its own capability with the legacy deletion worker off`() {
        val settings = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put("trading-review.import-session-delete-proxy.enabled", "true")
        }
        // The Core deletion Worker must be explicitly stopped: absent or true is refused.
        context(settings).use { ctx -> assertFails { ctx.refresh() } }
        settings["refinvest.trading-review.deletion-enabled"] = "true"
        context(settings).use { ctx -> assertFails { ctx.refresh() } }
        // Selection needs the owner-query runtime (and its TLS and protected snapshot).
        val disabledRuntime = settings.toMutableMap().apply {
            put("refinvest.trading-review.deletion-enabled", "false")
            put("trading-review.owner-query-runtime.enabled", "false")
        }
        assertFails { OwnerQueryBootSettings.read(org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", disabledRuntime))
        }) }
        settings["refinvest.trading-review.deletion-enabled"] = "false"
        context(settings).use { ctx ->
            ctx.refresh()
            assertSame(ctx.getBean(OwnerQueryRuntime::class.java).importSessionDeleteProxy,
                ctx.getBean(ProxyImportSessionDeleteUseCase::class.java))
            // Selecting one deletion never selects another operation.
            assertTrue(ctx.getBeansOfType(ProxyAccountDeleteUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyBookDeleteUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyImportArtifactUploadUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyImportArtifactDeleteUseCase::class.java).isEmpty())
        }
        // Other deletion capabilities do not select this one.
        val account = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put("trading-review.account-delete-proxy.enabled", "true")
            put("refinvest.trading-review.deletion-enabled", "false")
        }
        context(account).use { ctx ->
            ctx.refresh()
            assertTrue(ctx.getBeansOfType(ProxyImportSessionDeleteUseCase::class.java).isEmpty())
        }
    }

    @BeforeAll
    fun inputs(@TempDir directory: Path) {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val keytool = Path.of(System.getProperty("java.home"), "bin", if (System.getProperty("os.name").startsWith("Windows")) "keytool.exe" else "keytool")
        val store = directory.resolve("synthetic-ca.p12")
        val process = ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "fixture", "-keystore", store.toString(),
            "-storetype", "PKCS12", "-storepass", "fixture-only", "-dname", "CN=synthetic", "-ext", "bc=ca:true",
            "-validity", "2", "-keyalg", "RSA", "-keysize", "2048", "-noprompt")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        if (!process.waitFor(30, TimeUnit.SECONDS)) { process.destroyForcibly(); error("Synthetic CA generation timed out") }
        check(process.exitValue() == 0) { "Synthetic CA generation failed" }
        val keys = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(store).use { load(it, "fixture-only".toCharArray()) } }
        fun pem(label: String, bytes: ByteArray) = "-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(bytes) + "\n-----END $label-----"
        val input = mapOf("issuer" to "https://synthetic.invalid/issuer", "signingKid" to "synthetic", "privateKey" to pem("PRIVATE KEY", key.private.encoded),
            "keys" to listOf(mapOf("issuer" to "https://synthetic.invalid/issuer", "kid" to "synthetic", "publicKey" to pem("PUBLIC KEY", key.public.encoded))),
            "goOrigin" to "https://127.0.0.1:65534", "goCredential" to "A".repeat(43), "goRootCAs" to pem("CERTIFICATE", keys.getCertificate("fixture").encoded),
            "authorityCredentials" to listOf("B".repeat(43)), "requestTimeout" to "PT5S", "connectTimeout" to "PT1S",
            "shutdownTimeout" to "PT1S", "queryTimeoutSeconds" to 2, "maxInFlight" to 4)
        snapshot = directory.resolve("snapshot.json")
        Files.write(snapshot, JsonMapper.builder().build().writeValueAsBytes(input))
    }

    private fun selected(): MutableMap<String, Any> = mutableMapOf(
        "trading-review.owner-query-runtime.enabled" to "true", "trading-review.owner-query-proxy.enabled" to "true",
        "trading-review.owner-query-runtime.snapshot-file" to snapshot.toString(),
        "trading-review.owner-query-runtime.preparation-timeout" to "PT10S", "trading-review.owner-query-runtime.drain-timeout" to "PT1S",
        "server.ssl.enabled" to "true", "refinvest.security.web-origin" to "https://web.invalid",
    )

    private fun context(properties: Map<String, Any>, adapters: Boolean = true, duplicate: Boolean = false,
                        observed: AtomicReference<OwnerQueryRuntime>? = null, duplicateList: Boolean = false, duplicateBookList: Boolean = false, duplicateCreate: Boolean = false,
                        duplicateBookCreate: Boolean = false): GenericWebApplicationContext {
        val context = GenericWebApplicationContext()
        context.servletContext = MockServletContext()
        context.environment.propertySources.addFirst(MapPropertySource("selected", properties))
        context.registerBean("primary", DataSource::class.java, Supplier { primary })
        context.registerBean("member", CurrentMemberIdProvider::class.java, Supplier { CurrentMemberIdProvider { MemberId(1) } })
        context.registerBean("clock", Clock::class.java, Supplier { Clock.systemUTC() })
        context.registerBean(ListTradingImportsUseCase::class.java, Supplier { mock(ListTradingImportsUseCase::class.java) })
        context.registerBean(UploadTradingImportArtifactUseCase::class.java, Supplier { mock(UploadTradingImportArtifactUseCase::class.java) })
        context.registerBean(ValidateTradingImportSessionUseCase::class.java, Supplier { mock(ValidateTradingImportSessionUseCase::class.java) })
        context.registerBean(RetryTradingImportSessionUseCase::class.java, Supplier { mock(RetryTradingImportSessionUseCase::class.java) })
        context.registerBean(GetTradingImportSessionUseCase::class.java, Supplier { mock(GetTradingImportSessionUseCase::class.java) })
        if (duplicate) context.registerBean("duplicateIssuer", IssueOwnerQueryDelegationUseCase::class.java, Supplier { mock(IssueOwnerQueryDelegationUseCase::class.java) })
        if (duplicateList) context.registerBean("duplicateList", ProxyAccountListUseCase::class.java, Supplier { mock(ProxyAccountListUseCase::class.java) })
        if (duplicateBookList) context.registerBean("duplicateBookList", ProxyBookListUseCase::class.java, Supplier { mock(ProxyBookListUseCase::class.java) })
        if (duplicateCreate) context.registerBean("duplicateCreate", ProxyAccountCreateUseCase::class.java,
            Supplier { mock(ProxyAccountCreateUseCase::class.java) })
        if (duplicateBookCreate) context.registerBean("duplicateBookCreate", ProxyBookCreateUseCase::class.java,
            Supplier { mock(ProxyBookCreateUseCase::class.java) })
        if (observed != null) context.beanFactory.addBeanPostProcessor(object : BeanPostProcessor {
            override fun postProcessAfterInitialization(bean: Any, name: String): Any {
                if (bean is OwnerQueryRuntime) observed.set(bean)
                return bean
            }
        })
        for (name in listOf("account.create.CreateTradingAccountUseCase", "account.get.GetTradingAccountUseCase", "account.list.ListTradingAccountsUseCase",
            "account.delete.DeleteTradingAccountUseCase", "book.get.GetTradingBookUseCase", "book.delete.DeleteTradingBookUseCase",
            "book.create.CreateTradingBookUseCase", "book.list.ListTradingBooksUseCase")) {
            @Suppress("UNCHECKED_CAST")
            val type = Class.forName("com.refinvest.core.tradingreview.port.inbound.$name") as Class<Any>
            context.registerBean(name, type, Supplier { mock(type) })
        }
        val reader = AnnotatedBeanDefinitionReader(context)
        // Discover the conditional adapters before their runtime Bean definitions.
        if (adapters) reader.register(MemberAuthorityController::class.java, MemberAuthoritySecurityConfiguration::class.java)
        reader.register(OwnerQueryRuntimeConfiguration::class.java, OwnerQueryProxyConfiguration::class.java,
            OwnerQueryProxyConfigurationTest.ProxyMvcConfiguration::class.java, SecurityConfiguration::class.java,
            TradingAccountController::class.java, TradingBookController::class.java, TradingAccountBookController::class.java,
            TradingReviewExceptionHandler::class.java, AccountListProxyHeadersFilter::class.java, BookListProxyHeadersFilter::class.java,
            AccountCreateProxyHeadersFilter::class.java, BookCreateProxyHeadersFilter::class.java,
            ImportSessionListProxyController::class.java, ImportSessionListProxyHeadersFilter::class.java, TradingBookImportController::class.java,
            ImportArtifactUploadProxyController::class.java, ImportArtifactUploadProxyHeadersFilter::class.java,
            LegacyTradingImportArtifactUploadController::class.java, ImportValidateProxyController::class.java,
            ImportValidateProxyHeadersFilter::class.java, LegacyTradingImportValidateController::class.java,
            ImportRetryProxyController::class.java, ImportRetryProxyHeadersFilter::class.java, LegacyTradingImportRetryController::class.java,
            AnalysisProxyHeadersFilter::class.java, *AnalysisProxyRoute.entries.map { it.controller }.toTypedArray(),
            LedgerRevisionProxyHeadersFilter::class.java, *LedgerRevisionProxyRoute.entries.map { it.controller }.toTypedArray())
        return context
    }

    @Test
    fun `import validate relay is selected alone and needs only the runtime TLS and a protected snapshot`() {
        val flag = "trading-review.import-validate-proxy.enabled"
        val web = mapOf("refinvest.security.web-origin" to "https://web.invalid")
        fun environment(properties: Map<String, Any>) = org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", properties))
        }
        // Unselected: Core's own admission is the only Validate writer and no relay Bean exists.
        context(web).use { ctx ->
            ctx.refresh()
            assertEquals(1, ctx.getBeanNamesForType(LegacyTradingImportValidateController::class.java).size)
            assertTrue(ctx.getBeanNamesForType(ImportValidateProxyController::class.java).isEmpty())
            assertTrue(ctx.getBeanNamesForType(ImportValidateProxyHeadersFilter::class.java).isEmpty())
            assertTrue(ctx.getBeanNamesForType(ProxyImportValidateUseCase::class.java).isEmpty())
        }
        // Selection without the owner-query runtime, TLS or a snapshot is refused at boot.
        context(web + (flag to "true")).use { assertFails { it.refresh() } }
        val selected = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put(flag, "true")
        }
        assertFails { OwnerQueryBootSettings.read(environment(selected + ("trading-review.owner-query-runtime.enabled" to "false"))) }
        assertFails { OwnerQueryBootSettings.read(environment(selected + ("server.ssl.enabled" to "false"))) }
        assertFails { OwnerQueryBootSettings.read(environment(selected - "server.ssl.enabled")) }
        assertFails { OwnerQueryBootSettings.read(environment(selected - "trading-review.owner-query-runtime.snapshot-file")) }
        assertFails { OwnerQueryBootSettings.read(environment(selected + (flag to "yes"))) }
        context(selected + ("trading-review.owner-query-runtime.snapshot-file" to snapshot.resolveSibling("missing.json").toString()))
            .use { assertFails { it.refresh() } }

        // The relay selects only itself. No Worker setting is required for it (undetermined) and none is changed.
        for (worker in listOf<Map<String, Any>>(emptyMap(), mapOf("refinvest.trading-review.deletion-enabled" to "true"),
            mapOf("refinvest.trading-review.deletion-enabled" to "false"), mapOf("refinvest.compute.enabled" to "true"))) {
            context(selected + worker).use { ctx ->
                ctx.refresh()
                assertSame(ctx.getBean(OwnerQueryRuntime::class.java).importValidateProxy, ctx.getBean(ProxyImportValidateUseCase::class.java))
                assertEquals(1, ctx.getBeanNamesForType(ImportValidateProxyController::class.java).size)
                assertEquals(1, ctx.getBeanNamesForType(ImportValidateProxyHeadersFilter::class.java).size)
                assertTrue(ctx.getBeanNamesForType(LegacyTradingImportValidateController::class.java).isEmpty())
                for (other in listOf(ProxyImportCreateUseCase::class.java, ProxyImportArtifactUploadUseCase::class.java,
                    ProxyImportArtifactDeleteUseCase::class.java, ProxyImportSessionGetUseCase::class.java,
                    ProxyImportSessionListUseCase::class.java, ProxyBookDeleteUseCase::class.java, ProxyAccountDeleteUseCase::class.java)) {
                    assertTrue(ctx.getBeansOfType(other).isEmpty(), other.simpleName)
                }
            }
        }
        // No other operation's flag selects it, in either direction.
        for (other in listOf("import-artifact-upload-proxy", "owner-query-proxy")) {
            val properties = selected().apply {
                put("trading-review.owner-query-proxy.enabled", "false")
                put("trading-review.$other.enabled", "true")
            }
            context(properties).use { ctx ->
                ctx.refresh()
                assertTrue(ctx.getBeansOfType(ProxyImportValidateUseCase::class.java).isEmpty(), other)
                assertEquals(1, ctx.getBeanNamesForType(LegacyTradingImportValidateController::class.java).size, other)
            }
        }
    }

    @Test
    fun `import retry relay is selected alone and needs only the runtime TLS and a protected snapshot`() {
        val flag = "trading-review.import-retry-proxy.enabled"
        val web = mapOf("refinvest.security.web-origin" to "https://web.invalid")
        fun environment(properties: Map<String, Any>) = org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", properties))
        }
        // Unselected: Core's own admission is the only retry writer and no relay Bean exists.
        context(web).use { ctx ->
            ctx.refresh()
            assertEquals(1, ctx.getBeanNamesForType(LegacyTradingImportRetryController::class.java).size)
            assertTrue(ctx.getBeanNamesForType(ImportRetryProxyController::class.java).isEmpty())
            assertTrue(ctx.getBeanNamesForType(ImportRetryProxyHeadersFilter::class.java).isEmpty())
            assertTrue(ctx.getBeanNamesForType(ProxyImportRetryUseCase::class.java).isEmpty())
        }
        // Selection without the owner-query runtime, TLS or a snapshot is refused at boot.
        context(web + (flag to "true")).use { assertFails { it.refresh() } }
        val selected = selected().apply {
            put("trading-review.owner-query-proxy.enabled", "false")
            put(flag, "true")
        }
        assertFails { OwnerQueryBootSettings.read(environment(selected + ("trading-review.owner-query-runtime.enabled" to "false"))) }
        assertFails { OwnerQueryBootSettings.read(environment(selected + ("server.ssl.enabled" to "false"))) }
        assertFails { OwnerQueryBootSettings.read(environment(selected - "server.ssl.enabled")) }
        assertFails { OwnerQueryBootSettings.read(environment(selected - "trading-review.owner-query-runtime.snapshot-file")) }
        assertFails { OwnerQueryBootSettings.read(environment(selected + (flag to "yes"))) }
        context(selected + ("trading-review.owner-query-runtime.snapshot-file" to snapshot.resolveSibling("missing.json").toString()))
            .use { assertFails { it.refresh() } }

        // The relay selects only itself. No Worker setting is required for it (undetermined) and none is changed.
        for (worker in listOf<Map<String, Any>>(emptyMap(), mapOf("refinvest.trading-review.deletion-enabled" to "true"),
            mapOf("refinvest.trading-review.deletion-enabled" to "false"), mapOf("refinvest.compute.enabled" to "true"))) {
            context(selected + worker).use { ctx ->
                ctx.refresh()
                assertSame(ctx.getBean(OwnerQueryRuntime::class.java).importRetryProxy, ctx.getBean(ProxyImportRetryUseCase::class.java))
                assertEquals(1, ctx.getBeanNamesForType(ImportRetryProxyController::class.java).size)
                assertEquals(1, ctx.getBeanNamesForType(ImportRetryProxyHeadersFilter::class.java).size)
                assertTrue(ctx.getBeanNamesForType(LegacyTradingImportRetryController::class.java).isEmpty())
                for (other in listOf(ProxyImportValidateUseCase::class.java, ProxyImportCreateUseCase::class.java, ProxyImportArtifactUploadUseCase::class.java,
                    ProxyImportArtifactDeleteUseCase::class.java, ProxyImportSessionGetUseCase::class.java,
                    ProxyImportSessionListUseCase::class.java, ProxyBookDeleteUseCase::class.java, ProxyAccountDeleteUseCase::class.java)) {
                    assertTrue(ctx.getBeansOfType(other).isEmpty(), other.simpleName)
                }
            }
        }
        // No other operation's flag selects it, in either direction.
        for (other in listOf("import-validate-proxy", "import-artifact-upload-proxy", "owner-query-proxy")) {
            val properties = selected().apply {
                put("trading-review.owner-query-proxy.enabled", "false")
                put("trading-review.$other.enabled", "true")
            }
            context(properties).use { ctx ->
                ctx.refresh()
                assertTrue(ctx.getBeansOfType(ProxyImportRetryUseCase::class.java).isEmpty(), other)
                assertEquals(1, ctx.getBeanNamesForType(LegacyTradingImportRetryController::class.java).size, other)
            }
        }
    }

    private val analysisPaths = mapOf(
        AnalysisProxyRoute.ADMIT to "/ledger-revisions/51/analyses",
        AnalysisProxyRoute.RUN_READ to "/trading-analysis-runs/71",
        AnalysisProxyRoute.RUNS_LIST to "/trading-books/31/analysis-runs",
        AnalysisProxyRoute.REVIEW_READ to "/trading-analysis-runs/71/review",
        AnalysisProxyRoute.METRIC_READ to "/trading-analysis-runs/71/metrics/ENTRY_WITHIN_WINDOW_AFTER_LOSS",
        AnalysisProxyRoute.METRIC_PAIRS_LIST to "/trading-analysis-runs/71/metrics/INITIAL_EXPOSURE_CHANGE_AFTER_LOSS/pairs",
        AnalysisProxyRoute.REVIEW_UNITS_LIST to "/trading-analysis-runs/71/review-units",
        AnalysisProxyRoute.REVIEW_UNIT_READ to "/trading-analysis-runs/71/review-units/unit-1",
        AnalysisProxyRoute.REVIEW_UNIT_EVIDENCE_READ to "/trading-analysis-runs/71/review-units/unit-1/evidence",
    )

    @Test
    fun `no analysis operation is selected unless its own setting says so`() {
        val web = mapOf("refinvest.security.web-origin" to "https://web.invalid")
        val runtimeOnly = selected()
        for (properties in listOf(web, runtimeOnly)) {
            context(properties).use { ctx ->
                ctx.refresh()
                assertTrue(ctx.getBeansOfType(ProxyAnalysisUseCase::class.java).isEmpty())
                assertTrue(ctx.getBeansOfType(AnalysisProxyHeadersFilter::class.java).isEmpty())
                for (route in AnalysisProxyRoute.entries) assertTrue(ctx.getBeanNamesForType(route.controller).isEmpty(), route.name)
                assertTrue(OwnerQueryBootSettings.read(ctx.environment).analysisOperations.isEmpty())
            }
        }
    }

    @Test
    fun `each analysis operation is selected alone and needs the runtime TLS and a protected snapshot`() {
        fun environment(properties: Map<String, Any>) = org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", properties))
        }
        for (route in AnalysisProxyRoute.entries) {
            val flag = "trading-review.${route.flag}.enabled"
            val settings = selected().apply {
                put("trading-review.owner-query-proxy.enabled", "false")
                put(flag, "true")
            }
            assertEquals(setOf(route.operation), OwnerQueryBootSettings.read(environment(settings)).analysisOperations)
            for (bad in listOf(settings + ("trading-review.owner-query-runtime.enabled" to "false"), settings + ("server.ssl.enabled" to "false"),
                settings - "server.ssl.enabled", settings - "trading-review.owner-query-runtime.snapshot-file", settings + (flag to "yes"),
                mapOf(flag to "true"))) {
                assertFails(route.name) { OwnerQueryBootSettings.read(environment(bad)) }
            }

            context(settings).use { ctx ->
                ctx.refresh()
                assertSame(ctx.getBean(OwnerQueryRuntime::class.java).analysisProxy, ctx.getBean(ProxyAnalysisUseCase::class.java))
                assertEquals(1, ctx.getBeanNamesForType(AnalysisProxyHeadersFilter::class.java).size)
                assertEquals(listOf(route), AnalysisProxyRoute.entries.filter { ctx.getBeanNamesForType(it.controller).isNotEmpty() })
                for (other in listOf(ProxyImportValidateUseCase::class.java, ProxyImportCreateUseCase::class.java, ProxyBookListUseCase::class.java)) {
                    assertTrue(ctx.getBeansOfType(other).isEmpty(), other.simpleName)
                }
                // The shared Bean does not serve an operation that was not selected.
                val other = if (route == AnalysisProxyRoute.RUN_READ) AnalysisRequest.ReviewRead("71") else AnalysisRequest.RunRead("71")
                val refused = ctx.getBean(OwnerQueryRuntime::class.java).analysisProxy
                    .execute(AnalysisProxyCommand(other, null, null)).result.toCompletableFuture().join()
                assertEquals(com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,
                    assertIs<AnalysisRelayResult.Failure>(refused).kind)
            }
        }
    }

    @Test
    fun `a second analysis proxy stops the start whether or not an operation is selected`() {
        for (flags in listOf(emptyMap(), mapOf("trading-review.analysis-run-read-proxy.enabled" to "true"))) {
            context(selected() + flags).use { ctx ->
                ctx.registerBean("foreignAnalysis", ProxyAnalysisUseCase::class.java, Supplier { mock(ProxyAnalysisUseCase::class.java) })
                assertFails("$flags") { ctx.refresh() }
            }
        }
    }

    @Test
    fun `selected analysis routes stay behind the JWT cookie and only admission needs CSRF`() {
        val properties = selected().apply {
            this["trading-review.owner-query-proxy.enabled"] = "false"
            AnalysisProxyRoute.entries.forEach { this["trading-review.${it.flag}.enabled"] = "true" }
        }
        context(properties).use { ctx ->
            ctx.refresh()
            val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                ctx.getBean(AnalysisProxyHeadersFilter::class.java),
                ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
            ).build()
            val now = Instant.now()
            val token = JWSObject(JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), Payload(mapOf(
                "sub" to "42", "role" to "MEMBER", "iat" to now.epochSecond, "exp" to now.plusSeconds(60).epochSecond,
            ))).apply { sign(MACSigner(ByteArray(64) { 65 })) }
            val access = Cookie(AuthCookieWriter.ACCESS_COOKIE_NAME, token.serialize())
            val csrf = Cookie("XSRF-TOKEN", "fixture-csrf")
            for ((route, path) in analysisPaths) {
                val write = route == AnalysisProxyRoute.ADMIT
                fun builder() = if (write) post(path).header("Idempotency-Key", "analysis-1").contentType("application/json")
                    .content("""{"analysisConfig":{}}""") else get(path)
                fun protected() = builder().apply { if (write) cookie(csrf).header("X-XSRF-TOKEN", "fixture-csrf") }
                mvc.perform(protected()).andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                if (write) mvc.perform(builder().cookie(access)).andExpect(status().isForbidden)
                    .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value("CSRF_VALIDATION_FAILED"))

                // A well formed request reaches the unreachable Go origin: the failure is a public 502, not a Core answer.
                val sent = mvc.perform(protected().cookie(access)).andReturn()
                val done = if (sent.request.isAsyncStarted) mvc.perform(asyncDispatch(sent)).andReturn() else sent
                assertEquals(502, done.response.status, path)
                assertEquals("no-store", done.response.getHeader("Cache-Control"))
                assertTrue(done.response.contentAsString.contains("UPSTREAM_SERVICE_ERROR"))
            }
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `selected validation stays behind JWT cookie and CSRF and never falls back to Core admission`() {
        val flag = "trading-review.import-validate-proxy.enabled"
        val route = "/trading-import-sessions/42/validation"
        val properties = selected().apply {
            this["trading-review.owner-query-proxy.enabled"] = "false"
            this[flag] = "true"
        }
        context(properties).use { ctx ->
            ctx.refresh()
            val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                ctx.getBean(ImportValidateProxyHeadersFilter::class.java),
                ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
            ).build()
            val csrf = Cookie("XSRF-TOKEN", "fixture-csrf")
            mvc.perform(post(route).cookie(csrf).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))

            val now = Instant.now()
            val token = JWSObject(JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), Payload(mapOf(
                "sub" to "42", "role" to "MEMBER", "iat" to now.epochSecond, "exp" to now.plusSeconds(60).epochSecond,
            ))).apply { sign(MACSigner(ByteArray(64) { 65 })) }
            val access = Cookie(AuthCookieWriter.ACCESS_COOKIE_NAME, token.serialize())
            mvc.perform(post(route).cookie(access)).andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("CSRF_VALIDATION_FAILED"))
            mvc.perform(post(route).cookie(access, csrf).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))

            // A well formed request reaches the unreachable Go origin: the failure is a public 502 and Core never admits itself.
            val sent = mvc.perform(post(route).cookie(access, csrf).header("X-XSRF-TOKEN", "fixture-csrf")
                .header("Idempotency-Key", "validate-1").contentType("application/json").content("{}")).andReturn()
            val done = if (sent.request.isAsyncStarted) mvc.perform(asyncDispatch(sent)).andReturn() else sent
            assertEquals(502, done.response.status)
            assertEquals("no-store", done.response.getHeader("Cache-Control"))
            assertTrue(done.response.contentAsString.contains("UPSTREAM_SERVICE_ERROR"))
            verifyNoInteractions(ctx.getBean(ValidateTradingImportSessionUseCase::class.java))
            verifyNoInteractions(ctx.getBean(GetTradingImportSessionUseCase::class.java))
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `selected retry stays behind JWT cookie and CSRF and never falls back to Core admission`() {
        val flag = "trading-review.import-retry-proxy.enabled"
        val route = "/trading-import-sessions/42/retry"
        val properties = selected().apply {
            this["trading-review.owner-query-proxy.enabled"] = "false"
            this[flag] = "true"
        }
        context(properties).use { ctx ->
            ctx.refresh()
            val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                ctx.getBean(ImportRetryProxyHeadersFilter::class.java),
                ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
            ).build()
            val csrf = Cookie("XSRF-TOKEN", "fixture-csrf")
            mvc.perform(post(route).cookie(csrf).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))

            val now = Instant.now()
            val token = JWSObject(JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), Payload(mapOf(
                "sub" to "42", "role" to "MEMBER", "iat" to now.epochSecond, "exp" to now.plusSeconds(60).epochSecond,
            ))).apply { sign(MACSigner(ByteArray(64) { 65 })) }
            val access = Cookie(AuthCookieWriter.ACCESS_COOKIE_NAME, token.serialize())
            mvc.perform(post(route).cookie(access)).andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("CSRF_VALIDATION_FAILED"))
            mvc.perform(post(route).cookie(access, csrf).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))

            // A well formed request reaches the unreachable Go origin: the failure is a public 502 and Core never admits itself.
            val sent = mvc.perform(post(route).cookie(access, csrf).header("X-XSRF-TOKEN", "fixture-csrf")
                .header("Idempotency-Key", "retry-1")).andReturn()
            val done = if (sent.request.isAsyncStarted) mvc.perform(asyncDispatch(sent)).andReturn() else sent
            assertEquals(502, done.response.status)
            assertEquals("no-store", done.response.getHeader("Cache-Control"))
            assertTrue(done.response.contentAsString.contains("UPSTREAM_SERVICE_ERROR"))
            verifyNoInteractions(ctx.getBean(RetryTradingImportSessionUseCase::class.java))
            verifyNoInteractions(ctx.getBean(GetTradingImportSessionUseCase::class.java))
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `upload switches only its public writer and remains behind JWT cookie and CSRF`() {
        val flag = "trading-review.import-artifact-upload-proxy.enabled"
        val route = "/trading-import-sessions/42/artifacts"
        val web = mapOf("refinvest.security.web-origin" to "https://web.invalid")
        context(web).use { ctx ->
            ctx.refresh()
            assertEquals(1, ctx.getBeanNamesForType(LegacyTradingImportArtifactUploadController::class.java).size)
            assertTrue(ctx.getBeanNamesForType(ImportArtifactUploadProxyController::class.java).isEmpty())
        }
        context(web + (flag to "true")).use { ctx -> assertFails { ctx.refresh() } }
        val properties = selected().apply {
            this["trading-review.owner-query-proxy.enabled"] = "false"
            this[flag] = "true"
        }
        context(properties).use { ctx ->
            ctx.refresh()
            assertSame(ctx.getBean(OwnerQueryRuntime::class.java).importArtifactUploadProxy, ctx.getBean(ProxyImportArtifactUploadUseCase::class.java))
            assertTrue(ctx.getBeanNamesForType(LegacyTradingImportArtifactUploadController::class.java).isEmpty())
            assertTrue(ctx.getBeanNamesForType(ProxyImportCreateUseCase::class.java).isEmpty())
            val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                ctx.getBean(ImportArtifactUploadProxyHeadersFilter::class.java),
                ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
            ).build()
            val csrf = Cookie("XSRF-TOKEN", "fixture-csrf")
            mvc.perform(post(route).cookie(csrf).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))

            val now = Instant.now()
            val token = JWSObject(JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), Payload(mapOf(
                "sub" to "42", "role" to "MEMBER", "iat" to now.epochSecond, "exp" to now.plusSeconds(60).epochSecond,
            ))).apply { sign(MACSigner(ByteArray(64) { 65 })) }
            val access = Cookie(AuthCookieWriter.ACCESS_COOKIE_NAME, token.serialize())
            mvc.perform(post(route).cookie(access)).andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("CSRF_VALIDATION_FAILED"))
            mvc.perform(post(route).cookie(access, csrf).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
            verifyNoInteractions(ctx.getBean(UploadTradingImportArtifactUseCase::class.java))
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `ImportSession list is selected independently and keeps browser authentication`(@TempDir directory: Path) {
        val spool = createImportSessionListTestSpool(directory)
        val flag = "trading-review.import-session-list-proxy"
        context(mapOf("refinvest.security.web-origin" to "https://web.invalid")).use { ctx ->
            ctx.refresh()
            assertEquals(1, ctx.getBeansOfType(TradingBookImportController::class.java).size)
            assertTrue(ctx.getBeansOfType(ImportSessionListProxyController::class.java).isEmpty())
        }
        val settings = selected().apply {
            this["trading-review.owner-query-proxy.enabled"] = "false"
            this["$flag.enabled"] = "true"
        }
        context(settings).use { assertFails { it.refresh() } }
        settings.putAll(mapOf("$flag.staging-directory" to spool.toString(), "$flag.staging-bytes" to "8192", "$flag.page-bytes" to "8192"))
        context(settings).use { ctx ->
            ctx.refresh()
            val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
            assertSame(runtime.importSessionListProxy, ctx.getBean(ProxyImportSessionListUseCase::class.java))
            assertTrue(ctx.getBeansOfType(TradingBookImportController::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyImportSessionGetUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyImportCreateUseCase::class.java).isEmpty())
            val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                ctx.getBean(ImportSessionListProxyHeadersFilter::class.java),
                ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
            ).build()
            mvc.perform(get("/trading-books/42/imports")).andExpect(status().isUnauthorized)
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `each LedgerRevision read is selected alone and keeps browser authentication`(@TempDir directory: Path) {
        fun environment(properties: Map<String, Any>) = org.springframework.core.env.StandardEnvironment().apply {
            propertySources.addFirst(MapPropertySource("fixture", properties))
        }
        val spool = createImportSessionListTestSpool(directory)
        val listFlag = "trading-review.ledger-revision-list-proxy"
        val staging = mapOf("$listFlag.staging-directory" to spool.toString(), "$listFlag.staging-bytes" to "8192", "$listFlag.page-bytes" to "8192")
        val paths = mapOf(LedgerRevisionProxyRoute.GET to "/ledger-revisions/3f2a9c10-5b7e-4d21-9a44-0c1d2e3f4a5b",
            LedgerRevisionProxyRoute.LIST to "/trading-books/42/ledger-revisions")
        context(selected()).use { ctx ->
            ctx.refresh()
            assertTrue(ctx.getBeansOfType(LedgerRevisionProxyHeadersFilter::class.java).isEmpty())
            for (route in LedgerRevisionProxyRoute.entries) assertTrue(ctx.getBeanNamesForType(route.controller).isEmpty(), route.name)
        }

        for (route in LedgerRevisionProxyRoute.entries) {
            val flag = "trading-review.${route.flag}.enabled"
            val list = route == LedgerRevisionProxyRoute.LIST
            val settings = selected() + mapOf("trading-review.owner-query-proxy.enabled" to "false", flag to "true") +
                if (list) staging else emptyMap()
            val variants = listOf(settings + ("trading-review.owner-query-runtime.enabled" to "false"), settings + ("server.ssl.enabled" to "false"),
                settings - "trading-review.owner-query-runtime.snapshot-file", settings + (flag to "yes"), mapOf(flag to "true")) +
                // The staging settings belong to the list, all of them or none.
                if (list) staging.keys.map { settings - it } + (settings + (flag to "false")) else listOf(settings + staging)
            for (bad in variants) assertFails(route.name) { OwnerQueryBootSettings.read(environment(bad)) }

            context(settings).use { ctx ->
                ctx.refresh()
                val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
                assertEquals(listOf(route), LedgerRevisionProxyRoute.entries.filter { ctx.getBeanNamesForType(it.controller).isNotEmpty() })
                assertEquals(if (list) emptyList() else listOf(runtime.ledgerRevisionGetProxy),
                    ctx.getBeansOfType(ProxyLedgerRevisionGetUseCase::class.java).values.toList())
                assertEquals(if (list) listOf(runtime.ledgerRevisionListProxy) else emptyList(),
                    ctx.getBeansOfType(ProxyLedgerRevisionListUseCase::class.java).values.toList())
                assertTrue(ctx.getBeansOfType(ProxyAnalysisUseCase::class.java).isEmpty())
                assertTrue(ctx.getBeansOfType(ProxyImportSessionListUseCase::class.java).isEmpty())

                val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    ctx.getBean(LedgerRevisionProxyHeadersFilter::class.java),
                    ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
                ).build()
                mvc.perform(get(paths.getValue(route))).andExpect(status().isUnauthorized)
                    .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
            }
            // Another proxy of the same kind stops the start, whether or not the read is selected.
            for (properties in listOf(selected(), settings)) context(properties).use { ctx ->
                if (list) ctx.registerBean("foreign", ProxyLedgerRevisionListUseCase::class.java, Supplier { mock(ProxyLedgerRevisionListUseCase::class.java) })
                else ctx.registerBean("foreign", ProxyLedgerRevisionGetUseCase::class.java, Supplier { mock(ProxyLedgerRevisionGetUseCase::class.java) })
                assertFails(route.name) { ctx.refresh() }
            }
        }

        // The two staged lists cannot share a directory.
        val imports = "trading-review.import-session-list-proxy"
        val shared = selected() + mapOf("$listFlag.enabled" to "true", "$imports.enabled" to "true") + staging +
            staging.mapKeys { it.key.replace(listFlag, imports) }
        context(shared).use { ctx -> assertFails { ctx.refresh() } }
        verifyNoInteractions(primary)
    }

    @Test
    fun `list only and combined Boot select independent beans and one authority chain`() {
        for (metadata in listOf(false, true)) {
            val properties = selected().apply {
                this["trading-review.owner-query-proxy.enabled"] = metadata.toString()
                this["trading-review.account-list-proxy.enabled"] = "true"
            }
            val local = Files.createTempFile(snapshot.parent, "list-runtime-", ".json")
            Files.copy(snapshot, local, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            properties["trading-review.owner-query-runtime.snapshot-file"] = local.toString()
            context(properties).use { ctx ->
                ctx.refresh()
                Files.delete(local)
                val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
                assertSame(runtime.accountListProxy, ctx.getBean(ProxyAccountListUseCase::class.java))
                assertEquals(if (metadata) 1 else 0, ctx.getBeansOfType(IssueOwnerQueryDelegationUseCase::class.java).size)
                assertEquals(if (metadata) 1 else 0, ctx.getBeansOfType(OwnerMetadataReader::class.java).size)
                assertEquals(1, ctx.getBeansOfType(MemberAuthorityController::class.java).size)
                assertEquals(1, ctx.getBeansOfType(AccountListProxyHeadersFilter::class.java).size)
                if (!metadata) assertFails { runtime.issuer.execute() }

                val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    ctx.getBean(AccountListProxyHeadersFilter::class.java), ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
                ).build()
                mvc.perform(get("/trading-accounts")).andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
                mvc.perform(post("/trading-accounts").contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden)
                mvc.perform(post(MemberAuthorityController.PATH).header("Authorization", "Bearer " + "B".repeat(43))
                    .contentType("application/json").content("{}"))
                    .andExpect(status().isBadRequest).andExpect(header().string("Cache-Control", "no-store"))
            }
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `list flag requires runtime and refuses malformed or duplicate preparation`() {
        context(mapOf("trading-review.account-list-proxy.enabled" to "true")).use { assertFails { it.refresh() } }
        context(mapOf("trading-review.account-list-proxy.enabled" to "yes")).use { assertFails { it.refresh() } }
        val selected = selected().apply { this["trading-review.account-list-proxy.enabled"] = "true" }
        context(selected, duplicateList = true).use { assertFails { it.refresh() } }
        context(mapOf("refinvest.security.web-origin" to "https://web.invalid"), duplicateList = true).use { assertFails { it.refresh() } }
        verifyNoInteractions(primary)
    }

    @Test
    fun `Book only and combined Boot publish the same runtime proxy and keep browser security`() {
        for (combined in listOf(false, true)) {
            val properties = selected().apply {
                this["trading-review.owner-query-proxy.enabled"] = combined.toString()
                this["trading-review.account-list-proxy.enabled"] = combined.toString()
                this["trading-review.book-list-proxy.enabled"] = "true"
            }
            context(properties).use { ctx ->
                ctx.refresh()
                val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
                assertSame(runtime.bookListProxy, ctx.getBean(ProxyBookListUseCase::class.java))
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(ProxyAccountListUseCase::class.java).size)
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(OwnerMetadataReader::class.java).size)
                assertEquals(1, ctx.getBeansOfType(MemberAuthorityController::class.java).size)

                val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    ctx.getBean(BookListProxyHeadersFilter::class.java), ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
                ).build()
                val path = "/trading-accounts/1/books"
                mvc.perform(get(path)).andExpect(status().isUnauthorized)
                    .andExpect(header().string("Cache-Control", "no-store"))
                mvc.perform(head(path)).andExpect(status().isUnauthorized)
                    .andExpect(header().string("Cache-Control", "no-store"))
                mvc.perform(post(path).contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden)
            }
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `Book selection requires the shared runtime and rejects duplicate proxy beans`() {
        val flag = "trading-review.book-list-proxy.enabled"
        context(mapOf(flag to "true")).use { assertFails { it.refresh() } }
        context(mapOf(flag to "yes")).use { assertFails { it.refresh() } }
        context(selected().apply { this[flag] = "true" }, duplicateBookList = true).use { assertFails { it.refresh() } }
        context(selected(), duplicateBookList = true).use { assertFails { it.refresh() } }
        verifyNoInteractions(primary)
    }

    @Test
    fun `Account create only or combined uses one authority and preserves login and CSRF`() {
        val flag = "trading-review.account-create-proxy.enabled"
        for (combined in listOf(false, true)) {
            val properties = selected().apply {
                this["trading-review.owner-query-proxy.enabled"] = combined.toString()
                this["trading-review.account-list-proxy.enabled"] = combined.toString()
                this["trading-review.book-list-proxy.enabled"] = combined.toString()
                this[flag] = "true"
            }
            context(properties).use { ctx ->
                ctx.refresh()
                val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
                assertSame(runtime.accountCreateProxy, ctx.getBean(ProxyAccountCreateUseCase::class.java))
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(ProxyBookListUseCase::class.java).size)
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(OwnerMetadataReader::class.java).size)
                assertEquals(1, ctx.getBeansOfType(MemberAuthorityController::class.java).size)
                val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    ctx.getBean(AccountCreateProxyHeadersFilter::class.java), ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
                ).build()
                mvc.perform(post("/trading-accounts").contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden).andExpect(header().string("Cache-Control", "no-store"))
                mvc.perform(post("/trading-accounts").cookie(Cookie("XSRF-TOKEN", "fixture-csrf"))
                    .header("X-XSRF-TOKEN", "fixture-csrf").contentType("application/json").content("{}"))
                    .andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
            }
        }
        context(mapOf(flag to "true")).use { assertFails { it.refresh() } }
        context(mapOf(flag to "yes")).use { assertFails { it.refresh() } }
        context(selected(), duplicateCreate = true).use { assertFails { it.refresh() } }
        context(selected().apply { this[flag] = "true" }, duplicateCreate = true).use { assertFails { it.refresh() } }
        verifyNoInteractions(primary)
    }

    @Test
    fun `Book create selects its own Boot capability and keeps browser security`() {
        val flag = "trading-review.book-create-proxy.enabled"
        val path = "/trading-accounts/1/books"
        for (combined in listOf(false, true)) {
            val properties = selected().apply {
                this["trading-review.owner-query-proxy.enabled"] = combined.toString()
                this["trading-review.book-list-proxy.enabled"] = combined.toString()
                this["trading-review.account-create-proxy.enabled"] = combined.toString()
                this[flag] = "true"
            }
            context(properties).use { ctx ->
                ctx.refresh()
                val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
                assertSame(runtime.bookCreateProxy, ctx.getBean(ProxyBookCreateUseCase::class.java))
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(ProxyBookListUseCase::class.java).size)
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(ProxyAccountCreateUseCase::class.java).size)
                assertEquals(if (combined) 1 else 0, ctx.getBeansOfType(OwnerMetadataReader::class.java).size)
                assertEquals(1, ctx.getBeansOfType(MemberAuthorityController::class.java).size)

                val mvc = MockMvcBuilders.webAppContextSetup(ctx).addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    ctx.getBean(BookCreateProxyHeadersFilter::class.java), ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java),
                ).build()
                mvc.perform(post(path).contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden).andExpect(header().string("Cache-Control", "no-store"))
                mvc.perform(post(path).cookie(Cookie("XSRF-TOKEN", "fixture-csrf"))
                    .header("X-XSRF-TOKEN", "fixture-csrf").contentType("application/json").content("{}"))
                    .andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
            }
        }

        context(mapOf(flag to "true")).use { assertFails { it.refresh() } }
        context(mapOf(flag to "yes")).use { assertFails { it.refresh() } }
        context(selected().apply { this[flag] = "true"; this["server.ssl.enabled"] = "false" }).use { assertFails { it.refresh() } }
        context(selected(), duplicateBookCreate = true).use { assertFails { it.refresh() } }
        context(selected().apply { this[flag] = "true" }, duplicateBookCreate = true).use { assertFails { it.refresh() } }
        verifyNoInteractions(primary)
    }

    @Test
    fun `default Boot configuration stays disabled without loading secrets`() {
        context(mapOf("refinvest.security.web-origin" to "https://web.invalid")).use { ctx ->
            ctx.refresh()
            assertTrue(ctx.getBeansOfType(OwnerQueryRuntime::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(CheckMemberAuthorityUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyBookListUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(BookListProxyHeadersFilter::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyAccountCreateUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(AccountCreateProxyHeadersFilter::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(ProxyBookCreateUseCase::class.java).isEmpty())
            assertTrue(ctx.getBeansOfType(BookCreateProxyHeadersFilter::class.java).isEmpty())
            assertFalse(ctx.getBean(OwnerQueryBootSettings::class.java).enabled)
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `partial conflicting insecure and duplicate configurations fail before lifecycle starts`() {
        val variants = listOf(
            selected().apply { remove("trading-review.owner-query-runtime.snapshot-file") },
            selected().apply { this["trading-review.owner-query-runtime.enabled"] = "false" },
            selected().apply { this["trading-review.owner-query-runtime.enabled"] = "yes" },
            selected().apply { this["trading-review.owner-query-proxy.enabled"] = "false" },
            selected().apply { this["server.ssl.enabled"] = "false" },
            selected().apply { this["trading-review.owner-query-runtime.drain-timeout"] = "PT0S" },
            selected().apply { this["trading-review.owner-query-runtime.snapshot-file"] = "missing-synthetic.json" },
            selected().apply { this["trading-review.owner-query-proxy.request-timeout"] = "PT4S" },
        )
        for (input in variants) context(input).use { ctx -> assertFails { ctx.refresh() } }
        context(selected(), duplicate = true).use { ctx -> assertFails { ctx.refresh() } }
        verifyNoInteractions(primary)
    }

    @Test
    fun `selected runtime registers one authority chain regardless of discovery order and preserves browser CSRF`() {
        context(selected()).use { ctx ->
            ctx.refresh()
            val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
            assertTrue(runtime.isRunning)
            assertEquals(1, ctx.getBeansOfType(MemberAuthorityController::class.java).size)
            assertEquals(1, ctx.getBeansOfType(IssueOwnerQueryDelegationUseCase::class.java).size)
            assertSame(runtime.reader, ctx.getBean(OwnerMetadataReader::class.java))
            assertEquals("OwnerQueryBootSettings(redacted)", ctx.getBean(OwnerQueryBootSettings::class.java).toString())
            val mvc = MockMvcBuilders.webAppContextSetup(ctx)
                .addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(ctx.getBean("springSecurityFilterChain", jakarta.servlet.Filter::class.java)).build()
            mvc.perform(post(MemberAuthorityController.PATH).contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized).andExpect(header().string("Cache-Control", "no-store"))
            mvc.perform(post(MemberAuthorityController.PATH).header("Authorization", "Bearer " + "B".repeat(43)).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest)
            mvc.perform(get("/trading-accounts/1")).andExpect(status().isUnauthorized)
            mvc.perform(post("/trading-accounts").contentType("application/json").content("{}"))
                .andExpect(status().isForbidden)
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `missing authority adapter closes an already prepared runtime on refresh failure`() {
        val observed = AtomicReference<OwnerQueryRuntime>()
        context(selected(), adapters = false, observed = observed).use { ctx -> assertFails { ctx.refresh() } }
        assertNotNull(observed.get())
        assertEquals(true, observed.get().shutdownComplete)
        verifyNoInteractions(primary)
    }

    @Test
    fun `settings and prepared inputs remain fixed after refresh`() {
        val local = Files.createTempFile(snapshot.parent, "prepared-runtime-", ".json")
        Files.copy(snapshot, local, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        context(selected().apply { this["trading-review.owner-query-runtime.snapshot-file"] = local.toString() }).use { ctx ->
            ctx.refresh()
            Files.delete(local)
            ctx.environment.propertySources.replace("selected", MapPropertySource("selected", selected().apply {
                this["trading-review.owner-query-runtime.snapshot-file"] = "missing-after-refresh.json"
                this["trading-review.owner-query-runtime.enabled"] = "false"
            }))
            val runtime = ctx.getBean(OwnerQueryRuntime::class.java)
            assertTrue(runtime.issuer.execute().compactToken.isNotEmpty())
            assertTrue(runtime.authorityCaller.accepts("B".repeat(43)))
            assertTrue(ctx.getBean(OwnerQueryBootSettings::class.java).enabled)
        }
        verifyNoInteractions(primary)
    }
}

internal fun createImportSessionListTestSpool(directory: Path): Path {
    val spool = directory.resolve("spool")
    if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
        return Files.createDirectory(spool, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
    }
    Files.createDirectory(spool)
    val acl = Files.getFileAttributeView(spool, AclFileAttributeView::class.java)
    acl.acl = listOf(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.owner)
        .setFlags(AclEntryFlag.FILE_INHERIT).setPermissions(java.util.EnumSet.allOf(AclEntryPermission::class.java)).build())
    return spool
}
