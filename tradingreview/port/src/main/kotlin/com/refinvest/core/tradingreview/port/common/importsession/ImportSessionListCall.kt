package com.refinvest.core.tradingreview.port.common.importsession

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

class ImportSessionListCall(
    val timeout: Duration,
    private val relay: (ImportSessionListSink) -> OwnerMetadataFailure?,
    private val cancelRelay: () -> Unit,
) {
    private val claimed = AtomicBoolean()
    private val finished = CompletableFuture<Unit>()
    val completion = finished.minimalCompletionStage()

    /** On an active call, completion follows the relay's file and transport cleanup. */
    fun send(sink: ImportSessionListSink): OwnerMetadataFailure? {
        if (!claimed.compareAndSet(false, true)) throw CancellationException("ImportSession list call already claimed")
        try {
            return relay(sink)
        } finally {
            finished.complete(Unit)
        }
    }

    fun cancel() {
        val beforeStart = claimed.compareAndSet(false, true)
        try {
            cancelRelay()
        } finally {
            if (beforeStart) finished.complete(Unit)
        }
    }

    companion object {
        fun failed(failure: OwnerMetadataFailure) = ImportSessionListCall(Duration.ofMillis(1), { failure }, {})
    }
}
