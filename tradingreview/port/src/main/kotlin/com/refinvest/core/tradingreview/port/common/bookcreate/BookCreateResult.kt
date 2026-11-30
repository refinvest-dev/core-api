package com.refinvest.core.tradingreview.port.common.bookcreate

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface BookCreateResult {
    // The adapter has validated the entire bounded JSON response and its public status.
    class Relay(val status: Int, val body: ByteArray) : BookCreateResult
    class Failure(val kind: OwnerMetadataFailure) : BookCreateResult
}
