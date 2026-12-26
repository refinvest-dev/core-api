package com.refinvest.core.tradingreview.port.common.analysis

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface AnalysisRelayResult {
    // The adapter has validated the entire bounded JSON response and its public status.
    class Relay(val status: Int, val body: ByteArray) : AnalysisRelayResult
    class Failure(val kind: OwnerMetadataFailure) : AnalysisRelayResult
}
