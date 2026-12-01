package com.appwork.mandisamiti.ui.sixr

import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.repository.BuyRepository
import com.appwork.mandisamiti.domain.repository.PartyRepository
import com.appwork.mandisamiti.domain.repository.ShopProfileRepository
import com.appwork.mandisamiti.domain.repository.SixRRepository
import com.appwork.mandisamiti.domain.sixr.*
import com.appwork.mandisamiti.domain.parchi.ParchiDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime

sealed interface SixRUiState {
    data object Loading : SixRUiState
    data class Sheet(
        val result: DraftResult,
        val issues: List<SixRIssue>,
        val varieties: List<PortalOption>,
        val fees: Fees?,
    ) : SixRUiState
    data class Working(val step: FillStep) : SixRUiState
    data class Login(
        val captcha: ByteArray?,
        val failed: Boolean,
        val needsOtp: Boolean = false,
        val savedUsername: String = "",
    ) : SixRUiState
    data class PickVariety(val options: List<PortalOption>) : SixRUiState
    data class Review(val review: SixRReview) : SixRUiState
    data class Stopped(val outcome: FillOutcome.Stopped) : SixRUiState
    /** The lot already has a SENT or ISSUED row. */
    data class Existing(val record: SixRRecord) : SixRUiState
    data class Done(val serial: String?, val dryRun: Boolean) : SixRUiState
    data class NotSubmitted(val message: String?) : SixRUiState
    data class CheckResult(val record: SixRRecord, val result: IssuedResult) : SixRUiState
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
    val formPath: String get() = fieldMap.formPath
    private var entry: BuyEntry? = null
    private var farmer: Party? = null
    private var shop: ShopProfile? = null
    private var records: List<SixRRecord> = emptyList()
    private var choices = SheetChoices()
    private var draft: Form6Draft? = null
    private var job: Job? = null
    private var savedUsername: String = ""
    val dryRun = MutableStateFlow(true)
    private val _submitting = MutableStateFlow(false)
    /** True from the confirm tap until the result is stored. Back does nothing meanwhile. */
    val submitting: StateFlow<Boolean> = _submitting.asStateFlow()

    init {
        scope.launch {
            savedUsername = sixR.emandiUsername().orEmpty()
        }
    }

    fun load() {
        scope.launch {
            dryRun.value = sixR.isDryRun()
            val e = buyRepository.getBuyEntryById(entryId) ?: return@launch
            entry = e
            farmer = partyRepository.getPartyById(e.farmerId)
            shop = shopRepository.getShopProfileStream().first()
            records = sixR.stream(shopId).first()
            val existing = sixR.byId(sixRId(entryId, lotId))
            existing?.let {
                choices = SheetChoices(
                    it.tradeMandi, it.sellerDetails, it.sellerMobile, it.district,
                    it.cropCode, it.varietyCode, it.varietyName, it.gradeCode,
                )
            }
            if (existing != null && existing.status != SixRStatus.DRAFT) {
                _state.value = SixRUiState.Existing(existing)
            } else {
                showSheet()
            }
        }
    }

    private var editJob: Job? = null

    fun edit(change: (SheetChoices) -> SheetChoices) {
        choices = change(choices)
        editJob?.cancel()
        editJob = scope.launch { showSheet() }
    }

