# eMandi 6R, phase 2: portal, fill, stop at captcha

Read [the index](2026-11-30-emandi-6r.md) first. Phase 1 must be done.

---

### Task 7: Capture portal pages (needs Vivek)

**Files:** Modify `backend/app/emandi_fieldmap.json`, `DOMAIN/sixr/BundledFieldMap.kt`. Create `automations/emandi-form6/engine-test/pages/*.html`.

Stop and ask Vivek for this task, one request at a time. Vivek logs in. Nothing is submitted: no Save, no popup answer, no wrong captcha. Searching the issued list is read-only and allowed when Vivek does it.

- [ ] **Step 1: Ask Vivek to save the HTML of these pages** from a desktop browser (DevTools, Elements, copy outerHTML of `<html>`): login page; `/Traders/add_six_r` blank; the same page after choosing Vyapari and one crop; `/Traders/generated_6R` after pressing खोजें.
- [ ] **Step 2: Remove personal data before saving into the repo.** Replace licence numbers, trader and firm names, addresses, mobiles, serial numbers and the values of `__RequestVerificationToken` and `DNTCaptchaToken` with fake text. Replace the captcha image source with a 1x1 data URI. Remove external `<script>` tags. Save as `login.html`, `six_r_blank.html`, `six_r_crop.html`, `issued.html`.
- [ ] **Step 3: Fill the empty strings in the field map** from the saved pages: `grade` (name of the grade select), `feePercent`, `cessPercent`, `directLicense`, `minRate`, `maxRate` (leave empty if the page has no such element), all of `login`, `captchaImage`, `confirm.save`, `confirm.yes` (the popup's "हाँ" button, which sits in the cancel slot; read the popup markup from the page's script), all of `issued`. Replace `cropOptions` with every option of `crop_code`. Selectors for non-form elements are CSS selectors; form fields are `name` values. `result` stays empty: no success or rejection response has been seen.
- [ ] **Step 4: Confirm the other names** in `fields` exist in `six_r_blank.html`: `for n in trade_mandi dateofissue vikreta_details vikreta_mobile trader_type crop_code crop_type_code crop_type crop_name_eng gradename crop_qty crop_rate crop_amount mandi_fees development_cess total_amount DNTCaptchaInputText IsUpMandiSthal; do grep -q "name=\"$n\"" automations/emandi-form6/engine-test/pages/six_r_blank.html || echo "MISSING $n"; done`. Report every `MISSING` line to Vivek and correct the field map.
- [ ] **Step 5:** Bump `version`, copy the JSON into `BundledFieldMap.kt`, run `./gradlew :core-domain:jvmTest`.
- [ ] **Step 6: Leak check** `grep -rnE "[0-9]{10}|L/20" automations/emandi-form6/engine-test backend/app/emandi_fieldmap.json` prints nothing real.
- [ ] **Step 7: Commit** `git add backend/app/emandi_fieldmap.json core-domain automations/emandi-form6 && git commit -m "feat(6r): portal field map from captured pages"`

If Vivek is not available, continue with Tasks 8 to 10 and say that the fill cannot be checked on the device.

**Capture status, 2026-11-30:** steps 2 to 7 done for `login.html`, `six_r_blank.html`, `six_r_crop.html`. `issued.html` is parked by Vivek, so `issued` stays empty. Task 9 must handle these:
- `feePercent` and `cessPercent` are `#id` selectors (`#mandi_fees`, `#development_fees`) because those inputs have no name. `read()` needs `getElementById` for a name starting with `#`.
- The portal has no element for `minRate`, `maxRate` or `directLicense`. They arrive in the crop fee response; the range is shown as text in `#rateofcrop`. A low rate raises a JS alert and clears the field.
- The issuer radios and other controls are covered by a styled `<i>`, so click the element from script.
- `.swal-button--cancel` (हाँ, submits) is also the class of the result popup's Ok button. Use it only while the confirm popup is open.
- Script on the result popup treats `status` 0 as a warning and above 0 as success. No real response has been seen.
- The login page has an OTP dialog. Handle it by showing the portal.

---

### Task 8: PortalPage and the fill state machine

**Files:** Create `DOMAIN/sixr/PortalPage.kt`, `DOMAIN/sixr/FillStateMachine.kt`

**Interfaces:**
- Consumes: `FieldMap`, `Form6Draft`, `CropCache`, `PortalOption`, `Fees`, `Form6Fees`, `parseScaled`, `formatScaled`.
- Produces: everything in the two files below. Task 9 implements `PortalPage`. Task 11 adds `submit` to the machine.

