package com.appwork.mandisamiti.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.appwork.mandisamiti.domain.sixr.PORTAL_ORIGIN
import com.appwork.mandisamiti.domain.sixr.PortalPage
import com.appwork.mandisamiti.domain.sixr.isAllowedPortalUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class PortalHandle(
    val page: PortalPage,
    val content: @Composable (Modifier) -> Unit,
    val decodeImage: (ByteArray) -> ImageBitmap?,
    val currentUrl: StateFlow<String?> = MutableStateFlow(null),
    private val onOpenIfBlank: (String) -> Unit = {},
) {
    fun openIfBlank(path: String) = onOpenIfBlank(path)

    fun currentPath(): String =
        currentUrl.value
            ?.takeIf(::isAllowedPortalUrl)
            ?.removePrefix(PORTAL_ORIGIN)
            ?.substringBefore('?')
            ?.substringBefore('#')
            .orEmpty()
}

/** null on platforms without the portal WebView. */
@Composable
expect fun rememberPortalHandle(css: String): PortalHandle?

/** Forgets the portal login (cookies). Called at sign-out. */
expect fun clearPortalSession()
