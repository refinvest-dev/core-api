package com.refinvest.core.tradingreview.port.common.importsession

// The inbound body producer and outbound relay share these terminal stream outcomes.
sealed class ImportArtifactUploadReadFailure(message: String) : RuntimeException(message) {
    class InvalidBody : ImportArtifactUploadReadFailure("Invalid upload body")
    class TooLarge : ImportArtifactUploadReadFailure("Upload body exceeds its limit")
}