- [ ] **Step 1: `PortalPage.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

/** A form control that must exist before anything is filled. [option] also requires that value in it. */
data class PortalTarget(val name: String, val option: String? = null)

/** Single actions on the portal page. No business rules live behind this interface. */
interface PortalPage {
    /** Loads PORTAL_ORIGIN + path and waits for the page to finish. false on timeout or load error. */
    suspend fun open(path: String): Boolean
    suspend fun currentPath(): String?
    /** Returns the targets that are missing, as "name" or "name=option". */
    suspend fun check(targets: List<PortalTarget>): List<String>
    /** Sets a control found by name and fires input, change and blur. A radio is clicked. */
    suspend fun set(name: String, value: String): Boolean
    suspend fun options(name: String): List<PortalOption>
    /** Current values by name. A radio group gives the checked value. */
    suspend fun read(names: List<String>): Map<String, String>
    /** Clicks the first match, unless that element also matches one of [forbidden]. */
    suspend fun click(selector: String, forbidden: List<String>): Boolean
    suspend fun exists(selector: String): Boolean
    suspend fun text(): String
    suspend fun rows(rowSelector: String): List<List<String>>
    /** PNG bytes of the captcha image, or null while it is not loaded. Never store or log it. */
    suspend fun captchaImage(selector: String): ByteArray?
    /** The only call that files a voucher: click save, wait for the popup, click yes. Never retried. */
    suspend fun confirm(saveSelector: String, yesSelector: String, timeoutMs: Long): Boolean
    /** Text of the last JavaScript alert since the previous call, then forgets it. */
    fun takeAlert(): String?
}
```

