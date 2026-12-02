package com.appwork.mandisamiti.ui.auth

import com.appwork.mandisamiti.data.auth.AuthError
import com.appwork.mandisamiti.data.auth.AuthRepository
import com.appwork.mandisamiti.data.auth.OtpPass
import com.appwork.mandisamiti.data.auth.OtpPurpose
import com.appwork.mandisamiti.data.auth.Session
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock


/** Devanagari ०-९ and fullwidth ０-９ map to ASCII; everything else is dropped. */
internal fun asciiDigits(raw: String): String = buildString(raw.length) {
    for (ch in raw) {
        when (ch) {
            in '0'..'9' -> append(ch)
            in '०'..'९' -> append('0' + (ch - '०'))
            in '０'..'９' -> append('0' + (ch - '０'))
        }
    }
}

/** Pasted numbers become the 10-digit local form. A leading 91 is dropped only from a 12-digit number, so a mobile that starts with 91 survives an extra digit. */
internal fun normalizePhoneDigits(raw: String): String {
    val digits = asciiDigits(raw)
    val local = if (digits.length == 12 && digits.startsWith("91")) digits.drop(2) else digits
    return local.take(10)
}

enum class AuthStep { PHONE, ENTER_MPIN, OTP, NEW_SHOP, NEW_MPIN }

data class RegisterUiState(
    val step: AuthStep = AuthStep.PHONE,
    val phoneNumber: String = "",
    val shopName: String = "",
    val ownerName: String = "",
    val mandiName: String = "",
    val mpin: String = "",
    val confirmMpin: String = "",

    // Field-level Validation Errors
    val phoneError: String? = null,
    val shopNameError: String? = null,
    val ownerNameError: String? = null,
    val mandiNameError: String? = null,
    val mpinError: String? = null,
    val confirmMpinError: String? = null,
    val generalErrorMessage: String? = null,
    /** Signup refused because this phone already has an account. The screen shows the login and support actions. */
    val accountAlreadyRegistered: Boolean = false,

    // Progress Status
    val isLoading: Boolean = false,
    val isRegistrationComplete: Boolean = false,
    /** The session AuthRepository saved; handed to App so it never re-reads the store. */
    val completedSession: Session? = null,
    val otpCode: String = "",
    val otpPurpose: OtpPurpose? = null,
    val resendInS: Int = 0,
    /** The code was right but this number has no account. */
    val accountNotFound: Boolean = false,
    /** Fix 4: login, signup or reset is in flight, so Back and phone edits wait for the reply. */
    val isSubmitting: Boolean = false,
) {
    val isPhoneValid: Boolean
        get() = phoneNumber.length == 10 &&
                (phoneNumber.startsWith("6") || phoneNumber.startsWith("7") || phoneNumber.startsWith("8") || phoneNumber.startsWith("9"))

    val isNewShopValid: Boolean
        get() = shopName.trim().length >= 3 && ownerName.trim().length >= 2 && mandiName.isNotBlank() && isMpinValid

    val isEnterMpinValid: Boolean
        get() = mpin.length == 4

    val isOtpValid: Boolean get() = otpCode.length == 6

    val isMpinValid: Boolean
        get() = mpin.length == 4 && confirmMpin.length == 4 && mpin == confirmMpin
}

/** "PURPOSE:phone" while a code is being typed, otherwise null. */
internal fun RegisterUiState.savedCodeStep(): String? =
    otpPurpose?.takeIf { step == AuthStep.OTP }?.let { "${it.name}:$phoneNumber" }

internal fun parseCodeStep(saved: String?): Pair<String, OtpPurpose>? {
    if (saved == null) return null
    val purpose = OtpPurpose.entries.firstOrNull { it.name == saved.substringBefore(':') } ?: return null
    val phone = saved.substringAfter(':')
    return if (phone.length == 10) phone to purpose else null
}

