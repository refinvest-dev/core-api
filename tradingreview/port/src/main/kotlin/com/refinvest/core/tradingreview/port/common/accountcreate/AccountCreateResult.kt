package com.refinvest.core.tradingreview.port.common.accountcreate

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface AccountCreateResult {
    // The adapter has validated the entire bounded JSON response and its public status.
    class Relay(val status: Int, val body: ByteArray) : AccountCreateResult
    class Failure(val kind: OwnerMetadataFailure) : AccountCreateResult
}
