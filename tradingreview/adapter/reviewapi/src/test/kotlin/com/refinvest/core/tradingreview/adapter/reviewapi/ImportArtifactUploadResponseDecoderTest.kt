package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class ImportArtifactUploadResponseDecoderTest {
    private val decoder = ImportArtifactUploadResponseDecoder()
    private val trace = "d".repeat(32)
    private val time = "2026-12-01T10:11:12Z"

    @Test
    fun `preserves creation and replay bytes while verifying the Session and public DTO`() {
        val artifact = """{ "id":"41","importSessionId":"21","role":"POSITION_HISTORY","filename":null,"contentType":"text/csv",
            "byteSize":100,"sha256":"${"a".repeat(64)}","dialectCandidate":"AUTO","detectedDialect":null,"schemaFingerprint":null,
            "uploadStatus":"UPLOADED","retentionStatus":"DELETED","rawReparseAvailable":false,"coverage":null,
            "rawExpiresAt":"$time","uploadedAt":"$time","deletedAt":"$time" }"""
        for (status in listOf(200, 201)) {
            val input = artifact.encodeToByteArray()
            val result = assertInstanceOf(ImportSessionRelayResult.Relay::class.java, decoder.decode(status, input, trace, 21) { false })
            assertEquals(status, result.status)
            assertArrayEquals(input, result.body)
            rejected(status, input, session = 22)
            rejected(status, (artifact.dropLast(1) + ""","objectKey":"secret"}""").encodeToByteArray())
            rejected(status, (artifact.dropLast(1) + ""","id":"42"}""").encodeToByteArray())
        }
    }

    @Test
    fun `preserves Member denials and unknown commits and rejects internal authorization codes`() {
        val unknown = problem("UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN", true,
            "Artifact 업로드 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.")
        for ((status, input) in listOf(503 to unknown, 403 to problem("MEMBER_ACCESS_DENIED"), 413 to problem("FILE_TOO_LARGE"))) {
            val result = assertInstanceOf(ImportSessionRelayResult.Relay::class.java, decoder.decode(status, input, trace, 21) { false })
            assertArrayEquals(input, result.body)
        }
        rejected(503, unknown, expectedTrace = "e".repeat(32))
        rejected(503, problem("UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN", true))
        rejected(403, problem("CALLER_NOT_ALLOWED"))
        rejected(401, problem("USER_DELEGATION_INVALID"))
    }

    private fun rejected(status: Int, input: ByteArray, session: Long = 21, expectedTrace: String = trace) {
        val result = assertInstanceOf(
            ImportSessionRelayResult.Failure::class.java,
            decoder.decode(status, input, expectedTrace, session) { false },
        )
        assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, result.kind)
    }

    private fun problem(code: String, retryable: Boolean = false, message: String = "요청을 처리할 수 없습니다.") =
        """{ "code":"$code","message":"$message","traceId":"$trace","retryable":$retryable }""".encodeToByteArray()
}
