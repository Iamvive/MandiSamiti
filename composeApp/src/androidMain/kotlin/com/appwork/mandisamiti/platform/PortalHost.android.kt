package com.appwork.mandisamiti.platform

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.appwork.mandisamiti.domain.sixr.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

@SuppressLint("SetJavaScriptEnabled")
private class AndroidPortalPage(context: Context, private val css: String) : PortalPage {
    private val engine = context.assets.open("emandi/engine.js").bufferedReader().use { it.readText() }
    private var alert: String? = null
    private var loading: CompletableDeferred<Boolean>? = null
    val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)

    val web = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.textZoom = 100
        webViewClient = object : WebViewClient() {
            // Everything but the portal over HTTPS is blocked. SSL errors keep the default: cancel.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                !isAllowedPortalUrl(request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (url != "about:blank" && !isAllowedPortalUrl(url)) view.stopLoading()
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (isAllowedPortalUrl(url)) {
                    view.evaluateJavascript("$engine;window.__emandi.style(${JSONObject.quote(css)})", null)
                }
                loading?.complete(isAllowedPortalUrl(url))
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) loading?.complete(false)
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                alert = message
                result.confirm()
                return true
            }

            // A confirm() box is never answered yes by the app.
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                alert = message
                result.cancel()
                return true
            }

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                this@AndroidPortalPage.progress.progress = newProgress
                this@AndroidPortalPage.progress.visibility = if (newProgress >= 100) android.view.View.GONE else android.view.View.VISIBLE
            }
        }
    }

    /** Runs one engine call. Returns the parsed JSON value, or null off the portal. */
    private suspend fun call(expression: String): Any? = withContext(Dispatchers.Main) {
        if (!isAllowedPortalUrl(web.url.orEmpty())) return@withContext null
        val raw = suspendCancellableCoroutine<String> { c ->
            web.evaluateJavascript("$engine;JSON.stringify(window.__emandi.$expression)") { c.resume(it ?: "null") }
        }
        // The callback value is a JSON string that itself contains JSON.
        val inner = JSONTokener(raw).nextValue() as? String ?: return@withContext null
        JSONTokener(inner).nextValue().takeUnless { it == JSONObject.NULL }
    }

    private fun q(value: String) = JSONObject.quote(value)

    override suspend fun open(path: String): Boolean = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<Boolean>().also { loading = it }
        web.loadUrl(PORTAL_ORIGIN + path)
        withTimeoutOrNull(30_000) { done.await() } ?: false
    }

    override suspend fun currentPath(): String? = withContext(Dispatchers.Main) {
        web.url?.takeIf(::isAllowedPortalUrl)?.removePrefix(PORTAL_ORIGIN)?.substringBefore('?')?.substringBefore('#')
    }

    override suspend fun check(targets: List<PortalTarget>): List<String> {
        val json = JSONArray(targets.map { JSONObject().put("name", it.name).put("option", it.option ?: JSONObject.NULL) })
        val missing = call("check($json)") as? JSONArray ?: return targets.map { it.name }
        return List(missing.length()) { missing.getString(it) }
    }

    override suspend fun loadedWithout(name: String) = call("loadedWithout(${q(name)})") == true

    override suspend fun set(name: String, value: String) = call("set(${q(name)},${q(value)})") == true

    override suspend fun options(name: String): List<PortalOption> {
        val a = call("options(${q(name)})") as? JSONArray ?: return emptyList()
        return List(a.length()) { a.getJSONObject(it).let { o -> PortalOption(o.getString("value"), o.getString("label")) } }
    }

    override suspend fun read(names: List<String>): Map<String, String> {
        val o = call("read(${JSONArray(names)})") as? JSONObject ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.getString(it) }
    }

    override suspend fun click(selector: String, forbidden: List<String>) =
        call("click(${q(selector)},${JSONArray(forbidden)})") == true

    override suspend fun exists(selector: String) = call("exists(${q(selector)})") == true

    override suspend fun text(): String = call("text()") as? String ?: ""

    override suspend fun rows(rowSelector: String): List<List<String>> {
        val a = call("rows(${q(rowSelector)})") as? JSONArray ?: return emptyList()
        return List(a.length()) { r -> a.getJSONArray(r).let { row -> List(row.length()) { row.getString(it) } } }
    }

    override suspend fun captchaImage(selector: String): ByteArray? =
        (call("captcha(${q(selector)})") as? String)?.let { Base64.decode(it, Base64.DEFAULT) }

    override suspend fun confirm(saveSelector: String, yesSelector: String, timeoutMs: Long): Boolean {
        if (!click(saveSelector, listOf(yesSelector))) return false
        var waited = 0L
        while (waited < timeoutMs) {
            if (exists(yesSelector)) return click(yesSelector, emptyList())
            delay(250)
            waited += 250
        }
        return false
    }

    override fun takeAlert(): String? = alert.also { alert = null }
}

@Composable
actual fun rememberPortalHandle(css: String): PortalHandle? {
    val context = LocalContext.current
    val page = remember(css) { AndroidPortalPage(context, css) }
    DisposableEffect(page) { onDispose { page.web.destroy() } }
    return remember(page) {
        PortalHandle(
            page = page,
            content = { modifier ->
                AndroidView(
                    modifier = modifier,
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            addView(page.web, FrameLayout.LayoutParams(-1, -1))
                            addView(page.progress, FrameLayout.LayoutParams(-1, 8))
                        }
                    },
                )
            },
            decodeImage = { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() },
        )
    }
}

actual fun clearPortalSession() {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
}
