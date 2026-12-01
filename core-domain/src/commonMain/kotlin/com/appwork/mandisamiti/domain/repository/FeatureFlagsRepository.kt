package com.appwork.mandisamiti.domain.repository

import com.appwork.mandisamiti.domain.model.FeatureFlags
import kotlinx.coroutines.flow.StateFlow

interface FeatureFlagsRepository {
    val featureFlags: StateFlow<FeatureFlags>
    suspend fun refreshFeatureFlags(): Result<FeatureFlags>
}
