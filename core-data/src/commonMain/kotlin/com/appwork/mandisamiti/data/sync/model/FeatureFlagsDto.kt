package com.appwork.mandisamiti.data.sync.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class FeatureFlagsDto(
    @SerialName("emandi_6r_9r_enabled")
    val emandi6r9rEnabled: Boolean = false,
)
