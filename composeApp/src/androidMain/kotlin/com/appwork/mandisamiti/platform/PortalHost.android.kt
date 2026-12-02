package com.appwork.mandisamiti.platform

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Looper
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

private const val MOBILE_PORTAL_CSS = """
html, body { max-width: 100% !important; overflow-x: hidden !important; font-size: 16px !important; }
* { box-sizing: border-box !important; }
.container, .container-fluid, .row, .form-horizontal, .form-group { width: 100% !important; max-width: 100% !important; min-width: 0 !important; margin-left: 0 !important; margin-right: 0 !important; }
.container, .container-fluid { padding-left: 10px !important; padding-right: 10px !important; }
[class*="col-"] { width: 100% !important; max-width: 100% !important; float: none !important; margin-left: 0 !important; }
input:not([type="radio"]):not([type="checkbox"]), select, textarea { width: 100% !important; max-width: 100% !important; font-size: 16px !important; min-height: 44px !important; }
input[type="radio"], input[type="checkbox"] { width: auto !important; min-height: 20px !important; min-width: 20px !important; }
button, .btn, input[type="submit"], input[type="button"] { min-height: 44px !important; font-size: 16px !important; max-width: 100% !important; white-space: normal !important; }
img { max-width: 100% !important; height: auto !important; }
.modal-dialog { width: auto !important; max-width: 94vw !important; margin: 16px auto !important; }
.modal-content { width: 100% !important; height: auto !important; min-height: 0 !important; }
.modal-body { padding: 16px !important; }
"""

private const val VIEWPORT_INJECT_JS =
    "(function(){if(!document.querySelector('meta[name=\"viewport\"]')){var m=document.createElement('meta');m.name='viewport';m.content='width=device-width, initial-scale=1.0';document.head.appendChild(m);}})();"

@SuppressLint("SetJavaScriptEnabled")
private class AndroidPortalPage(context: Context, private val css: String) : PortalPage {
    private val engine = context.assets.open("emandi/engine.js").bufferedReader().use { it.readText() }
    private var alert: String? = null
    private var loading: CompletableDeferred<Boolean>? = null
    private val _currentUrl = MutableStateFlow<String?>(null)
    val currentUrl: StateFlow<String?> = _currentUrl.asStateFlow()
    val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)

    val web = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.textZoom = 100
        webViewClient = object : WebViewClient() {
            // Everything but the portal over HTTPS is blocked. SSL errors keep the default: cancel.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                !isAllowedPortalUrl(request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (url != "about:blank" && !isAllowedPortalUrl(url)) {
                    view.stopLoading()
                } else {
                    _currentUrl.value = url
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (isAllowedPortalUrl(url)) {
                    _currentUrl.value = url
                    val combinedCss = if (css.isBlank()) MOBILE_PORTAL_CSS else "$css\n$MOBILE_PORTAL_CSS"
                    view.evaluateJavascript(
                        "$VIEWPORT_INJECT_JS$engine;window.__emandi.style(${JSONObject.quote(combinedCss)})",
                        null,
                    )
                } else if (url == "about:blank") {
                    _currentUrl.value = url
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

    fun openIfBlank(path: String) {
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val targetUrl = PORTAL_ORIGIN + normalizedPath
        if (!isAllowedPortalUrl(targetUrl)) return
        val load = {
            if (web.url.isNullOrBlank() || web.url == "about:blank") {
                web.loadUrl(targetUrl)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) load() else web.post(load)
    }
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
            currentUrl = page.currentUrl,
            onOpenIfBlank = page::openIfBlank,
        )
    }
}

actual fun clearPortalSession() {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
}
