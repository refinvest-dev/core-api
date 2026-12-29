package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.TRACE

// A retry answers with the same current Session as a validation (ADR-110); only its errors differ.
internal object ImportRetryFixtures {
    const val UNKNOWN_MESSAGE = "ImportSession 재시도 접수 결과를 확인할 수 없습니다. 같은 키로 다시 시도해 주세요."
    const val REUPLOAD_MESSAGE = "원본을 다시 업로드해 주세요."
    const val DELETED_MESSAGE = "삭제된 자료입니다."

    fun gone(
        code: String,
        action: String = if (code == "RESOURCE_DELETED") "NONE" else "REUPLOAD_REQUIRED",
        message: String = if (code == "RESOURCE_DELETED") DELETED_MESSAGE else REUPLOAD_MESSAGE,
        occurredAt: String = "2026-12-29T01:02:03.123456789Z",
        retryable: Boolean = false,
    ) = """{"code":"$code","message":"$message","traceId":"$TRACE","retryable":$retryable,"userAction":"$action","occurredAt":"$occurredAt"}"""
}
