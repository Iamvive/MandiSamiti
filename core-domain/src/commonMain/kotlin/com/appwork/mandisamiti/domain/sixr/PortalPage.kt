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

    /** True only when the page has finished loading and has no control called [name]. False when unreadable. */
    suspend fun loadedWithout(name: String): Boolean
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
