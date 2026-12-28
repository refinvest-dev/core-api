package com.refinvest.core.tradingreview.port.common.ownerquery

import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean

/** A relay whose body is staged outside memory. The caller sends it to its own sink once. */
class StagedRelayCall(
    val timeout: Duration,
    private val relay: (StagedRelaySink) -> OwnerMetadataFailure?,
    private val cancelRelay: () -> Unit,
) {
    private val claimed = AtomicBoolean()
    private val finished = CompletableFuture<Unit>()
    val completion = finished.minimalCompletionStage()

    /** On an active call, completion follows the relay's file and transport cleanup. */
    fun send(sink: StagedRelaySink): OwnerMetadataFailure? {
        if (!claimed.compareAndSet(false, true)) throw CancellationException("Staged relay call already claimed")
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
        fun failed(failure: OwnerMetadataFailure) = StagedRelayCall(Duration.ofMillis(1), { failure }, {})
    }
}
