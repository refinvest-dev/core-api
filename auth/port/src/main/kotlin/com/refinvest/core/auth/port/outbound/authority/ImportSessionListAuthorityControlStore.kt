package com.refinvest.core.auth.port.outbound.authority

interface ImportSessionListAuthorityControlStore {
    fun setImportSessionListAllowed(callerId: String, expectedRevision: Long, allowed: Boolean): Boolean
}
