package com.refinvest.core.tradingreview.port.common.deletion

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface SubtreeDeleteResult {
    class Relay(val status: Int, val body: ByteArray) : SubtreeDeleteResult
    class Failure(val kind: OwnerMetadataFailure) : SubtreeDeleteResult
}