- [ ] **Step 2: `FillStateMachine.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

import kotlinx.coroutines.delay

const val TRADER_TYPE_VYAPARI = "t"
private const val POLL_MS = 250L

enum class FillStep { SESSION, FORM, SELLER, CROP, FEES, WEIGHT_RATE, READ_BACK }

enum class StopReason { FORM_CHANGED, TIMEOUT, READ_BACK, PORTAL_ALERT, LOAD_FAILED, NOT_MAPPED }

data class SixRReview(
    val draft: Form6Draft,
    val amountPaisa: Long,
    val mandiFeePaisa: Long,
    val cessPaisa: Long,
    val totalPaisa: Long,
    val ourFees: Fees?,
    val feesDiffer: Boolean,
    val captcha: ByteArray,
)

sealed interface FillOutcome {
    data object NeedLogin : FillOutcome
    data class PickVariety(val options: List<PortalOption>) : FillOutcome
    data class AwaitCaptcha(val review: SixRReview) : FillOutcome
    /** [fields] names the mismatches or missing controls. [message] is portal alert text: show it, never log it. */
    data class Stopped(val reason: StopReason, val fields: List<String> = emptyList(), val message: String? = null) : FillOutcome
}

private class Stop(val outcome: FillOutcome) : Exception()

class FillStateMachine(
    private val page: PortalPage,
    private val map: FieldMap,
    private val saveCropCache: suspend (cropCode: String, cache: CropCache) -> Unit,
    private val onProgress: (FillStep) -> Unit = {},
) {
    private val f = map.fields
    private var crop = CropCache()

    private fun stop(reason: StopReason, fields: List<String> = emptyList(), message: String? = null): Nothing =
        throw Stop(FillOutcome.Stopped(reason, fields, message))

    private fun checkAlert() {
        page.takeAlert()?.let { stop(StopReason.PORTAL_ALERT, message = it) }
    }

    /** Waits on a page condition. A portal alert ends the wait at once. */
    private suspend fun waitUntil(what: String, condition: suspend () -> Boolean) {
        var waited = 0L
        while (true) {
            checkAlert()
            if (condition()) return
            if (waited >= map.timeoutMs) stop(StopReason.TIMEOUT, listOf(what))
            delay(POLL_MS)
            waited += POLL_MS
        }
    }

    private suspend fun put(name: String, value: String) {
        if (!page.set(name, value)) stop(StopReason.FORM_CHANGED, listOf(name))
        checkAlert()
    }

    private suspend fun openForm() {
        if (!page.open(map.formPath)) stop(StopReason.LOAD_FAILED)
        // A redirect means the portal session is gone.
        if (!page.currentPath().orEmpty().equals(map.formPath, ignoreCase = true)) throw Stop(FillOutcome.NeedLogin)
    }

    private fun staticTargets(draft: Form6Draft): List<PortalTarget> =
        listOf(
            PortalTarget(f.tradeMandi), PortalTarget(f.date), PortalTarget(f.sellerDetails),
            PortalTarget(f.sellerMobile), PortalTarget(f.traderType, TRADER_TYPE_VYAPARI),
            PortalTarget(f.crop, draft.cropCode), PortalTarget(f.variety),
            PortalTarget(f.grade, draft.gradeCode), PortalTarget(f.weight), PortalTarget(f.rate),
            PortalTarget(f.amount), PortalTarget(f.mandiFee), PortalTarget(f.cess),
            PortalTarget(f.total), PortalTarget(f.captcha),
        )

    /** Always starts from a freshly loaded form, so a retry never builds on a half filled page. */
    suspend fun fill(draft: Form6Draft): FillOutcome = try {
        val unmapped = map.missingFieldNames()
        if (unmapped.isNotEmpty() || map.captchaImage.isBlank()) stop(StopReason.NOT_MAPPED, unmapped)
        onProgress(FillStep.SESSION)
        page.takeAlert()
        openForm()
        onProgress(FillStep.FORM)
        val missing = page.check(staticTargets(draft))
        if (missing.isNotEmpty()) stop(StopReason.FORM_CHANGED, missing)
        for (key in map.fillOrder) step(key, draft)
        FillOutcome.AwaitCaptcha(review(draft))
    } catch (s: Stop) {
        s.outcome
    }

    private suspend fun step(key: String, draft: Form6Draft) {
        when (key) {
            "tradeMandi" -> { onProgress(FillStep.SELLER); put(f.tradeMandi, draft.tradeMandi) }
            "date" -> put(f.date, portalDate(draft))
            "sellerDetails" -> put(f.sellerDetails, draft.sellerDetails)
            "sellerMobile" -> put(f.sellerMobile, draft.sellerMobile)
            "traderType" -> put(f.traderType, TRADER_TYPE_VYAPARI)
            "crop" -> {
                onProgress(FillStep.CROP)
                put(f.crop, draft.cropCode)
                onProgress(FillStep.FEES)
                waitUntil("variety") { page.options(f.variety).any { it.value.isNotBlank() && it.value != "0" } }
                crop = readCrop()
                saveCropCache(draft.cropCode, crop)
            }
            "variety" -> {
                val chosen = crop.varieties.firstOrNull { it.value == draft.varietyCode }
                    ?: throw Stop(FillOutcome.PickVariety(crop.varieties))
                put(f.variety, chosen.value)
                // The portal may not have every text mirror, so a missing one is not an error.
                f.varietyText.forEach { page.set(it, chosen.label) }
            }
            "grade" -> {
                put(f.grade, draft.gradeCode)
                val label = map.gradeOptions.firstOrNull { it.value == draft.gradeCode }?.label
                if (label != null && f.gradeText.isNotBlank()) page.set(f.gradeText, label)
            }
            "weight" -> { onProgress(FillStep.WEIGHT_RATE); put(f.weight, formatScaled(draft.weightGrams, 5)) }
            "rate" -> {
                put(f.rate, formatScaled(draft.ratePaisaPerQuintal, 2))
                waitUntil("total") { (money(f.total) ?: 0L) > 0L }
            }
        }
    }

    private fun portalDate(draft: Form6Draft): String = with(draft.dateOfIssue) {
        "${dayOfMonth.toString().padStart(2, '0')}/${monthNumber.toString().padStart(2, '0')}/$year"
    }

    private suspend fun readCrop(): CropCache {
        val names = listOf(f.feePercent, f.cessPercent, f.directLicense, f.minRate, f.maxRate, f.upMandiSthal)
            .filter { it.isNotBlank() }
        val v = page.read(names)
        fun flag(name: String) = v[name].orEmpty().trim().lowercase() in setOf("1", "true")
        return CropCache(
            feeBps = v[f.feePercent]?.let { parseScaled(it, 2) },
            cessBps = v[f.cessPercent]?.let { parseScaled(it, 2) },
            directLicense = flag(f.directLicense),
            upMandiSthal = flag(f.upMandiSthal),
            minRatePaisa = v[f.minRate]?.let { parseScaled(it, 2) } ?: 0L,
            maxRatePaisa = v[f.maxRate]?.let { parseScaled(it, 2) } ?: 0L,
            varieties = page.options(f.variety).filter { it.value.isNotBlank() && it.value != "0" },
        )
    }

    private suspend fun money(name: String): Long? = page.read(listOf(name))[name]?.let { parseScaled(it, 2) }

    /** Names of the controls whose page value differs from the draft. */
    suspend fun mismatches(draft: Form6Draft): List<String> {
        val expectedText = mapOf(
            f.tradeMandi to draft.tradeMandi, f.date to portalDate(draft),
            f.sellerDetails to draft.sellerDetails, f.sellerMobile to draft.sellerMobile,
            f.traderType to TRADER_TYPE_VYAPARI, f.crop to draft.cropCode,
            f.variety to draft.varietyCode, f.grade to draft.gradeCode,
        )
        val v = page.read(expectedText.keys.toList() + f.weight + f.rate)
        return expectedText.filter { (name, want) -> v[name]?.trim() != want.trim() }.keys.toList() +
            listOfNotNull(
                f.weight.takeIf { v[it]?.let { t -> parseScaled(t, 8) } != draft.weightGrams * 1_000 },
                f.rate.takeIf { v[it]?.let { t -> parseScaled(t, 6) } != draft.ratePaisaPerQuintal * 10_000 },
            )
    }

    private suspend fun review(draft: Form6Draft): SixRReview {
        onProgress(FillStep.READ_BACK)
        val bad = mismatches(draft)
        if (bad.isNotEmpty()) stop(StopReason.READ_BACK, bad)
        val amount = money(f.amount) ?: stop(StopReason.READ_BACK, listOf(f.amount))
        val fee = money(f.mandiFee) ?: stop(StopReason.READ_BACK, listOf(f.mandiFee))
        val cess = money(f.cess) ?: stop(StopReason.READ_BACK, listOf(f.cess))
        val total = money(f.total) ?: stop(StopReason.READ_BACK, listOf(f.total))
        val ours = Form6Fees.calculate(draft.weightGrams, draft.ratePaisaPerQuintal, crop)
        var image: ByteArray? = null
        waitUntil("captcha") { page.captchaImage(map.captchaImage).also { image = it } != null }
        return SixRReview(
            draft = draft, amountPaisa = amount, mandiFeePaisa = fee, cessPaisa = cess, totalPaisa = total,
            ourFees = ours,
            feesDiffer = ours != null && (ours.mandiFeePaisa != fee || ours.cessPaisa != cess),
            captcha = image!!,
        )
    }

    /** The captcha image for the native login form. null when login is not mapped or the page lacks it. */
    suspend fun loginCaptcha(): ByteArray? {
        if (!map.isLoginMapped) return null
        var image: ByteArray? = null
        return try {
            waitUntil("login captcha") { page.captchaImage(map.login.captchaImage).also { image = it } != null }
            image
        } catch (_: Stop) {
            null
        }
    }

    /** Types the user's own values into the portal login page and submits it once. true when the login form is gone. */
    suspend fun login(username: String, password: String, captcha: String): Boolean = try {
        val l = map.login
        page.takeAlert()
        if (page.currentPath().equals(map.formPath, ignoreCase = true)) {
            true
        } else {
            put(l.username, username)
            put(l.password, password)
            put(l.captchaInput, captcha)
            if (!page.click(l.submit, listOf(map.confirm.save, map.confirm.yes).filter { it.isNotBlank() })) {
                stop(StopReason.FORM_CHANGED, listOf("login"))
            }
            waitUntil("login") { page.check(listOf(PortalTarget(l.password))).isNotEmpty() }
            true
        }
    } catch (_: Stop) {
        false
    }
}
```

