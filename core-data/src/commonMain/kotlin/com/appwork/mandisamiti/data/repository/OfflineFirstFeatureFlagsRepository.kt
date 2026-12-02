package com.appwork.mandisamiti.data.repository

import com.appwork.mandisamiti.data.sync.remote.MandiSyncApiClient
import com.appwork.mandisamiti.database.AppDatabase
import com.appwork.mandisamiti.domain.model.FeatureFlags
import com.appwork.mandisamiti.domain.repository.FeatureFlagsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class OfflineFirstFeatureFlagsRepository(
    private val database: AppDatabase,
    private val apiClient: MandiSyncApiClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : FeatureFlagsRepository {
    private val queries = database.appDatabaseQueries

    private val _featureFlags = MutableStateFlow(loadFromDb())
    override val featureFlags: StateFlow<FeatureFlags> = _featureFlags.asStateFlow()

    override suspend fun refreshFeatureFlags(): Result<FeatureFlags> =
        apiClient.getFeatureFlags().map { dto ->
            val updated = FeatureFlags(emandi6r9rEnabled = dto.emandi6r9rEnabled)
            withContext(ioDispatcher) {
                queries.setSyncMetadataLong(
                    KEY_EMANDI_6R_9R_ENABLED,
                    if (updated.emandi6r9rEnabled) 1L else 0L,
                )
            }
            _featureFlags.value = updated
            updated
        }

    private fun loadFromDb(): FeatureFlags {
        val stored = queries.getSyncMetadataLong(KEY_EMANDI_6R_9R_ENABLED).executeAsOneOrNull()
        return FeatureFlags(
            emandi6r9rEnabled = stored == 1L,
        )
    }

    companion object {
        const val KEY_EMANDI_6R_9R_ENABLED = "feature_flag_emandi_6r_9r_enabled"
    }
}
