package com.refinvest.core.tradingreview.port.common.ledgerrevision

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface LedgerRevisionRelayResult {
    // The adapter has validated the entire bounded JSON response and its public status.
    class Relay(val status: Int, val body: ByteArray) : LedgerRevisionRelayResult
    class Failure(val kind: OwnerMetadataFailure) : LedgerRevisionRelayResult
}
