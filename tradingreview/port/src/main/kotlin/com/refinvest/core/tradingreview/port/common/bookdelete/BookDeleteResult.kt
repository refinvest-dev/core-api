package com.refinvest.core.tradingreview.port.common.bookdelete

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure

sealed interface BookDeleteResult {
    class Relay(val status: Int, val body: ByteArray) : BookDeleteResult
    class Failure(val kind: OwnerMetadataFailure) : BookDeleteResult
}