- [ ] **Step 3: Check** `./gradlew :core-domain:jvmTest`. Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 4: Commit** `git add core-domain && git commit -m "feat(6r): PortalPage and fill state machine"`

---

### Task 9: engine.js and the Android WebView

**Files:**
- Create: `composeApp/src/androidMain/assets/emandi/engine.js`, `UI/platform/PortalHost.kt`, `ANDROID/platform/PortalHost.android.kt`, `composeApp/src/jvmMain/kotlin/com/appwork/mandisamiti/platform/PortalHost.jvm.kt`, `composeApp/src/iosMain/kotlin/com/appwork/mandisamiti/platform/PortalHost.ios.kt`

**Interfaces:**
- Produces: `class PortalHandle(page: PortalPage, content: @Composable (Modifier) -> Unit, decodeImage: (ByteArray) -> ImageBitmap?)`, `@Composable expect fun rememberPortalHandle(css: String): PortalHandle?` (null off Android), `expect fun clearPortalSession()`.

- [ ] **Step 1: `engine.js`** (platform neutral; iOS will reuse it)

```javascript
(function () {
  if (window.__emandi) return;
  var byName = function (name) { return Array.prototype.slice.call(document.getElementsByName(name)); };
  var fire = function (el) {
    ['input', 'change', 'blur'].forEach(function (type) {
      el.dispatchEvent(new Event(type, { bubbles: type !== 'blur' }));
    });
  };
  var options = function (name) {
    var el = byName(name)[0];
    if (!el || !el.options) return [];
    return Array.prototype.map.call(el.options, function (o) {
      return { value: o.value, label: (o.textContent || '').trim() };
    });
  };
  var has = function (target) {
    var els = byName(target.name);
    if (!els.length) return false;
    if (target.option === null || target.option === undefined) return true;
    if (els[0].type === 'radio') return els.some(function (e) { return e.value === target.option; });
    return options(target.name).some(function (o) { return o.value === target.option; });
  };
  var visible = function (el) {
    for (var node = el; node && node.nodeType === 1; node = node.parentElement) {
      var style = window.getComputedStyle(node);
      if (style.display === 'none' || style.visibility === 'hidden') return false;
    }
    return true;
  };
  var find = function (selector) {
    return Array.prototype.filter.call(document.querySelectorAll(selector), visible)[0] || null;
  };
  window.__emandi = {
    check: function (targets) {
      return targets.filter(function (t) { return !has(t); }).map(function (t) {
        return t.option === null || t.option === undefined ? t.name : t.name + '=' + t.option;
      });
    },
    set: function (name, value) {
      var els = byName(name);
      if (!els.length) return false;
      var el = els[0];
      if (el.type === 'radio') {
        var radio = els.filter(function (e) { return e.value === value; })[0];
        if (!radio) return false;
        if (!radio.checked) radio.click();
        return radio.checked;
      }
      if (el.options && !options(name).some(function (o) { return o.value === value; })) return false;
      el.value = value;
      fire(el);
      return true;
    },
    options: options,
    read: function (names) {
      var out = {};
      names.forEach(function (name) {
        var els = byName(name);
        if (!els.length) return;
        if (els[0].type === 'radio') {
          var checked = els.filter(function (e) { return e.checked; })[0];
          out[name] = checked ? checked.value : '';
        } else {
          out[name] = String(els[0].value);
        }
      });
      return out;
    },
    click: function (selector, forbidden) {
      var el = find(selector);
      if (!el || forbidden.some(function (f) { return el.matches(f) || el.closest(f); })) return false;
      el.click();
      return true;
    },
    exists: function (selector) { return find(selector) !== null; },
    // innerText skips hidden text and scripts; textContent is the fallback for jsdom.
    text: function () { return document.body ? (document.body.innerText || document.body.textContent) : ''; },
    rows: function (selector) {
      return Array.prototype.map.call(document.querySelectorAll(selector), function (row) {
        return Array.prototype.map.call(row.cells || [], function (c) { return (c.textContent || '').trim(); });
      });
    },
    captcha: function (selector) {
      var img = document.querySelector(selector);
      if (!img || !img.complete || !img.naturalWidth) return null;
      var canvas = document.createElement('canvas');
      canvas.width = img.naturalWidth;
      canvas.height = img.naturalHeight;
      canvas.getContext('2d').drawImage(img, 0, 0);
      return canvas.toDataURL('image/png').split(',')[1];
    },
    style: function (css) {
      var meta = document.querySelector('meta[name=viewport]') || document.createElement('meta');
      meta.setAttribute('name', 'viewport');
      meta.setAttribute('content', 'width=device-width, initial-scale=1, maximum-scale=3');
      var style = document.createElement('style');
      style.textContent = css;
      document.head.appendChild(meta);
      document.head.appendChild(style);
      document.addEventListener('focus', function (e) {
        if (e.target.scrollIntoView) e.target.scrollIntoView({ block: 'center' });
      }, true);
      return true;
    }
  };
})();
```

