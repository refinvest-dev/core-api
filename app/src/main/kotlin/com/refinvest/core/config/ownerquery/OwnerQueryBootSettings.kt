package com.refinvest.core.config.ownerquery

import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisProxyRoute
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import org.springframework.core.env.Environment
import java.nio.file.Path
import java.time.Duration

class OwnerQueryBootSettings private constructor(
    val enabled: Boolean,
    val metadataEnabled: Boolean,
    val accountListEnabled: Boolean,
    val bookListEnabled: Boolean,
    val accountCreateEnabled: Boolean,
    val bookCreateEnabled: Boolean,
    val bookDeleteEnabled: Boolean,
    val accountDeleteEnabled: Boolean,
    val importArtifactDeleteEnabled: Boolean,
    val importSessionDeleteEnabled: Boolean,
    val importCreateEnabled: Boolean,
    val importArtifactUploadEnabled: Boolean,
    val importValidateEnabled: Boolean,
    val importSessionGetEnabled: Boolean,
    val importSessionListStaging: ImportSessionListStaging?,
    val analysisOperations: Set<AnalysisOperation>,
    val snapshotFile: Path?,
    val preparationTimeout: Duration?,
    val drainTimeout: Duration?,
) {
    override fun toString() = "OwnerQueryBootSettings(redacted)"

    companion object {
        fun read(environment: Environment): OwnerQueryBootSettings {
            try {
                fun value(name: String) = environment.getProperty("trading-review.owner-query-runtime.$name")
                val rawEnabled = value("enabled") ?: "false"
                require(rawEnabled.lowercase() in setOf("true", "false"))
                val enabled = rawEnabled.equals("true", true)
                fun selected(name: String): Boolean {
                    val raw = environment.getProperty("trading-review.$name.enabled") ?: "false"
                    require(raw.lowercase() in setOf("true", "false"))
                    return raw.equals("true", true)
                }
                val metadata = selected("owner-query-proxy")
                val accountList = selected("account-list-proxy")
                val bookList = selected("book-list-proxy")
                val accountCreate = selected("account-create-proxy")
                val bookCreate = selected("book-create-proxy")
                val bookDelete = selected("book-delete-proxy")
                val accountDelete = selected("account-delete-proxy")
                val importArtifactDelete = selected("import-artifact-delete-proxy")
                val importSessionDelete = selected("import-session-delete-proxy")
                val importCreate = selected("import-create-proxy")
                val importArtifactUpload = selected("import-artifact-upload-proxy")
                val importValidate = selected("import-validate-proxy")
                val importSessionGet = selected("import-session-get-proxy")
                val importSessionList = selected("import-session-list-proxy")
                val analysis = AnalysisProxyRoute.entries.filter { selected(it.flag) }.map { it.operation }.toSet()
                fun stagingValue(name: String) = environment.getProperty("trading-review.import-session-list-proxy.$name")
                val stagingDirectory = stagingValue("staging-directory")
                val stagingBytes = stagingValue("staging-bytes")
                val pageBytes = stagingValue("page-bytes")
                val staging = if (importSessionList) {
                    ImportSessionListStaging(Path.of(requireNotNull(stagingDirectory)), requireNotNull(stagingBytes).toLong(),
                        requireNotNull(pageBytes).toInt())
                } else {
                    require(stagingDirectory == null && stagingBytes == null && pageBytes == null)
                    null
                }
                val file = value("snapshot-file")?.takeIf { it.isNotEmpty() }
                val preparation = value("preparation-timeout")?.takeIf { it.isNotEmpty() }
                val drain = value("drain-timeout")?.takeIf { it.isNotEmpty() }
                if (!enabled) {
                    require(file == null && preparation == null && drain == null && !accountList && !bookList && !accountCreate &&
                        !bookCreate && !bookDelete && !accountDelete && !importArtifactDelete && !importSessionDelete && !importCreate && !importSessionGet && !importSessionList && !importArtifactUpload && !importValidate &&
                        analysis.isEmpty())
                    return OwnerQueryBootSettings(false, metadata, false, false, false, false, false, false, false, false, false, false, false, false, null, emptySet(), null, null, null)
                }
                require(metadata || accountList || bookList || accountCreate || bookCreate || bookDelete || accountDelete || importArtifactDelete || importSessionDelete || importCreate || importSessionGet ||
                    importSessionList || importArtifactUpload || importValidate || analysis.isNotEmpty())
                require(environment.getProperty("server.ssl.enabled").equals("true", true))
                // Go is the single writer for a selected deletion; the Core deletion Worker must be off.
                // Validate is deliberately not in this rule: no Worker setting is required or changed for it (undetermined, see
                // engineering/IMPORT_VALIDATE_RELAY.md). Only the runtime, TLS and the protected snapshot gate its selection.
                if (bookDelete || accountDelete || importArtifactDelete || importSessionDelete) require(environment.getProperty("refinvest.trading-review.deletion-enabled").equals("false", true))
                fun duration(raw: String?): Duration = Duration.parse(requireNotNull(raw)).also {
                    require(it > Duration.ZERO && it <= Duration.ofSeconds(60))
                }
                return OwnerQueryBootSettings(true, metadata, accountList, bookList, accountCreate, bookCreate, bookDelete, accountDelete, importArtifactDelete, importSessionDelete, importCreate, importArtifactUpload,
                    importValidate, importSessionGet, staging, analysis, Path.of(requireNotNull(file)), duration(preparation), duration(drain))
            } catch (_: Exception) {
                throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.INPUT)
            }
        }
    }
}
