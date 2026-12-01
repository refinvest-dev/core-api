package com.refinvest.core.auth.port.outbound.authority

// Technical capability: the caller owns authorization/audit and the actual primary write transaction.
interface ImportSessionGetAuthorityControlStore {
    fun setImportSessionGetAllowed(callerId: String, expectedRevision: Long, allowed: Boolean): Boolean
}