- [ ] **Step 2: `UI/platform/PortalHost.kt`**

```kotlin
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
```

The jvm and ios files return `null` and do nothing:

```kotlin
package com.appwork.mandisamiti.platform

import androidx.compose.runtime.Composable

@Composable
actual fun rememberPortalHandle(css: String): PortalHandle? = null

actual fun clearPortalSession() {}
```

- [ ] **Step 3: `PortalHost.android.kt`**

```kotlin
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
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) android.view.View.GONE else android.view.View.VISIBLE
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
```

- [ ] **Step 4:** In `App.kt` line 202 change `onBeforeWipe = { syncScheduler.cancelAll() }` to `onBeforeWipe = { syncScheduler.cancelAll(); com.appwork.mandisamiti.platform.clearPortalSession() }`. If sign-out runs off the main thread and this crashes on device, post it to the main thread.
- [ ] **Step 5: Check** `./gradlew jvmTest :composeApp:assembleStagingDebug`, then `unzip -l composeApp/build/outputs/apk/staging/debug/*.apk | grep emandi/engine.js`. Expected: `BUILD SUCCESSFUL` and one match. If there is no match, add `android.sourceSets["main"].assets.srcDirs("src/androidMain/assets")` to `composeApp/build.gradle.kts`.
- [ ] **Step 6: Commit** `git add composeApp && git commit -m "feat(6r): portal WebView host and engine.js"`

---

### Task 10: 6R sheet, login, fill, entry points (stops at captcha)

**Files:**
- Create: `UI/ui/sixr/SixRViewModel.kt`, `UI/ui/sixr/SixRScreen.kt`, `UI/ui/sixr/SixRLotActions.kt`
- Modify: `UI/App.kt` (`Screen` at line 84, `backTarget` at line 120, repositories near line 181, screen `when`, `Screen.BuyReceipt` branch at line 821), `UI/ui/buy/BuyTransactionReceiptScreen.kt` (parameters at line 75, bill lines card at line 373)

