package com.appwork.mandisamiti.domain.repository

import com.appwork.mandisamiti.domain.sixr.CropCache
import com.appwork.mandisamiti.domain.sixr.Form6Draft
import com.appwork.mandisamiti.domain.sixr.SixRRecord
import kotlinx.coroutines.flow.Flow

interface SixRRepository {
    fun stream(shopId: String): Flow<List<SixRRecord>>
    suspend fun byId(id: String): SixRRecord?
    suspend fun saveDraft(shopId: String, draft: Form6Draft): SixRRecord
    suspend fun markSent(id: String, mandiFeePaisa: Long, cessPaisa: Long)
    suspend fun markIssued(id: String, serial: String)
    suspend fun returnToDraft(id: String)
    suspend fun isDryRun(): Boolean
    suspend fun setDryRun(on: Boolean)
    suspend fun emandiUsername(): String?
    suspend fun setEmandiUsername(username: String)
    fun observeRequiredSixREntryIds(): Flow<Set<String>>
    suspend fun setSixRRequired(entryId: String, required: Boolean)
    suspend fun cropCache(cropCode: String): CropCache?
    suspend fun saveCropCache(cropCode: String, cache: CropCache)
    suspend fun cachedFieldMap(): String?
    suspend fun saveFieldMap(json: String)
}
