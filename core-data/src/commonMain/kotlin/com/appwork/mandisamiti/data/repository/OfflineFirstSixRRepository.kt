package com.appwork.mandisamiti.data.repository

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.appwork.mandisamiti.database.AppDatabase
import com.appwork.mandisamiti.database.SixREntity
import com.appwork.mandisamiti.domain.repository.SixRRepository
import com.appwork.mandisamiti.domain.sixr.CropCache
import com.appwork.mandisamiti.domain.sixr.Form6Draft
import com.appwork.mandisamiti.domain.sixr.SixRRecord
import com.appwork.mandisamiti.domain.sixr.SixRStatus
import com.appwork.mandisamiti.domain.sixr.sixRId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class OfflineFirstSixRRepository(
    private val database: AppDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : SixRRepository {
    private val q get() = database.appDatabaseQueries
    private val json = Json { ignoreUnknownKeys = true }

    override fun stream(shopId: String): Flow<List<SixRRecord>> =
        q.getSixRByShop(shopId).asFlow().mapToList(ioDispatcher).map { rows -> rows.map { it.toDomain() } }

    override suspend fun byId(id: String): SixRRecord? = withContext(ioDispatcher) {
        q.getSixRById(id).executeAsOneOrNull()?.toDomain()
    }

    override suspend fun saveDraft(shopId: String, draft: Form6Draft): SixRRecord = withContext(ioDispatcher) {
        database.transactionWithResult {
            val id = sixRId(draft.buyEntryId, draft.lotId)
            val old = q.getSixRById(id).executeAsOneOrNull()?.toDomain()
            // A sent or issued 6R is never overwritten by a draft.
            if (old != null && old.status != SixRStatus.DRAFT && !old.isDeleted) return@transactionWithResult old
            val now = clock()
            val record = SixRRecord(
                id = id, shopId = shopId, buyEntryId = draft.buyEntryId, lotId = draft.lotId,
                farmerId = draft.farmerId, tradeMandi = draft.tradeMandi, sellerDetails = draft.sellerDetails,
                sellerMobile = draft.sellerMobile, district = draft.district, cropName = draft.cropName,
                cropCode = draft.cropCode, varietyCode = draft.varietyCode, varietyName = draft.varietyName,
                gradeCode = draft.gradeCode, weightGrams = draft.weightGrams,
                ratePaisaPerQuintal = draft.ratePaisaPerQuintal,
                createdAt = old?.createdAt ?: now, updatedAt = now, revision = (old?.revision ?: 0L) + 1,
            )
            q.upsertSixR(record.toEntity())
            record
        }
    }

    private suspend fun change(id: String, allowed: Set<SixRStatus>, edit: (SixRRecord, Long) -> SixRRecord) {
        withContext(ioDispatcher) {
            database.transaction {
                val old = q.getSixRById(id).executeAsOneOrNull()?.toDomain() ?: error("6R row missing")
                check(old.status in allowed) { "6R is ${old.status}" }
                val now = clock()
                q.upsertSixR(edit(old, now).copy(updatedAt = now, revision = old.revision + 1).toEntity())
            }
        }
    }

    override suspend fun markSent(id: String, mandiFeePaisa: Long, cessPaisa: Long) =
        change(id, setOf(SixRStatus.DRAFT)) { r, now ->
            r.copy(status = SixRStatus.SENT, sentAt = now, mandiFeePaisa = mandiFeePaisa, cessPaisa = cessPaisa)
        }

    override suspend fun markIssued(id: String, serial: String) =
        // ISSUED is allowed because a sync pull can issue the row while this phone is still filing it.
        change(id, setOf(SixRStatus.SENT, SixRStatus.ISSUED)) { r, now ->
            if (r.status == SixRStatus.SENT) r.copy(status = SixRStatus.ISSUED, serialNumber = serial, issuedAt = now)
            else r.copy(otherSerials = (r.otherSerials + serial).distinct() - r.serialNumber.orEmpty())
        }

    override suspend fun returnToDraft(id: String) =
        change(id, setOf(SixRStatus.SENT)) { r, _ -> r.copy(status = SixRStatus.DRAFT, sentAt = null) }

    private suspend fun get(key: String): String? = withContext(ioDispatcher) { q.getSixRLocal(key).executeAsOneOrNull() }
    private suspend fun put(key: String, value: String) { withContext(ioDispatcher) { q.putSixRLocal(key, value) } }

    override suspend fun isDryRun(): Boolean = get("dryRun") != "false"
    override suspend fun setDryRun(on: Boolean) = put("dryRun", on.toString())
    override suspend fun emandiUsername(): String? = get(KEY_EMANDI_USERNAME)?.trim()?.ifBlank { null }
    override suspend fun setEmandiUsername(username: String) = put(KEY_EMANDI_USERNAME, username.trim())
    override fun observeRequiredSixREntryIds(): Flow<Set<String>> =
        q.getSixRLocal(KEY_NEEDS_6R_IDS)
            .asFlow()
            .mapToOneOrNull(ioDispatcher)
            .map(::parseRequiredIds)

    override suspend fun setSixRRequired(entryId: String, required: Boolean) {
        val clean = entryId.trim()
        if (clean.isEmpty()) return
        withContext(ioDispatcher) {
            database.transaction {
                val current = parseRequiredIds(q.getSixRLocal(KEY_NEEDS_6R_IDS).executeAsOneOrNull())
                val updated = if (required) current + clean else current - clean
                q.putSixRLocal(KEY_NEEDS_6R_IDS, updated.joinToString("\n"))
            }
        }
    }

    private fun parseRequiredIds(raw: String?): Set<String> =
        raw.orEmpty()
            .split('\n')
            .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
            .toSet()

    override suspend fun cropCache(cropCode: String): CropCache? =
        get("crop:$cropCode")?.let { runCatching { json.decodeFromString<CropCache>(it) }.getOrNull() }
    override suspend fun saveCropCache(cropCode: String, cache: CropCache) = put("crop:$cropCode", json.encodeToString(cache))
    override suspend fun cachedFieldMap(): String? = get("fieldMap")
    override suspend fun saveFieldMap(json: String) = put("fieldMap", json)

    private companion object {
        const val KEY_EMANDI_USERNAME = "emandiUsername"
        const val KEY_NEEDS_6R_IDS = "needs_6r_ids"
    }
}

private fun SixREntity.toDomain() = SixRRecord(
    id, shop_id, buy_entry_id, lot_id, farmer_id,
    SixRStatus.entries.firstOrNull { it.name == status } ?: SixRStatus.SENT, // unknown status is never refiled
    trade_mandi, seller_details, seller_mobile, district, crop_name, crop_code, variety_code, variety_name,
    grade_code, weight_grams, rate_paisa_per_quintal, mandi_fee_paisa, cess_paisa, serial_number, sent_at,
    issued_at, created_at, updated_at, revision, is_deleted != 0L,
    other_serials.split(',').filter { it.isNotBlank() },
)

private fun SixRRecord.toEntity() = SixREntity(
    id = id, shop_id = shopId, buy_entry_id = buyEntryId, lot_id = lotId, farmer_id = farmerId,
    status = status.name, trade_mandi = tradeMandi, seller_details = sellerDetails, seller_mobile = sellerMobile,
    district = district, crop_name = cropName, crop_code = cropCode, variety_code = varietyCode,
    variety_name = varietyName, grade_code = gradeCode, weight_grams = weightGrams,
    rate_paisa_per_quintal = ratePaisaPerQuintal, mandi_fee_paisa = mandiFeePaisa, cess_paisa = cessPaisa,
    serial_number = serialNumber, sent_at = sentAt, issued_at = issuedAt, created_at = createdAt,
    updated_at = updatedAt, revision = revision, is_deleted = if (isDeleted) 1L else 0L, sync_status = 0L,
    other_serials = otherSerials.joinToString(","),
)