    private suspend fun showSheet() {
        val e = entry ?: return
        if (e.isVoid || e.isKhaate) {
            draft = null
            _state.value = SixRUiState.Stopped(
                FillOutcome.Stopped(
                    StopReason.NOT_MAPPED,
                    message = "रद्द या खाते पर्ची पर 6R नहीं / No 6R for a void or khaate slip",
                )
            )
            return
        }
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

    private suspend fun loginState(
        failed: Boolean = false,
        needsOtp: Boolean = false,
        username: String? = null,
    ): SixRUiState.Login {
        val resolvedUsername = username ?: sixR.emandiUsername().orEmpty().also { savedUsername = it }
        return SixRUiState.Login(
            captcha = if (needsOtp) null else machine.loginCaptcha(),
            failed = failed,
            needsOtp = needsOtp,
            savedUsername = resolvedUsername,
        )
    }

    private suspend fun show(outcome: FillOutcome) {
        _state.value = when (outcome) {
            FillOutcome.NeedLogin -> loginState()
            is FillOutcome.PickVariety -> SixRUiState.PickVariety(outcome.options)
            is FillOutcome.AwaitCaptcha -> SixRUiState.Review(outcome.review)
            is FillOutcome.Stopped -> SixRUiState.Stopped(outcome)
        }
    }

    fun login(username: String, password: String, captcha: String) {
        if (job?.isActive == true) return
        job = scope.launch {
            val trimmedUsername = username.trim()
            if (trimmedUsername.isNotBlank()) {
                sixR.setEmandiUsername(trimmedUsername)
                savedUsername = trimmedUsername
            }
            _state.value = SixRUiState.Working(FillStep.SESSION)
            val outcome = machine.login(trimmedUsername, password, captcha)
            job = null
            when (outcome) {
                LoginOutcome.LOGGED_IN -> retry()
                LoginOutcome.NEEDS_OTP -> _state.value = SixRUiState.Login(
                    captcha = null,
                    failed = false,
                    needsOtp = true,
                    savedUsername = trimmedUsername,
                )
                LoginOutcome.FAILED -> _state.value = SixRUiState.Login(
                    captcha = machine.loginCaptcha(),
                    failed = true,
                    needsOtp = false,
                    savedUsername = trimmedUsername,
                )
            }
        }
    }

    /** Continues what the login interrupted: the result check for a SENT row, else the fill. */
    fun retry() {
        scope.launch {
            if (sixR.byId(sixRId(entryId, lotId))?.status == SixRStatus.SENT) checkResult() else fill()
        }
    }

    fun pickVariety(option: PortalOption) {
        val d = draft ?: return
        choices = choices.copy(varietyCode = option.value, varietyName = option.label)
        draft = d.copy(varietyCode = option.value, varietyName = option.label)
        fill()
    }

    fun confirm(captcha: String) {
        val review = (_state.value as? SixRUiState.Review)?.review ?: return
        if (job?.isActive == true) return
        val d = review.draft
        val id = sixRId(entryId, lotId)
        _state.value = SixRUiState.Working(FillStep.READ_BACK)
        _submitting.value = true
        job = scope.launch {
            var checkNext = false
            try {
                if (isLocked()) return@launch
                val outcome = machine.submit(d, captcha, sixR.isDryRun(), today()) {
                    sixR.markSent(id, review.mandiFeePaisa, review.cessPaisa)
                }
                when (outcome) {
                    SubmitOutcome.DryRun -> _state.value = SixRUiState.Done(serial = null, dryRun = true)
                    SubmitOutcome.NeedLogin -> _state.value = loginState()
                    is SubmitOutcome.Blocked -> _state.value =
                        SixRUiState.Stopped(FillOutcome.Stopped(outcome.reason, outcome.fields))
                    is SubmitOutcome.Issued -> {
                        sixR.markIssued(id, outcome.serial)
                        _state.value = SixRUiState.Done(outcome.serial, dryRun = false)
                    }
                    is SubmitOutcome.Rejected -> {
                        sixR.returnToDraft(id)
                        _state.value = SixRUiState.NotSubmitted(outcome.message)
                    }
                    SubmitOutcome.SuccessWithoutSerial, SubmitOutcome.Unknown -> {
                        val row = sixR.byId(id) ?: return@launch
                        _state.value = SixRUiState.Existing(row)
                        checkNext = outcome == SubmitOutcome.SuccessWithoutSerial
                    }
                }
            } finally {
                _submitting.value = false
            }
            if (checkNext) {
                job = null
                checkResult()
            }
        }
    }

    fun checkResult() {
        if (job?.isActive == true) return
        job = scope.launch {
            val record = sixR.byId(sixRId(entryId, lotId)) ?: return@launch
            if (record.status != SixRStatus.SENT) return@launch
            _state.value = SixRUiState.Working(FillStep.SESSION)
            val day = Instant.fromEpochMilliseconds(record.sentAt ?: record.updatedAt)
                .toLocalDateTime(SIXR_TIME_ZONE).date
            val used = sixR.stream(shopId).first().mapNotNull { it.serialNumber }.toSet()
            _state.value = when (val result = machine.findIssued(record, day, used)) {
                IssuedResult.NeedLogin -> loginState()
                else -> SixRUiState.CheckResult(record, result)
            }
        }
    }

    fun markIssuedByUser(serial: String) {
        scope.launch {
            val id = sixRId(entryId, lotId)
            // ISSUED too: a sync pull may have issued the row while the user was reading the portal.
            val status = sixR.byId(id)?.status
            if (serial.isBlank() || (status != SixRStatus.SENT && status != SixRStatus.ISSUED)) return@launch
            sixR.markIssued(id, serial.trim())
            _state.value = SixRUiState.Done(serial.trim(), dryRun = false)
        }
    }

    fun markNotIssuedByUser() {
        scope.launch {
            val id = sixRId(entryId, lotId)
            if (sixR.byId(id)?.status != SixRStatus.SENT) return@launch
            sixR.returnToDraft(id)
            showSheet()
        }
    }

    fun backToSheet() {
        if (_submitting.value) return
        job?.cancel()
        scope.launch { showSheet() }
    }
}
