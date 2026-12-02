package com.appwork.mandisamiti.data.repository

import app.cash.turbine.test
import com.appwork.mandisamiti.data.analytics.AnalyticsEventsPushRequestDto
import com.appwork.mandisamiti.data.analytics.AnalyticsEventsPushResponseDto
import com.appwork.mandisamiti.data.sync.model.FeatureFlagsDto
import com.appwork.mandisamiti.data.sync.model.SyncPullResponseDto
import com.appwork.mandisamiti.data.sync.model.SyncPushRequestDto
import com.appwork.mandisamiti.data.sync.model.SyncPushResponseDto
import com.appwork.mandisamiti.data.sync.remote.MandiSyncApiClient
import com.appwork.mandisamiti.database.DriverFactory
import com.appwork.mandisamiti.database.createDatabase
import com.appwork.mandisamiti.domain.model.FeatureFlags
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeatureFlagsRepositoryTest {

    private class FakeFeatureFlagsApiClient(
        var nextResult: Result<FeatureFlagsDto> = Result.failure(RuntimeException("offline")),
    ) : MandiSyncApiClient {
        override suspend fun pushSync(request: SyncPushRequestDto): Result<SyncPushResponseDto> =
            error("unused")

        override suspend fun pullSync(afterSeq: Long, limit: Int): Result<SyncPullResponseDto> =
            error("unused")

        override suspend fun pushEvents(request: AnalyticsEventsPushRequestDto): Result<AnalyticsEventsPushResponseDto> =
            error("unused")

        override suspend fun getFeatureFlags(): Result<FeatureFlagsDto> = nextResult
    }

    @Test
    fun coldStartDefaultsToFalseAndRefreshUpdatesAndPersists() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val database = createDatabase(DriverFactory())
        val api = FakeFeatureFlagsApiClient()
        val repo = OfflineFirstFeatureFlagsRepository(database, api, dispatcher)

        // Never fetched -> false
        assertFalse(repo.featureFlags.value.emandi6r9rEnabled)

        repo.featureFlags.test {
            assertEquals(FeatureFlags(emandi6r9rEnabled = false), awaitItem())

            // Network failure on cold start keeps false
            val offlineRes = repo.refreshFeatureFlags()
            assertTrue(offlineRes.isFailure)
            expectNoEvents()
            assertFalse(repo.featureFlags.value.emandi6r9rEnabled)

            // Backend enables 6R/9R
            api.nextResult = Result.success(FeatureFlagsDto(emandi6r9rEnabled = true))
            val enabledRes = repo.refreshFeatureFlags()
            assertTrue(enabledRes.isSuccess)
            assertEquals(FeatureFlags(emandi6r9rEnabled = true), awaitItem())

            // Fresh instance sees persisted true from SQLite
            val repoFromCache = OfflineFirstFeatureFlagsRepository(database, api, dispatcher)
            assertTrue(repoFromCache.featureFlags.value.emandi6r9rEnabled)

            // Subsequent network failure preserves cached true
            api.nextResult = Result.failure(RuntimeException("timeout"))
            val cachedFailRes = repo.refreshFeatureFlags()
            assertTrue(cachedFailRes.isFailure)
            expectNoEvents()
            assertTrue(repo.featureFlags.value.emandi6r9rEnabled)

            // Backend disables 6R/9R
            api.nextResult = Result.success(FeatureFlagsDto(emandi6r9rEnabled = false))
            val disabledRes = repo.refreshFeatureFlags()
            assertTrue(disabledRes.isSuccess)
            assertEquals(FeatureFlags(emandi6r9rEnabled = false), awaitItem())

            val repoAfterDisable = OfflineFirstFeatureFlagsRepository(database, api, dispatcher)
            assertFalse(repoAfterDisable.featureFlags.value.emandi6r9rEnabled)
        }
    }
}
