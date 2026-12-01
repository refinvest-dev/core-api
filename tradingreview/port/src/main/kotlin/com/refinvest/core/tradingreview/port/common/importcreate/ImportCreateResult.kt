package com.refinvest.core.tradingreview.port.common.importcreate

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface ImportCreateResult {
    // The adapter has validated the entire bounded JSON response and its public status.
    class Relay(val status: Int, val body: ByteArray) : ImportCreateResult
    class Failure(val kind: OwnerMetadataFailure) : ImportCreateResult
}
