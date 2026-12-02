package com.appwork.mandisamiti.domain.sixr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

const val TRADER_TYPE_VYAPARI = "t"
private const val POLL_MS = 250L

enum class FillStep { SESSION, FORM, SELLER, CROP, FEES, WEIGHT_RATE, READ_BACK }

enum class StopReason { FORM_CHANGED, TIMEOUT, READ_BACK, PORTAL_ALERT, LOAD_FAILED, NOT_MAPPED }

enum class LoginOutcome { LOGGED_IN, NEEDS_OTP, FAILED }

private const val OTP_SELECTOR = "form[action*='CheckOTP'], input[name='OTP'], #OTP, #btnotpsubmit"

data class SixRReview(
    val draft: Form6Draft,
    val amountPaisa: Long,
    val mandiFeePaisa: Long,
    val cessPaisa: Long,
    val totalPaisa: Long,
    val ourFees: Fees?,
    val feesDiffer: Boolean,
    val captcha: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as SixRReview
        if (draft != other.draft) return false
        if (amountPaisa != other.amountPaisa) return false
        if (mandiFeePaisa != other.mandiFeePaisa) return false
        if (cessPaisa != other.cessPaisa) return false
        if (totalPaisa != other.totalPaisa) return false
        if (ourFees != other.ourFees) return false
        if (feesDiffer != other.feesDiffer) return false
        if (!captcha.contentEquals(other.captcha)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = draft.hashCode()
        result = 31 * result + amountPaisa.hashCode()
        result = 31 * result + mandiFeePaisa.hashCode()
        result = 31 * result + cessPaisa.hashCode()
        result = 31 * result + totalPaisa.hashCode()
        result = 31 * result + (ourFees?.hashCode() ?: 0)
        result = 31 * result + feesDiffer.hashCode()
        result = 31 * result + captcha.contentHashCode()
        return result
    }
}

sealed interface FillOutcome {
    data object NeedLogin : FillOutcome
    data class PickVariety(val options: List<PortalOption>) : FillOutcome
    data class AwaitCaptcha(val review: SixRReview) : FillOutcome
    /** [fields] names the mismatches or missing controls. [message] is portal alert text: show it, never log it. */
    data class Stopped(val reason: StopReason, val fields: List<String> = emptyList(), val message: String? = null) : FillOutcome
}

sealed interface SubmitOutcome {
    /** Dry run: nothing was typed into the captcha box or clicked. */
    data object DryRun : SubmitOutcome
    data object NeedLogin : SubmitOutcome
    /** Nothing was clicked and the row is still DRAFT. */
    data class Blocked(val reason: StopReason, val fields: List<String> = emptyList()) : SubmitOutcome
    data class Issued(val serial: String) : SubmitOutcome
    data object SuccessWithoutSerial : SubmitOutcome
    /** The portal reported a known failure. [message] is for the screen only. */
    data class Rejected(val message: String?) : SubmitOutcome
    /** The row stays SENT. */
    data object Unknown : SubmitOutcome
}

data class IssuedSlip(val serial: String, val crop: String, val weight: String, val rate: String, val matches: Boolean)

sealed interface IssuedResult {
    data object NeedLogin : IssuedResult
    data object NotMapped : IssuedResult
    data object Failed : IssuedResult
    data class Found(val slips: List<IssuedSlip>) : IssuedResult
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
    private var confirmUsed = false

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
        confirmUsed = false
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
            "date" -> put(f.date, portalDate(draft.dateOfIssue))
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