class RegisterViewModel(
    private val authRepository: AuthRepository,
    private val ttsManager: SoundboxTtsManager,
    private val viewModelScope: CoroutineScope,
    private val clock: Clock = Clock.System,
    initialPhoneNumber: String? = null,
    /** The locked screen opens on the MPIN for the shop's own number. */
    startAtMpin: Boolean = false,
    /** Fix 5: the value of [savedCodeStep] from before an activity restart. */
    restoredCodeStep: String? = null,
) {
    private val initialPhone = initialPhoneNumber?.let(::normalizePhoneDigits) ?: ""
    private val restored = parseCodeStep(restoredCodeStep)
    private val _uiState = MutableStateFlow(
        if (restored != null) {
            RegisterUiState(phoneNumber = restored.first, step = AuthStep.OTP, otpPurpose = restored.second)
        } else {
            RegisterUiState(
                phoneNumber = initialPhone,
                step = if (startAtMpin && initialPhone.length == 10) AuthStep.ENTER_MPIN else AuthStep.PHONE,
            )
        }
    )
    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    // Memory only: never in UI state, storage or logs.
    private var pass: OtpPass? = null
    private var pendingMpin: String? = null
    private var codeSentTo: Pair<String, OtpPurpose>? = restored
    private var countdown: Job? = null
    /** Fix 4: the running code request or check. Cancelled when the user moves away, so a late reply does nothing. */
    private var otpJob: Job? = null


    private var lastClickTime = Long.MIN_VALUE

    // Click Debouncing / Throttling (Prevents duplicate requests within 600ms)
    private fun isClickThrottled(): Boolean {
        val now = clock.now().toEpochMilliseconds()
        if (lastClickTime != Long.MIN_VALUE && now - lastClickTime < 600L) {
            return true
        }
        lastClickTime = now
        return false
    }

    fun onPhoneNumberChanged(value: String) {
        if (_uiState.value.isSubmitting) return
        if (normalizePhoneDigits(value) != _uiState.value.phoneNumber && otpJob?.isActive == true) {
            otpJob?.cancel()
            _uiState.update { it.copy(isLoading = false) }
        }
        pass = null
        pendingMpin = null
        val digitsOnly = normalizePhoneDigits(value)
        val error = when {
            digitsOnly.isNotEmpty() && !digitsOnly.startsWith("6") && !digitsOnly.startsWith("7") && !digitsOnly.startsWith("8") && !digitsOnly.startsWith("9") ->
                "मोबाइल नंबर 6, 7, 8 या 9 से शुरू होना चाहिए"
            digitsOnly.length in 1..9 ->
                "10 अंकों का नंबर दर्ज करें (${digitsOnly.length}/10)"
            else -> null
        }
        _uiState.update {
            it.copy(
                phoneNumber = digitsOnly,
                phoneError = error,
                generalErrorMessage = null,
                accountAlreadyRegistered = false,
                accountNotFound = false,
            )
        }
    }

    fun onShopNameChanged(value: String) {
        val error = if (value.isNotBlank() && value.trim().length < 3) "दुकान / फर्म का नाम कम से कम 3 अक्षरों का हो" else null
        _uiState.update { it.copy(shopName = value, shopNameError = error, generalErrorMessage = null) }
    }

    fun onOwnerNameChanged(value: String) {
        val error = if (value.isNotBlank() && value.trim().length < 2) "व्यापारी का नाम कम से कम 2 अक्षरों का हो" else null
        _uiState.update { it.copy(ownerName = value, ownerNameError = error, generalErrorMessage = null) }
    }

    fun onMandiNameChanged(value: String) {
        _uiState.update { it.copy(mandiName = value, mandiNameError = null, generalErrorMessage = null) }
    }


    fun onMpinChanged(value: String) {
        val digitsOnly = value.filter { it.isDigit() }.take(4)
        _uiState.update { s ->
            val confirmErr = if (s.confirmMpin.isNotEmpty() && digitsOnly != s.confirmMpin) "MPIN मेल नहीं खा रहा है" else null
            s.copy(mpin = digitsOnly, confirmMpinError = confirmErr, generalErrorMessage = null)
        }
    }

    fun onOtpChanged(value: String) {
        _uiState.update { it.copy(otpCode = asciiDigits(value).take(6), generalErrorMessage = null) }
    }

    fun onConfirmMpinChanged(value: String) {
        val digitsOnly = value.filter { it.isDigit() }.take(4)
        _uiState.update { s ->
            val confirmErr = if (digitsOnly.isNotEmpty() && digitsOnly != s.mpin) "MPIN मेल नहीं खा रहा है" else null
            s.copy(confirmMpin = digitsOnly, confirmMpinError = confirmErr, generalErrorMessage = null)
        }
    }

    private fun requirePhone(): Boolean {
        if (_uiState.value.isPhoneValid) return true
        _uiState.update {
            it.copy(
                generalErrorMessage = "कृपया सभी आवश्यक विवरण सही से भरें",
                phoneError = "10 अंकों का सही मोबाइल नंबर भरें",
            )
        }
        return false
    }

    private fun showStep(step: AuthStep) {
        _uiState.update {
            it.copy(
                step = step,
                mpin = "",
                confirmMpin = "",
                otpCode = "",
                isLoading = false,
                isSubmitting = false,
                generalErrorMessage = null,
                accountAlreadyRegistered = false,
                accountNotFound = false,
            )
        }
    }

    fun chooseLogin() {
        if (_uiState.value.isLoading || !requirePhone()) return
        pass = null
        pendingMpin = null
        showStep(AuthStep.ENTER_MPIN)
    }

    fun chooseNewShop() {
        if (isClickThrottled() || _uiState.value.isLoading || !requirePhone()) return
        pass = null
        pendingMpin = null
        requestCode(OtpPurpose.SIGNUP)
    }

    fun forgotMpin() {
        if (isClickThrottled() || _uiState.value.isLoading) return
        pass = null
        pendingMpin = null
        requestCode(OtpPurpose.FORGOT_MPIN)
    }

    fun resendCode() {
        val s = _uiState.value
        val purpose = s.otpPurpose ?: return
        if (s.resendInS > 0 || s.isLoading || isClickThrottled()) return
        requestCode(purpose)
    }

    private fun requestCode(purpose: OtpPurpose) {
        val phone = _uiState.value.phoneNumber
        _uiState.update { it.copy(isLoading = true, isSubmitting = false, generalErrorMessage = null, accountNotFound = false) }
        otpJob?.cancel()
        otpJob = viewModelScope.launch {
            authRepository.requestOtp(phone, purpose).fold(
                onSuccess = { sent ->
                    codeSentTo = phone to purpose
                    showOtpStep(purpose, sent.resendAfterS)
                },
                onFailure = { error ->
                    when {
                        // OTP is off on the server: signup works without a code, as before.
                        error is AuthError.OtpUnavailable && purpose == OtpPurpose.SIGNUP -> showStep(AuthStep.NEW_SHOP)
                        // A code sent moments ago is still usable: go back to the code screen.
                        error is AuthError.OtpRateLimited && codeSentTo == phone to purpose ->
                            showOtpStep(purpose, error.retryAfterS)
                        else -> fail(error)
                    }
                },
            )
        }
    }

    private fun showOtpStep(purpose: OtpPurpose, resendAfterS: Int) {
        showStep(AuthStep.OTP)
        _uiState.update { it.copy(otpPurpose = purpose, resendInS = resendAfterS) }
        countdown?.cancel()
        countdown = viewModelScope.launch {
            while (_uiState.value.resendInS > 0) {
                delay(1_000L)
                _uiState.update { it.copy(resendInS = (it.resendInS - 1).coerceAtLeast(0)) }
            }
        }
    }

    fun submitOtp() {
        if (isClickThrottled()) return
        val s = _uiState.value
        val purpose = s.otpPurpose ?: return
        if (s.isLoading) return
        if (!s.isOtpValid) {
            showError("6 अंकों का कोड दर्ज करें")
            return
        }
        _uiState.update { it.copy(isLoading = true, generalErrorMessage = null) }
        otpJob = viewModelScope.launch {
            authRepository.verifyOtp(s.phoneNumber, purpose, s.otpCode).fold(
                onSuccess = { onVerified(it) },
                onFailure = { fail(it) },
            )
        }
    }

    private fun onVerified(verified: OtpPass) {
        pass = verified
        codeSentTo = null
        countdown?.cancel()
        when (verified.purpose) {
            OtpPurpose.SIGNUP -> showStep(AuthStep.NEW_SHOP)
            OtpPurpose.NEW_DEVICE -> {
                val mpin = pendingMpin
                pendingMpin = null
                showStep(AuthStep.ENTER_MPIN)
                if (mpin != null) {
                    _uiState.update { it.copy(mpin = mpin) }
                    login(mpin)
                }
            }
            OtpPurpose.FORGOT_MPIN, OtpPurpose.LEGACY_RESET -> showStep(AuthStep.NEW_MPIN)
        }
    }

    /** ENTER_MPIN: 4 digits, then log in. */
    fun submitMpin() {
        if (isClickThrottled()) return
        val s = _uiState.value
        if (s.isLoading) return
        if (!s.isEnterMpinValid) {
            _uiState.update { it.copy(generalErrorMessage = "कृपया 4 अंकों का MPIN दर्ज करें") }
            return
        }
        login(s.mpin)
    }

    private fun login(mpin: String) {
        val phone = _uiState.value.phoneNumber
        _uiState.update { it.copy(isLoading = true, isSubmitting = true, generalErrorMessage = null) }
        viewModelScope.launch {
            val loginPass = pass?.takeIf { it.purpose == OtpPurpose.NEW_DEVICE }?.token
            authRepository.login(phone, mpin, loginPass).fold(
                onSuccess = { complete(it) },
                onFailure = { error ->
                    if (error is AuthError.PassRequired || error is AuthError.PassRejected) {
                        pass = null
                        pendingMpin = mpin
                        requestCode(OtpPurpose.NEW_DEVICE)
                    } else {
                        fail(error)
                    }
                },
            )
        }
    }

    /** NEW_SHOP: validate shop details + MPIN pair, then sign up. */
    fun submitNewShop() {
        if (isClickThrottled()) return
        val s = _uiState.value
        if (s.isLoading) return
        if (!s.isNewShopValid) {
            _uiState.update {
                it.copy(
                    generalErrorMessage = "कृपया सभी आवश्यक विवरण सही से भरें और 4 अंकों का MPIN दर्ज करके पुष्टि करें",
                    shopNameError = if (s.shopName.trim().length < 3) "फर्म का नाम दर्ज करें" else null,
                    ownerNameError = if (s.ownerName.trim().length < 2) "व्यापारी का नाम दर्ज करें" else null,
                    mandiNameError = if (s.mandiName.isBlank()) "मंडी का नाम लिखें" else null,
                    confirmMpinError = if (s.mpin != s.confirmMpin) "MPIN मेल नहीं खा रहा है" else null,
                )
            }
            return
        }
        _uiState.update { it.copy(isLoading = true, isSubmitting = true, generalErrorMessage = null) }
        viewModelScope.launch {
            val signupPass = pass?.takeIf { it.purpose == OtpPurpose.SIGNUP }?.token
            authRepository.signup(
                s.phoneNumber, s.shopName.trim(), s.ownerName.trim(), s.mandiName.trim(), s.mpin, signupPass,
            ).fold(
                onSuccess = { session ->
                    ttsManager.speak("नमस्ते ${s.ownerName} जी, आपकी फर्म ${s.shopName} का पंजीयन सफल रहा।", isSoundEnabled = true)
                    complete(session)
                },
                onFailure = { error ->
                    if (error is AuthError.PassRequired || error is AuthError.PassRejected) {
                        // The shop fields stay filled; only the MPIN is typed again after the new code.
                        pass = null
                        requestCode(OtpPurpose.SIGNUP)
                    } else {
                        fail(error)
                    }
                },
            )
        }
    }

    /** NEW_MPIN: after forgot-MPIN or a legacy account. */
    fun submitNewMpin() {
        if (isClickThrottled()) return
        val s = _uiState.value
        if (s.isLoading) return
        if (!s.isMpinValid) {
            showError("4 अंकों का नया MPIN दर्ज करके पुष्टि करें")
            return
        }
        val resetPass = pass?.takeIf {
            it.purpose == OtpPurpose.FORGOT_MPIN || it.purpose == OtpPurpose.LEGACY_RESET
        }?.token
        if (resetPass == null) {
            requestCode(OtpPurpose.FORGOT_MPIN)
            return
        }
        _uiState.update { it.copy(isLoading = true, isSubmitting = true, generalErrorMessage = null) }
        viewModelScope.launch {
            authRepository.resetMpin(s.phoneNumber, resetPass, s.mpin).fold(
                onSuccess = { complete(it) },
                onFailure = { error ->
                    if (error is AuthError.PassRequired || error is AuthError.PassRejected) {
                        pass = null
                        requestCode(OtpPurpose.FORGOT_MPIN)
                    } else {
                        fail(error)
                    }
                },
            )
        }
    }

    private fun complete(session: Session) {
        pass = null
        pendingMpin = null
        _uiState.update { it.copy(isLoading = false, isRegistrationComplete = true, completedSession = session) }
    }

    private fun fail(error: Throwable) {
        when (error) {
            is AuthError.MpinInvalid -> {
                _uiState.update { it.copy(mpin = "") }
                showError("MPIN गलत है — ${error.attemptsLeft} कोशिश बाकी")
            }
            is AuthError.AccountLocked -> {
                _uiState.update { it.copy(mpin = "") }
                showError("बहुत ज़्यादा गलत MPIN। 24 घंटे बाद कोशिश करें, या MPIN रीसेट करें।")
            }
            is AuthError.AccountDisabled ->
                backToPhone("यह खाता बंद है — दुकान मालिक से संपर्क करें")
            is AuthError.UnsyncedOtherShop ->
                backToPhone("इस फ़ोन पर दूसरी दुकान की प्रविष्टियाँ अभी सर्वर पर नहीं गईं — पहले उस दुकान से लॉगिन करके सिंक करें")
            is AuthError.AccountNotFound -> {
                backToPhone("इस नंबर पर कोई खाता नहीं है। नई दुकान जोड़ें।")
                _uiState.update { it.copy(accountNotFound = true) }
            }
            is AuthError.PhoneAlreadyRegistered -> {
                backToPhone(null)
                _uiState.update { it.copy(accountAlreadyRegistered = true) }
            }
            is AuthError.OtpInvalid -> {
                _uiState.update { it.copy(otpCode = "") }
                showError("कोड गलत है, ${error.attemptsLeft} कोशिश बाकी")
            }
            is AuthError.OtpExpired -> {
                _uiState.update { it.copy(otpCode = "") }
                showError("कोड की समय सीमा खत्म हो गई। नया कोड मँगाएँ।")
            }
            is AuthError.OtpLocked -> {
                _uiState.update { it.copy(otpCode = "") }
                showError("बहुत ज़्यादा गलत कोड। नया कोड मँगाएँ।")
            }
            is AuthError.OtpRateLimited -> showError(waitMessage(error.retryAfterS))
            is AuthError.OtpDeliveryDown -> showError("व्हाट्सएप पर कोड नहीं भेजा जा सका। थोड़ी देर बाद कोशिश करें।")
            is AuthError.OtpUnavailable -> showError("कोड सेवा अभी चालू नहीं है। सहायता से संपर्क करें।")
            is AuthError.Invalid -> showError("जानकारी जाँचें और दोबारा कोशिश करें")
            is AuthError.Network ->
                showError(if (error.causeMessage.startsWith("HTTP ")) {
                    "सर्वर में समस्या है — थोड़ी देर बाद दोबारा कोशिश करें"
                } else {
                    "नेटवर्क नहीं है — दोबारा कोशिश करें"
                })
            else -> showError("कुछ गड़बड़ हुई — दोबारा कोशिश करें")
        }
    }

    private fun waitMessage(seconds: Int): String =
        if (seconds >= 60) "${(seconds + 59) / 60} मिनट बाद दोबारा कोशिश करें"
        else "${seconds.coerceAtLeast(1)} सेकंड बाद दोबारा कोशिश करें"

    private fun showError(message: String) {
        _uiState.update {
            it.copy(isLoading = false, isSubmitting = false, generalErrorMessage = message, accountAlreadyRegistered = false)
        }
    }

    private fun backToPhone(message: String?) {
        pass = null
        pendingMpin = null
        countdown?.cancel()
        showStep(AuthStep.PHONE)
        _uiState.update {
            it.copy(shopName = "", ownerName = "", mandiName = "", generalErrorMessage = message)
        }
    }

    /** Opens the MPIN step for the phone already on screen. */
    fun goToExistingLogin() {
        if (_uiState.value.isSubmitting) return
        otpJob?.cancel()
        pass = null
        pendingMpin = null
        showStep(AuthStep.ENTER_MPIN)
    }

    fun goBackToPhone() {
        // Fix 4: leaving during login, signup or reset could interrupt the shop switch.
        if (_uiState.value.isSubmitting) return
        otpJob?.cancel()
        backToPhone(null)
    }
}
