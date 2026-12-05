package com.refinvest.core.tradingreview.port.common.importsession

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface ImportSessionRelayResult {
    // The adapter has validated the entire bounded JSON response and its public status.
    class Relay(val status: Int, val body: ByteArray) : ImportSessionRelayResult
    class Failure(val kind: OwnerMetadataFailure) : ImportSessionRelayResult
    data object UploadTooLarge : ImportSessionRelayResult
}
