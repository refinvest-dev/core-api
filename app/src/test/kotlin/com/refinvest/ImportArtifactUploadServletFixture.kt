package com.refinvest

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportArtifactUploadProxyController
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.file.Path
import java.util.function.Supplier
import org.apache.catalina.startup.Tomcat
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader
import org.springframework.core.env.MapPropertySource
import org.springframework.web.context.support.GenericWebApplicationContext
import org.springframework.web.servlet.DispatcherServlet

internal fun withImportArtifactUploadServlet(directory: Path, useCase: ProxyImportArtifactUploadUseCase, verify: (URI) -> Unit) {
    val tomcat = Tomcat().apply {
        setBaseDir(directory.toString())
        setPort(0)
        connector.setProperty("address", "127.0.0.1")
    }
    val web = GenericWebApplicationContext()
    web.environment.propertySources.addFirst(MapPropertySource("fixture", mapOf("trading-review.import-artifact-upload-proxy.enabled" to "true")))
    web.registerBean(ProxyImportArtifactUploadUseCase::class.java, Supplier { useCase })
    AnnotatedBeanDefinitionReader(web).register(ImportSessionListServletTest.Mvc::class.java, ImportArtifactUploadProxyController::class.java)
    try {
        val context = tomcat.addContext("", directory.toString())
        Tomcat.addServlet(context, "mvc", DispatcherServlet(web)).apply {
            isAsyncSupported = true
            loadOnStartup = 1
        }
        context.addServletMappingDecoded("/", "mvc")
        tomcat.start()
        verify(URI("http://127.0.0.1:${tomcat.connector.localPort}"))
    } finally {
        tomcat.stop()
        tomcat.destroy()
        web.close()
    }
}

internal fun uploadTestSocket(origin: URI, length: Int, media: String, traceParent: String, resetOnClose: Boolean = false) = Socket().apply {
    soTimeout = 8000
    if (resetOnClose) setSoLinger(true, 0)
    connect(InetSocketAddress(origin.host, origin.port), 3000)
    val headers = listOf(
        "POST /trading-import-sessions/42/artifacts HTTP/1.1",
        "Host: ${origin.authority}",
        "Connection: close",
        "Content-Length: $length",
        "Content-Type: $media",
        "Idempotency-Key: upload-original",
        "traceparent: $traceParent",
        "Authorization: Bearer browser-credential",
        "X-RefInvest-User-Delegation: browser-delegation",
        "X-Owner-ID: 43",
        "baggage: secret=value",
    )
    getOutputStream().write(headers.joinToString("\r\n", postfix = "\r\n\r\n").encodeToByteArray())
}