**Interfaces:**
- Produces: `Screen.SixR(entryId, lotId, returnScreen)`, `SixRViewModel`, `SixRUiState`, `LotSixR(lotId, title, record, differs)`.

- [ ] **Step 1: `SixRViewModel.kt`**

```kotlin
sealed interface SixRUiState {
    data object Loading : SixRUiState
    data class Sheet(
        val result: DraftResult,
        val issues: List<SixRIssue>,
        val varieties: List<PortalOption>,
        val fees: Fees?,
    ) : SixRUiState
    data class Working(val step: FillStep) : SixRUiState
    data class Login(val captcha: ByteArray?, val failed: Boolean) : SixRUiState
    data class PickVariety(val options: List<PortalOption>) : SixRUiState
    data class Review(val review: SixRReview) : SixRUiState
    data class Stopped(val outcome: FillOutcome.Stopped) : SixRUiState
    /** The lot already has a SENT or ISSUED row. */
    data class Existing(val record: SixRRecord) : SixRUiState
}

class SixRViewModel(
    private val shopId: String,
    private val entryId: String,
    private val lotId: String,
    private val buyRepository: BuyRepository,
    private val partyRepository: PartyRepository,
    private val shopRepository: ShopProfileRepository,
    private val sixR: SixRRepository,
    val fieldMap: FieldMap,
    page: PortalPage,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = { ParchiDate.today(Clock.System.now(), SIXR_TIME_ZONE) },
) {
    private val _state = MutableStateFlow<SixRUiState>(SixRUiState.Loading)
    val state: StateFlow<SixRUiState> = _state.asStateFlow()

    private val machine = FillStateMachine(page, fieldMap, sixR::saveCropCache) { _state.value = SixRUiState.Working(it) }
    private var entry: BuyEntry? = null
    private var farmer: Party? = null
    private var shop: ShopProfile? = null
    private var records: List<SixRRecord> = emptyList()
    private var choices = SheetChoices()
    private var draft: Form6Draft? = null
    private var job: Job? = null

    fun load() {
        scope.launch {
            val e = buyRepository.getBuyEntryById(entryId) ?: return@launch
            entry = e
            farmer = partyRepository.getPartyById(e.farmerId)
            shop = shopRepository.getShopProfileStream().first()
            records = sixR.stream(shopId).first()
            val existing = sixR.byId(sixRId(entryId, lotId))
            if (existing != null && existing.status != SixRStatus.DRAFT) {
                _state.value = SixRUiState.Existing(existing)
            } else {
                existing?.let {
                    choices = SheetChoices(
                        it.tradeMandi, it.sellerDetails, it.sellerMobile, it.district,
                        it.cropCode, it.varietyCode, it.varietyName, it.gradeCode,
                    )
                }
                showSheet()
            }
        }
    }

    fun edit(change: (SheetChoices) -> SheetChoices) {
        choices = change(choices)
        scope.launch { showSheet() }
    }

    private suspend fun showSheet() {
        val e = entry ?: return
        val lot = SixRLots.of(e).firstOrNull { it.id == lotId } ?: return
        val last = LastChoices.from(records, lot.cropName, e.farmerId)
        val cropCode = choices.cropCode ?: last.cropCode
        val cache = if (cropCode.isBlank()) null else sixR.cropCache(cropCode)
        val result = Form6DraftBuilder.build(
            lot, e, farmer, shop, last, choices, today(), hasSavedVarieties = !cache?.varieties.isNullOrEmpty(),
        )
        draft = result.draft
        _state.value = SixRUiState.Sheet(
            result,
            Form6Validator.validate(result.draft, today(), cache),
            cache?.varieties.orEmpty(),
            Form6Fees.calculate(result.draft.weightGrams, result.draft.ratePaisaPerQuintal, cache),
        )
    }

    /** Saves the draft and fills the portal form from a fresh load. */
    fun fill() {
        val d = draft?.copy(dateOfIssue = today()) ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            if (isLocked()) return@launch
            sixR.saveDraft(shopId, d)
            _state.value = SixRUiState.Working(FillStep.SESSION)
            show(machine.fill(d))
        }
    }

    private suspend fun isLocked(): Boolean {
        val row = sixR.byId(sixRId(entryId, lotId))
        if (row == null || row.status == SixRStatus.DRAFT) return false
        _state.value = SixRUiState.Existing(row)
        return true
    }

    private suspend fun show(outcome: FillOutcome) {
        _state.value = when (outcome) {
            FillOutcome.NeedLogin -> SixRUiState.Login(machine.loginCaptcha(), failed = false)
            is FillOutcome.PickVariety -> SixRUiState.PickVariety(outcome.options)
            is FillOutcome.AwaitCaptcha -> SixRUiState.Review(outcome.review)
            is FillOutcome.Stopped -> SixRUiState.Stopped(outcome)
        }
    }

    fun login(username: String, password: String, captcha: String) {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = SixRUiState.Working(FillStep.SESSION)
            val ok = machine.login(username, password, captcha)
            job = null
            if (ok) fill() else _state.value = SixRUiState.Login(machine.loginCaptcha(), failed = true)
        }
    }

    fun pickVariety(option: PortalOption) {
        val d = draft ?: return
        choices = choices.copy(varietyCode = option.value, varietyName = option.label)
        draft = d.copy(varietyCode = option.value, varietyName = option.label)
        fill()
    }

    fun backToSheet() {
        job?.cancel()
        scope.launch { showSheet() }
    }
}
```

