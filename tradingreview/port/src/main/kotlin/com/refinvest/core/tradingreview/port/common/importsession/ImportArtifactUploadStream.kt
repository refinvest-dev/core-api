package com.refinvest.core.tradingreview.port.common.importsession

import java.io.IOException

// Shared by the servlet source and the outbound relay. Part-level validation belongs to Go.
object ImportArtifactUploadStream {
    const val MAX_BYTES = 50 * 1024 * 1024 + 64 * 1024L

    class InvalidBody : IOException("Invalid upload body")
    class TooLarge : IOException("Upload body exceeds its limit")
}
