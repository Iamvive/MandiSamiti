package com.appwork.mandisamiti.data.repository

import com.appwork.mandisamiti.data.sync.remote.MandiSyncApiClient
import com.appwork.mandisamiti.domain.repository.SixRRepository
import com.appwork.mandisamiti.domain.sixr.FieldMap

class FieldMapRepository(
    private val client: MandiSyncApiClient,
    private val local: SixRRepository,
) {
    /** Fresh copy, else the last good copy, else the bundled one. Every copy passes FieldMap.parse. */
    suspend fun current(): FieldMap {
        val fresh = client.getFieldMap().getOrNull()
        if (fresh != null) {
            FieldMap.parse(fresh)?.let { local.saveFieldMap(fresh); return it }
            return FieldMap.bundled() // unknown schema or unsafe content: do not trust older server copies
        }
        return local.cachedFieldMap()?.let { FieldMap.parse(it) } ?: FieldMap.bundled()
    }
}