- [ ] **Step 2: `SixRScreen.kt`.** One composable `SixRScreen(viewModel, portal: PortalHandle, isEnglish, onBack)`. Layout: a `Column` with `MandiScreenHeader(title = "6R", onBack = onBack, actions = { toggle })` and below it a `Box(Modifier.fillMaxSize())` holding `portal.content(Modifier.fillMaxSize())` first and, unless "Show portal" is on, an opaque `Column(Modifier.fillMaxSize().background(MandiBackground).verticalScroll(...).imePadding().padding(16.dp))` over it. The WebView therefore stays attached while hidden. Call `viewModel.load()` in `LaunchedEffect(Unit)` and `MandiBackHandler { if (showPortal) showPortal = false else onBack() }`.

Content per state, using `MandiCard`, `MandiTextField`, `MandiPrimaryButton`, `MandiOutlinedButton`, `FilterChip` or a dropdown for options:

| State | Content (Hindi / English) |
|---|---|
| Loading | `CircularProgressIndicator` |
| Sheet | Fields: विक्रय स्थल / Sale site; विक्रेता नाम व जिला / Seller name and district; मोबाइल / Mobile; जिला / District; फसल कोड / Crop (dropdown of `fieldMap.cropOptions`, caption shows the ledger crop name); किस्म / Variety (dropdown of `varieties`; when empty show "पोर्टल से चुनेंगे / Will be picked from the portal"); ग्रेड / Grade (chips of `gradeOptions`). Read-only: weight in quintal (`formatScaled(weightGrams, 5)`), rate (`formatScaled(rate, 2)`), our fees when not null. A field in `result.reused` shows caption "पिछली बार से / From last time" in `MandiAmberDark`. A field in `missing` or `issues` shows its message in `MandiRedText`. Button "पोर्टल में भरें / Fill portal", enabled when `missing` and `issues` are empty; it calls `fill()`. |
| Working | Card listing कृषि उत्पाद, शुल्क, तौल, भाव (Commodity, Fees, Weight, Rate) with the current step marked, from `FillStep` |
| Login | Username, password (`PasswordVisualTransformation`), captcha image from `portal.decodeImage`, captcha text field, button "लॉगिन / Log in". Hold the three values in `remember`, never `rememberSaveable`. When `captcha` is null show "पोर्टल में लॉगिन करें / Log in on the portal", a button that turns on Show portal, and "फिर कोशिश करें / Try again" calling `fill()`. `failed` shows "लॉगिन नहीं हुआ / Login failed" |
| PickVariety | One button per option, calls `pickVariety` |
| Review | Every draft value, then portal amount, mandi fee, cess, total with `MandiMathEngine.formatRupees`. When `feesDiffer`, a `MandiAmberLight` card: our figures next to the portal's. Captcha image and text field. In phase 2 end with the note "कैप्चा तक तैयार / Ready up to captcha" and button "वापस / Back" calling `backToSheet()` |
| Stopped | FORM_CHANGED and NOT_MAPPED: "eMandi form changed, please fill manually" / "ई-मंडी फ़ॉर्म बदल गया है, हाथ से भरें". TIMEOUT: "पोर्टल ने जवाब नहीं दिया / Portal did not respond". READ_BACK: "पोर्टल में अलग मान / Portal values differ" in `MandiRedText` with the field names. PORTAL_ALERT: show `message`. LOAD_FAILED: "पेज नहीं खुला / Page did not load". Buttons: "फिर भरें / Retry" (`fill()`), "शीट बदलें / Edit sheet" (`backToSheet()`), "पोर्टल देखें / Show portal" |
| Existing | ISSUED: serial number. SENT: "नतीजा जांचना बाकी / Result not checked". Button back |

Portal toggle label: "पोर्टल / Portal". Wide rows use `FlowRow` so nothing scrolls sideways at 390 dp.

- [ ] **Step 3: `SixRLotActions.kt`**

