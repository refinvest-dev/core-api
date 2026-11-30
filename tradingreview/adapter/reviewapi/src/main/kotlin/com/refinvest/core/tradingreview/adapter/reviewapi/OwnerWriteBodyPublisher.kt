package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.ByteArrayInputStream
import java.net.http.HttpRequest.BodyPublisher
import java.net.http.HttpRequest.BodyPublishers
import java.util.concurrent.atomic.AtomicBoolean

// A transport retry can subscribe only once to the command payload.
internal fun singleUseOwnerWriteBody(body: ByteArray): BodyPublisher {
    val subscribed = AtomicBoolean()
    return BodyPublishers.ofInputStream {
        if (subscribed.compareAndSet(false, true)) ByteArrayInputStream(body) else null
    }
}