    private fun portalDate(date: LocalDate): String = with(date) {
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
            f.tradeMandi to draft.tradeMandi, f.date to portalDate(draft.dateOfIssue),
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

    /** Clicks Save and the popup at most once per filled form. */
    suspend fun submit(
        draft: Form6Draft,
        captcha: String,
        dryRun: Boolean,
        today: LocalDate,
        markSent: suspend () -> Unit,
    ): SubmitOutcome {
        if (confirmUsed) return SubmitOutcome.Unknown
        if (captcha.isBlank()) return SubmitOutcome.Blocked(StopReason.READ_BACK, listOf(f.captcha))
        if (draft.dateOfIssue != today) return SubmitOutcome.Blocked(StopReason.READ_BACK, listOf(f.date))
        if (dryRun) return SubmitOutcome.DryRun
        if (!map.isConfirmMapped) return SubmitOutcome.Blocked(StopReason.NOT_MAPPED)
        if (!page.currentPath().equals(map.formPath, ignoreCase = true)) return SubmitOutcome.NeedLogin
        page.takeAlert()?.let { return SubmitOutcome.Blocked(StopReason.PORTAL_ALERT) }
        val bad = mismatches(draft)
        if (bad.isNotEmpty()) return SubmitOutcome.Blocked(StopReason.READ_BACK, bad)
        if (!page.set(f.captcha, captcha.trim())) return SubmitOutcome.Blocked(StopReason.FORM_CHANGED, listOf(f.captcha))
        confirmUsed = true
        markSent() // written before the click, so a crash can never leave a filed voucher as DRAFT
        return try {
            if (page.confirm(map.confirm.save, map.confirm.yes, map.timeoutMs)) {
                awaitResult()
            } else {
                val alert = page.takeAlert()
                if (isRejection(alert.orEmpty())) SubmitOutcome.Rejected(alert) else SubmitOutcome.Unknown
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            SubmitOutcome.Unknown
        }
    }

    private fun isRejection(text: String) = map.result.rejectionMarkers.any { it.isNotBlank() && text.contains(it) }

    private suspend fun awaitResult(): SubmitOutcome {
        val serialRegex = map.result.serialRegex.takeIf { it.isNotBlank() }?.let { runCatching { Regex(it) }.getOrNull() }
        var waited = 0L
        while (waited <= map.timeoutMs) {
            val alert = page.takeAlert()
            val body = page.text()
            if (isRejection(alert.orEmpty()) || isRejection(body)) return SubmitOutcome.Rejected(alert)
            serialRegex?.find(body)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?.let { return SubmitOutcome.Issued(it) }
            if (map.result.successMarker.isNotBlank() && body.contains(map.result.successMarker)) {
                return SubmitOutcome.SuccessWithoutSerial
            }
            delay(POLL_MS)
            waited += POLL_MS
        }
        return SubmitOutcome.Unknown
    }

    /** Read only. Lists the vouchers of the sent day that no other row has claimed, matching ones first. */
    suspend fun findIssued(record: SixRRecord, date: LocalDate, usedSerials: Set<String>): IssuedResult {
        if (!map.isIssuedMapped) return IssuedResult.NotMapped
        val m = map.issued
        return try {
            page.takeAlert()
            if (!page.open(map.issuedPath)) return IssuedResult.Failed
            if (!page.currentPath().equals(map.issuedPath, ignoreCase = true)) return IssuedResult.NeedLogin
            val day = portalDate(date)
            put(m.fromDate, day)
            put(m.toDate, day)
            if (!page.click(m.search, listOf(map.confirm.save, map.confirm.yes).filter { it.isNotBlank() })) {
                return IssuedResult.Failed
            }
            // The list reloads in place: take it once it has stayed the same for two seconds.
            var rows = emptyList<List<String>>()
            var same = 0
            waitUntil("issued list") {
                val now = page.rows(m.rows)
                same = if (now.isNotEmpty() && now == rows) same + 1 else 0
                rows = now
                same >= 8
            }
            val width = maxOf(m.serialColumn, m.cropColumn, m.weightColumn, m.rateColumn) + 1
            IssuedResult.Found(
                rows.filter { it.size >= width }
                    .map { r ->
                        IssuedSlip(
                            serial = r[m.serialColumn], crop = r[m.cropColumn],
                            weight = r[m.weightColumn], rate = r[m.rateColumn],
                            matches = parseScaled(r[m.weightColumn], 5) == record.weightGrams &&
                                parseScaled(r[m.rateColumn], 2) == record.ratePaisaPerQuintal,
                        )
                    }
                    .filter { it.serial.isNotBlank() && it.serial !in usedSerials }
                    .sortedByDescending { it.matches }
            )
        } catch (_: Stop) {
            IssuedResult.Failed
        }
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

    private suspend fun isOtpPromptVisible(): Boolean =
        page.currentPath().orEmpty().contains("CheckOTP", ignoreCase = true) ||
            page.exists(OTP_SELECTOR)

    /** Types the user's own values into the portal login page and submits it once. */
    suspend fun login(username: String, password: String, captcha: String): LoginOutcome = try {
        val l = map.login
        page.takeAlert()
        if (page.currentPath().equals(map.formPath, ignoreCase = true)) {
            LoginOutcome.LOGGED_IN
        } else {
            put(l.username, username)
            put(l.password, password)
            put(l.captchaInput, captcha)
            if (!page.click(l.submit, listOf(map.confirm.save, map.confirm.yes).filter { it.isNotBlank() })) {
                stop(StopReason.FORM_CHANGED, listOf("login"))
            }
            var outcome = LoginOutcome.FAILED
            waitUntil("login") {
                outcome = when {
                    isOtpPromptVisible() -> LoginOutcome.NEEDS_OTP
                    page.loadedWithout(l.password) -> LoginOutcome.LOGGED_IN
                    else -> LoginOutcome.FAILED
                }
                outcome != LoginOutcome.FAILED
            }
            outcome
        }
    } catch (_: Stop) {
        LoginOutcome.FAILED
    }
}