```kotlin
data class LotSixR(val lotId: String, val title: String, val record: SixRRecord?, val differs: Boolean)

@Composable
fun SixRLotActions(lots: List<LotSixR>, isEnglish: Boolean, onClick: (String) -> Unit) {
    MandiCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
            lots.forEach { lot ->
                Text(lot.title, color = MandiTextPrimary)
                when (lot.record?.status) {
                    SixRStatus.ISSUED -> {
                        Text("6R: ${lot.record.serialNumber.orEmpty()}", color = MandiGreenText)
                        if (lot.differs) Text(
                            if (isEnglish) "Differs from issued 6R" else "जारी 6R से अलग",
                            color = MandiRedText,
                        )
                    }
                    SixRStatus.SENT -> MandiOutlinedButton(
                        text = if (isEnglish) "Check result" else "नतीजा जांचें",
                        onClick = { onClick(lot.lotId) },
                    )
                    else -> MandiOutlinedButton(
                        text = if (isEnglish) "Issue 6R" else "6R जारी करें",
                        onClick = { onClick(lot.lotId) },
                    )
                }
            }
        }
    }
}
```

Match the real `MandiCard` and `MandiOutlinedButton` signatures.

- [ ] **Step 4: Receipt.** Add parameters `sixRLots: List<LotSixR> = emptyList()` and `onSixRClick: (String) -> Unit = {}` to `BuyTransactionReceiptScreen`. After the `MandiLinesCard { ... }` block add `if (sixRLots.isNotEmpty()) SixRLotActions(sixRLots, isEnglish, onSixRClick)`. Keep it outside anything that is printed or shared.

- [ ] **Step 5: `App.kt`.**
  - Add `data class SixR(val entryId: String, val lotId: String, val returnScreen: Screen) : Screen` and in `backTarget()` `is Screen.SixR -> returnScreen`. Fix any other exhaustive `when` the compiler reports (analytics mapping: map to the same value as `BuyReceipt`).
  - Keep the one `KtorMandiSyncApiClient` in a `val syncApi = remember { ... }` and pass it to `SyncEngine`. Add `val sixRRepo = remember { OfflineFirstSixRRepository(database) }` and `val fieldMapRepo = remember { FieldMapRepository(syncApi, sixRRepo) }`.
  - In the `BuyReceipt` branch:

```kotlin
val sixRRows by remember(shopId) { sixRRepo.stream(shopId ?: "") }.collectAsState(initial = emptyList())
val sixRLots = buyEntry?.takeIf { !it.isVoid && !it.isKhaate }?.let { e ->
    SixRLots.of(e).map { lot ->
        val record = sixRRows.firstOrNull { it.id == sixRId(e.id, lot.id) }
        LotSixR(lot.id, "${lot.cropName} · ${formatQuintals2(lot.totalWeightGrams)}", record, record?.differsFrom(lot) == true)
    }
}.orEmpty()
```

    Pass `sixRLots = sixRLots` and `onSixRClick = { lotId -> currentScreen = Screen.SixR(screen.id, lotId, screen) }`. A void entry whose lot is `SENT` is reached from the pending list (Task 12).
  - New branch:

```kotlin
is Screen.SixR -> {
    var map by remember { mutableStateOf<FieldMap?>(null) }
    LaunchedEffect(Unit) { map = fieldMapRepo.current() }
    val loaded = map
    if (loaded != null) {
        val portal = rememberPortalHandle(loaded.css)
        if (portal == null) {
            SixRUnsupported(isEnglish = isEnglish, onBack = { currentScreen = screen.backTarget() })
        } else {
            val scope = rememberCoroutineScope()
            val vm = remember(screen, portal) {
                SixRViewModel(shopId!!, screen.entryId, screen.lotId, buyRepo, partyRepo, shopRepo, sixRRepo, loaded, portal.page, scope)
            }
            SixRScreen(vm, portal, isEnglish, onBack = {
                syncScheduler.scheduleOneTimeSync()
                currentScreen = screen.backTarget()
            })
        }
    }
}
```

    Use the repository variable names and the language flag that `App.kt` already has. `SixRUnsupported` (in `SixRScreen.kt`) shows `MandiScreenHeader` and "ई-मंडी भरना सिर्फ़ Android ऐप में / eMandi filing works in the Android app only".

- [ ] **Step 6: Check** `./gradlew jvmTest :composeApp:assembleStagingDebug`. Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 7: Device look (needs the staging deploy and Vivek's login).** `./gradlew :composeApp:installStagingDebug` on `d93c743`. Open a receipt, tap "6R जारी करें", fill the sheet, tap "पोर्टल में भरें", reach the captcha. Do not type into Save or confirm anything on the portal. Report what you saw; if Vivek cannot log in, say it is unverified.
- [ ] **Step 8: Commit** `git add composeApp && git commit -m "feat(6r): sheet, login, fill up to captcha, receipt entry point"`
- [ ] **Step 9: Report phase 2.**
