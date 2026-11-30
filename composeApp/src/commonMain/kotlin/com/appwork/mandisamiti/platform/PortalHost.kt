package com.appwork.mandisamiti.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.appwork.mandisamiti.domain.sixr.PortalPage

class PortalHandle(
    val page: PortalPage,
    val content: @Composable (Modifier) -> Unit,
    val decodeImage: (ByteArray) -> ImageBitmap?,
)

/** null on platforms without the portal WebView. */
@Composable
expect fun rememberPortalHandle(css: String): PortalHandle?

/** Forgets the portal login (cookies). Called at sign-out. */
expect fun clearPortalSession()
