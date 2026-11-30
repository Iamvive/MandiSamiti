# eMandi 6R, phase 3: confirm, result check, tests, close-out

Read [the index](2026-11-30-emandi-6r.md) first. Phases 1 and 2 must be done. Nothing in this phase allows a real filing.

---

### Task 11: Confirm and result

**Files:** Modify `DOMAIN/sixr/FillStateMachine.kt`, `UI/ui/sixr/SixRViewModel.kt`, `UI/ui/sixr/SixRScreen.kt`

**Interfaces:**
- Produces: `SubmitOutcome`, `FillStateMachine.submit(draft, captcha, dryRun, today, markSent)`.

- [ ] **Step 1: Add the outcome type** above the class:

```kotlin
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
```

- [ ] **Step 2: Add to `FillStateMachine`.** Declare `private var confirmUsed = false` next to `private var crop`, and set `confirmUsed = false` as the first line inside the `try` block of `fill` (after the unmapped check). Add imports for `CancellationException` and `LocalDate`.

```kotlin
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
```

- [ ] **Step 3: ViewModel.** Add states `data class Done(val serial: String?, val dryRun: Boolean) : SixRUiState` and `data class NotSubmitted(val message: String?) : SixRUiState`. Add:

```kotlin
fun confirm(captcha: String) {
    val review = (_state.value as? SixRUiState.Review)?.review ?: return
    if (job?.isActive == true) return
    val d = review.draft
    val id = sixRId(entryId, lotId)
    _state.value = SixRUiState.Working(FillStep.READ_BACK)
    job = scope.launch {
        if (isLocked()) return@launch
        val outcome = machine.submit(d, captcha, sixR.isDryRun(), today()) {
            sixR.markSent(id, review.mandiFeePaisa, review.cessPaisa)
        }
        when (outcome) {
            SubmitOutcome.DryRun -> _state.value = SixRUiState.Done(serial = null, dryRun = true)
            SubmitOutcome.NeedLogin -> _state.value = SixRUiState.Login(machine.loginCaptcha(), failed = false)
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
                if (outcome == SubmitOutcome.SuccessWithoutSerial) { job = null; checkResult() }
            }
        }
    }
}
```

`checkResult()` arrives in Task 12. Add an empty `fun checkResult() {}` now and replace it there.

Make `backToSheet()` do nothing while the state is `Working` after confirm: add a `private var submitting = false`, set it around `machine.submit`, and return early from `backToSheet` when true.

- [ ] **Step 4: Screen.**
  - Review: replace the phase 2 note with the button "जारी करें / Issue", enabled when the captcha field is not blank. It opens an `AlertDialog` titled "6R जारी करें?" / "Issue 6R?" showing seller, crop, weight, rate, total. When dry run is on add "ड्राई रन: कुछ जमा नहीं होगा / Dry run: nothing will be submitted". Buttons "हाँ / Yes" (calls `confirm`) and "नहीं / No". Read the dry-run flag into the ViewModel's `val dryRun = MutableStateFlow(true)`, loaded in `load()`.
  - Done: dry run shows "ड्राई रन पूरा / Dry run complete"; otherwise "6R जारी हुआ / 6R issued" with the serial in large text.
  - NotSubmitted: "6R जारी नहीं हुआ / 6R was not issued", the portal message if any, button "फिर भरें / Fill again".
  - While `submitting`, the back handler does nothing.

- [ ] **Step 5: Check** `./gradlew jvmTest :composeApp:assembleStagingDebug`. Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 6: Commit** `git add core-domain composeApp && git commit -m "feat(6r): confirm with dry run and result handling"`

---

### Task 12: Check result, pending list, dry-run switch

**Files:**
- Modify: `DOMAIN/sixr/FillStateMachine.kt`, `UI/ui/sixr/SixRViewModel.kt`, `UI/ui/sixr/SixRScreen.kt`, `UI/App.kt`, `UI/ui/home/HomeScreen.kt`, `UI/ui/dashboard/DashboardScreen.kt`, `UI/ui/settings/SettingsScreen.kt`
- Create: `UI/ui/sixr/PendingSixRScreen.kt`

- [ ] **Step 1: Issued-list search** in `FillStateMachine.kt`:

```kotlin
data class IssuedSlip(val serial: String, val crop: String, val weight: String, val rate: String, val matches: Boolean)

sealed interface IssuedResult {
    data object NeedLogin : IssuedResult
    data object NotMapped : IssuedResult
    data object Failed : IssuedResult
    data class Found(val slips: List<IssuedSlip>) : IssuedResult
}
```

```kotlin
/** Read only. Lists the vouchers of the sent day that no other row has claimed, matching ones first. */
suspend fun findIssued(record: SixRRecord, date: LocalDate, usedSerials: Set<String>): IssuedResult {
    if (!map.isIssuedMapped) return IssuedResult.NotMapped
    val m = map.issued
    return try {
        page.takeAlert()
        if (!page.open(map.issuedPath)) return IssuedResult.Failed
        if (!page.currentPath().equals(map.issuedPath, ignoreCase = true)) return IssuedResult.NeedLogin
        val day = "${date.dayOfMonth.toString().padStart(2, '0')}/${date.monthNumber.toString().padStart(2, '0')}/${date.year}"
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
```

- [ ] **Step 2: ViewModel.** Add state `data class CheckResult(val record: SixRRecord, val result: IssuedResult) : SixRUiState` and replace the empty `checkResult()`:

```kotlin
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
            IssuedResult.NeedLogin -> SixRUiState.Login(machine.loginCaptcha(), failed = false)
            else -> SixRUiState.CheckResult(record, result)
        }
    }
}

fun markIssuedByUser(serial: String) {
    scope.launch {
        val id = sixRId(entryId, lotId)
        if (sixR.byId(id)?.status != SixRStatus.SENT) return@launch
        sixR.markIssued(id, serial)
        _state.value = SixRUiState.Done(serial, dryRun = false)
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
```

`showSheet()` needs `entry` loaded: in `load()`, assign `entry`, `farmer`, `shop`, `records` before the status check (it already does). After a login that started from check result, call `checkResult()` instead of `fill()`: in `login`, read the row and choose `checkResult()` when it is `SENT`.

- [ ] **Step 3: Screen.** `Existing` with `SENT` gets the button "नतीजा जांचें / Check result". `CheckResult`:
  - `Found` with slips: one card per slip (serial, crop, weight, rate); matching slips are labelled "मेल खाता / Matches". Button "यही है / This is it" asks once more in a dialog, then `markIssuedByUser(serial)`.
  - `Found` empty: "कोई वाउचर नहीं मिला / No voucher found".
  - `NotMapped`: "सूची अपने आप नहीं पढ़ी जा सकती, पोर्टल में देखें / The list cannot be read yet, check it on the portal", with a serial text field and "यही है / This is it".
  - `Failed`: "सूची नहीं खुली / The list did not load".
  - Always: "फिर जांचें / Check again", "जारी नहीं हुआ / Not issued" (dialog: "पोर्टल में देख लिया कि वाउचर नहीं बना? / Checked on the portal that no voucher exists?"), and the Show portal toggle. Nothing changes without a tap.

- [ ] **Step 4: Vacated entries.** In `SixRViewModel.load()`, if the entry is void or khaate and the row is not `SENT` or `ISSUED`, show `Stopped(FillOutcome.Stopped(StopReason.NOT_MAPPED, message = "रद्द या खाते पर्ची पर 6R नहीं / No 6R for a void or khaate slip"))`, and in the screen show `message` whenever it is not null.

- [ ] **Step 5: `PendingSixRScreen.kt`.** Signature `PendingSixRScreen(shopId, buyRepository, partyRepository, sixRRepository, isEnglish, onOpen: (entryId: String, lotId: String) -> Unit, onBack)`. Collect `buyRepository.getBuyEntriesStream(shopId)`, `partyRepository.getPartiesStream(shopId)` and `sixRRepository.stream(shopId)`. Keep `var date` (default `ParchiDate.today(Clock.System.now(), SIXR_TIME_ZONE)`). Items: `PendingSixR.compute(entries, rows, date)` in a `LazyColumn`. Header "बाकी 6R / Pending 6R". A date chip opens a Material 3 `DatePickerDialog` (follow `ui/register/DrawerDatePickerSheet.kt`), no future dates. Each card: farmer name (`parties` by `entry.farmerId`, else the raw id), crop, quintal, rate, and "जारी करें / Issue" or "नतीजा जांचें / Check result". Empty state: "इस दिन का कोई 6R बाकी नहीं / No pending 6R for this day".

- [ ] **Step 6: Navigation and Home.** In `App.kt` add `data object SixRPending : Screen` (`PendingSixR` is already the domain object), back target `Screen.Home`, and its `when` branch with `MandiBackHandler`; `onOpen` goes to `Screen.SixR(entryId, lotId, Screen.SixRPending)`. In the Home branch compute

```kotlin
val homeBuys by remember(shopId) { buyRepo.getBuyEntriesStream(shopId!!) }.collectAsState(initial = emptyList())
val homeSixR by remember(shopId) { sixRRepo.stream(shopId!!) }.collectAsState(initial = emptyList())
val pendingSixR = PendingSixR.compute(homeBuys, homeSixR, ParchiDate.today(Clock.System.now(), SIXR_TIME_ZONE)).size
```

  Pass `pendingSixRCount` and `onOpenPendingSixR` through `HomeScreen` to `DashboardScreen` (defaults `0` and `{}`). In `DashboardScreen` add one full-width card in the same style as its neighbours: "बाकी 6R: N / Pending 6R: N". Show it even at 0, so older days stay reachable.

- [ ] **Step 7: Dry-run switch.** Add `sixRDryRun: Boolean = true` and `onSixRDryRunChange: (Boolean) -> Unit = {}` to `SettingsScreen` and pass them through `HomeScreen`. Row "6R ड्राई रन / 6R dry run", caption "चालू: कुछ जमा नहीं होता, सिर्फ़ इस फ़ोन पर / On: nothing is submitted, this phone only", with a `Switch`. Turning it off opens a dialog: "बंद करने पर असली वाउचर बनेगा / With this off, a real voucher will be filed", buttons "बंद करें / Turn off" and "रहने दें / Keep on". In `App.kt` hold the value in state, load it with `sixRRepo.isDryRun()` and write it with `setDryRun`.

- [ ] **Step 8: Check** `./gradlew jvmTest :composeApp:assembleStagingDebug`. Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 9: Commit** `git add core-domain composeApp && git commit -m "feat(6r): check result, pending list and dry-run switch"`
- [ ] **Step 10: Report phase 3 and ask Vivek whether the flow is final.** Task 13 starts only after yes.

---

### Task 13: Tests (after Vivek says the flow is final)

If a test fails, fix the code, not the expectation, and say what was wrong.

**Files:** Create `core-domain/src/commonTest/kotlin/com/appwork/mandisamiti/domain/sixr/SixRRulesTest.kt`, `.../sixr/FillStateMachineTest.kt`, `core-domain/src/jvmTest/kotlin/com/appwork/mandisamiti/domain/sixr/BundledFieldMapTest.kt`, `core-data/src/jvmTest/kotlin/com/appwork/mandisamiti/data/SixRRepositoryTest.kt`, `backend/tests/test_six_r.py`, `automations/emandi-form6/engine-test/package.json`, `.../engine.test.mjs`

- [ ] **Step 1: `SixRRulesTest.kt`**

```kotlin
class SixRRulesTest {
    private val today = LocalDate(2026, 11, 30)
    private val noon = 1_796_020_200_000L // 2026-11-30 12:00 IST
    private val lot = BuyCropLot(id = "l1", cropName = "गेहूं", totalWeightGrams = 1_000_000, ratePaisaPerQuintal = 242_500)
    private val entry = BuyEntry(
        id = "b1", shopId = "s1", farmerId = "रामू", commodityId = "गेहूं", entryDate = noon,
        bagsCount = 20, weightPerBagGrams = 50_000, extraWeightGrams = 0, totalWeightGrams = 1_000_000,
        ratePaisaPerQuintal = 242_500, commissionBps = 0, labourPerBagPaisa = 0, advancePaidPaisa = 0,
        grossPaisa = 2_425_000, commissionPaisa = 0, labourPaisa = 0, netPayablePaisa = 2_425_000,
        vehicleNumber = "+91 90000 00001", createdAt = noon, updatedAt = noon,
    )

    private fun build(choices: SheetChoices = SheetChoices(), last: LastChoices = LastChoices(), saved: Boolean = false) =
        Form6DraftBuilder.build(lot, entry, null, null, last, choices, today, saved)

    @Test fun builderListsMissingFieldsAndSkipsUnsavedVariety() {
        val r = build()
        assertEquals(setOf(SixRField.DISTRICT, SixRField.CROP, SixRField.GRADE), r.missing)
        assertEquals("9000000001", r.draft.sellerMobile)
        assertEquals(DEFAULT_TRADE_MANDI, r.draft.tradeMandi)
    }

    @Test fun reusedVarietyIsDroppedWhenCropCodeChanges() {
        val last = LastChoices("6", "OT/1", "Local", "4", "Mathura")
        assertEquals("OT/1", build(last = last).draft.varietyCode)
        assertEquals("", build(SheetChoices(cropCode = "1"), last, saved = true).draft.varietyCode)
    }

    @Test fun validatorChecksLimits() {
        val ok = build(SheetChoices(district = "Mathura", cropCode = "6", gradeCode = "4")).draft
        assertTrue(Form6Validator.validate(ok, today, null).isEmpty())
        val bad = ok.copy(weightGrams = 40_000_001, ratePaisaPerQuintal = 9, sellerMobile = "123")
        assertEquals(
            setOf(SixRField.WEIGHT, SixRField.RATE, SixRField.MOBILE),
            Form6Validator.validate(bad, today, null).map { it.field }.toSet(),
        )
        val range = CropCache(minRatePaisa = 250_000, maxRatePaisa = 300_000)
        assertEquals(SixRField.RATE, Form6Validator.validate(ok, today, range).single().field)
    }

    @Test fun feesRoundHalfUpAndApplyReductions() {
        val c = CropCache(feeBps = 100, cessBps = 50)
        assertEquals(Fees(2_425_000, 24_250, 12_125), Form6Fees.calculate(1_000_000, 242_500, c))
        assertEquals(0, Form6Fees.calculate(1_000_000, 242_500, c.copy(directLicense = true))!!.cessPaisa)
        assertEquals(Fees(2_425_000, 18_188, 0), Form6Fees.calculate(1_000_000, 242_500, c.copy(upMandiSthal = true)))
        assertNull(Form6Fees.calculate(1_000_000, 242_500, null))
    }

    @Test fun decimalsParseAndPrint() {
        assertEquals(12_345_650, parseScaled("1,23,456.5", 2))
        assertEquals(101, parseScaled("1.005", 2))
        assertNull(parseScaled("abc", 2))
        assertEquals("10.5", formatScaled(1_050_000, 5))
    }

    @Test fun pendingKeepsSentOnEveryDateEvenWhenVoid() {
        val sent = SixRRecord(sixRId("b1", "b1"), "s1", "b1", "b1", "रामू", status = SixRStatus.SENT)
        val other = LocalDate(2026, 11, 1)
        assertEquals(1, PendingSixR.compute(listOf(entry), emptyList(), today).size)
        assertEquals(0, PendingSixR.compute(listOf(entry), emptyList(), other).size)
        assertEquals(1, PendingSixR.compute(listOf(entry.copy(isVoid = true)), listOf(sent), other).size)
        assertEquals(0, PendingSixR.compute(listOf(entry), listOf(sent.copy(status = SixRStatus.ISSUED)), today).size)
    }

    @Test fun fieldMapRejectsUnsafeContent() {
        val good = FieldMap.bundled()
        val json = Json { encodeDefaults = true }
        fun parsed(map: FieldMap) = FieldMap.parse(json.encodeToString(map))
        assertNotNull(parsed(good))
        assertNull(parsed(good.copy(css = "a { background: URL(x) }")))
        assertNull(parsed(good.copy(css = "@import 'x';")))
        assertNull(parsed(good.copy(css = "a { b: u\\72l(x) }")))
        assertNull(parsed(good.copy(formPath = "//evil.example/x")))
        assertNull(parsed(good.copy(schemaVersion = 2)))
        assertNull(parsed(good.copy(fillOrder = good.fillOrder.reversed())))
        assertFalse(isAllowedPortalUrl("https://emandi.up.gov.in.evil.example/"))
        assertFalse(isAllowedPortalUrl("http://emandi.up.gov.in/"))
    }
}
```

If `noon` does not fall on 30 Nov 2026 in IST, compute it with `LocalDateTime(2026, 11, 30, 12, 0).toInstant(SIXR_TIME_ZONE).toEpochMilliseconds()`.

- [ ] **Step 2: `FillStateMachineTest.kt`**

```kotlin
class FillStateMachineTest {
    private class FakePage(var path: String = "/Traders/add_six_r") : PortalPage {
        val values = mutableMapOf<String, String>()
        var missing = emptyList<String>()
        var confirms = 0
        var confirmResult = true
        var alert: String? = null
        var body = ""
        override suspend fun open(path: String) = true
        override suspend fun currentPath() = path
        override suspend fun check(targets: List<PortalTarget>) = missing
        override suspend fun set(name: String, value: String): Boolean {
            values[name] = value
            if (name == "crop_rate") {
                values["crop_amount"] = "24250"; values["mandi_fees"] = "242.50"
                values["development_cess"] = "121.25"; values["total_amount"] = "363.75"
            }
            return true
        }
        override suspend fun options(name: String) = listOf(PortalOption("OT/1", "Local"))
        override suspend fun read(names: List<String>) = names.mapNotNull { n -> values[n]?.let { n to it } }.toMap()
        override suspend fun click(selector: String, forbidden: List<String>) = true
        override suspend fun exists(selector: String) = true
        override suspend fun text() = body
        override suspend fun rows(rowSelector: String) = emptyList<List<String>>()
        override suspend fun captchaImage(selector: String) = byteArrayOf(1)
        override suspend fun confirm(saveSelector: String, yesSelector: String, timeoutMs: Long): Boolean {
            confirms++
            return confirmResult
        }
        override fun takeAlert() = alert.also { alert = null }
    }

    private val base = FieldMap.bundled()
    private val map = base.copy(
        fields = base.fields.copy(grade = "grade"), captchaImage = "#c",
        confirm = ConfirmMap("#save", "#yes"),
        result = ResultMap("Serial (\\d+)", "", listOf("wrong captcha")),
    )
    private val today = LocalDate(2026, 11, 30)
    private val draft = Form6Draft(
        "b", "l", "f", "Mathura Mandi", today, "Test, Mathura", "9000000001", "Mathura",
        "गेहूं", "6", "OT/1", "Local", "4", 1_000_000, 242_500,
    )

    private fun machine(page: FakePage) = FillStateMachine(page, map, { _, _ -> })

    @Test fun fillStopsAtCaptchaWithoutConfirming() = runTest {
        val page = FakePage()
        assertIs<FillOutcome.AwaitCaptcha>(machine(page).fill(draft))
        assertEquals("t", page.values["trader_type"])
        assertEquals(0, page.confirms)
    }

    @Test fun missingControlFillsNothing() = runTest {
        val page = FakePage().apply { missing = listOf("crop_qty") }
        val out = assertIs<FillOutcome.Stopped>(machine(page).fill(draft))
        assertEquals(StopReason.FORM_CHANGED, out.reason)
        assertTrue(page.values.isEmpty())
    }

    @Test fun redirectAsksForLogin() = runTest {
        assertEquals(FillOutcome.NeedLogin, machine(FakePage(path = "/Account/Login")).fill(draft))
    }

    @Test fun unknownVarietyShowsLiveList() = runTest {
        assertIs<FillOutcome.PickVariety>(machine(FakePage()).fill(draft.copy(varietyCode = "gone")))
    }

    @Test fun dryRunNeverMarksOrClicks() = runTest {
        val page = FakePage()
        val m = machine(page).also { it.fill(draft) }
        var marked = false
        assertEquals(SubmitOutcome.DryRun, m.submit(draft, "abc", true, today) { marked = true })
        assertFalse(marked)
        assertEquals(0, page.confirms)
        assertNull(page.values["DNTCaptchaInputText"])
    }

    @Test fun confirmRunsOnceAndMarksSentFirst() = runTest {
        val page = FakePage().apply { confirmResult = false }
        val m = machine(page).also { it.fill(draft) }
        var confirmsWhenMarked = -1
        assertEquals(SubmitOutcome.Unknown, m.submit(draft, "abc", false, today) { confirmsWhenMarked = page.confirms })
        assertEquals(SubmitOutcome.Unknown, m.submit(draft, "abc", false, today) {})
        assertEquals(0, confirmsWhenMarked)
        assertEquals(1, page.confirms)
    }

    @Test fun serialAndRejectionAreRecognised() = runTest {
        val ok = FakePage().apply { body = "Serial 42" }
        val a = machine(ok).also { it.fill(draft) }
        assertEquals(SubmitOutcome.Issued("42"), a.submit(draft, "abc", false, today) {})
        val no = FakePage().apply { body = "wrong captcha" }
        val b = machine(no).also { it.fill(draft) }
        assertIs<SubmitOutcome.Rejected>(b.submit(draft, "abc", false, today) {})
    }

    @Test fun changedPageValueBlocksConfirm() = runTest {
        val page = FakePage()
        val m = machine(page).also { it.fill(draft) }
        page.values["crop_rate"] = "1"
        assertIs<SubmitOutcome.Blocked>(m.submit(draft, "abc", false, today) {})
        assertEquals(0, page.confirms)
    }
}
```

- [ ] **Step 3: `BundledFieldMapTest.kt`**

```kotlin
class BundledFieldMapTest {
    @Test fun bundledCopyMatchesBackendFile() {
        val server = java.io.File("../backend/app/emandi_fieldmap.json").readText()
        assertEquals(Json.parseToJsonElement(server), Json.parseToJsonElement(BUNDLED_FIELDMAP_JSON))
    }
}
```

- [ ] **Step 4: `SixRRepositoryTest.kt`** (if `core-data` has no `jvmTest` source set, add `implementation(libs.sqldelight.sqlite.driver)` to it in `core-data/build.gradle.kts`)

```kotlin
class SixRRepositoryTest {
    private val draft = Form6Draft(
        "b", "l", "f", "M", LocalDate(2026, 11, 30), "S", "9000000001", "D",
        "गेहूं", "6", "OT/1", "Local", "4", 1_000_000, 242_500,
    )

    private fun repo(): OfflineFirstSixRRepository {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        return OfflineFirstSixRRepository(AppDatabase(driver))
    }

    @Test fun sentAndIssuedRowsAreNotOverwrittenByADraft() = runTest {
        val r = repo()
        val id = r.saveDraft("s", draft).id
        r.markSent(id, 1, 2)
        assertEquals(SixRStatus.SENT, r.saveDraft("s", draft.copy(weightGrams = 1)).status)
        r.markIssued(id, "42")
        assertFailsWith<IllegalStateException> { r.returnToDraft(id) }
        assertEquals("42", r.byId(id)?.serialNumber)
    }

    @Test fun dryRunIsOnByDefault() = runTest {
        val r = repo()
        assertTrue(r.isDryRun())
        r.setDryRun(false)
        assertFalse(r.isDryRun())
    }

    @Test fun migration16CreatesTheTables() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.migrate(driver, 16, AppDatabase.Schema.version)
        assertNull(AppDatabase(driver).appDatabaseQueries.getSixRById("x").executeAsOneOrNull())
    }
}
```

- [ ] **Step 5: `backend/tests/test_six_r.py`**

```python
import pytest

pytestmark = pytest.mark.asyncio


def _row(status, revision, **extra):
    return {"id": "b1:l1", "buy_entry_id": "b1", "lot_id": "l1", "status": status, "revision": revision, **extra}


async def _push(client, headers, row):
    res = await client.post("/api/v1/sync/push", json={"six_r_entries": [row]}, headers=headers)
    assert res.status_code == 200
    assert res.json()["synced_six_r_entries"] == ["b1:l1"]


async def _pulled(client, headers):
    res = await client.get("/api/v1/sync/pull?after_seq=0", headers=headers)
    return res.json()["six_r_entries"][0]


async def test_issued_cannot_move_back(client, auth_headers):
    await _push(client, auth_headers, _row("ISSUED", 2, serial_number="42"))
    await _push(client, auth_headers, _row("DRAFT", 9))
    assert (await _pulled(client, auth_headers))["status"] == "ISSUED"


async def test_sent_returns_to_draft_only_with_newer_revision(client, auth_headers):
    await _push(client, auth_headers, _row("SENT", 3))
    await _push(client, auth_headers, _row("DRAFT", 2))
    assert (await _pulled(client, auth_headers))["status"] == "SENT"
    await _push(client, auth_headers, _row("DRAFT", 4))
    assert (await _pulled(client, auth_headers))["status"] == "DRAFT"


async def test_older_issued_push_still_wins(client, auth_headers):
    await _push(client, auth_headers, _row("DRAFT", 5))
    await _push(client, auth_headers, _row("ISSUED", 3, serial_number="42"))
    row = await _pulled(client, auth_headers)
    assert (row["status"], row["serial_number"], row["revision"]) == ("ISSUED", "42", 6)


async def test_other_shop_cannot_see_or_change(client, auth_headers, other_shop_headers):
    await _push(client, auth_headers, _row("SENT", 3))
    res = await client.post("/api/v1/sync/push", json={"six_r_entries": [_row("ISSUED", 9)]}, headers=other_shop_headers)
    assert res.json()["synced_six_r_entries"] == []
    pulled = await client.get("/api/v1/sync/pull?after_seq=0", headers=other_shop_headers)
    assert pulled.json()["six_r_entries"] == []


async def test_fieldmap_needs_login(client, auth_headers):
    assert (await client.get("/api/v1/emandi/fieldmap")).status_code in (401, 403)
    res = await client.get("/api/v1/emandi/fieldmap", headers=auth_headers)
    assert res.json()["schemaVersion"] == 1
```

Use the same asyncio marking as the neighbouring test files.

- [ ] **Step 6: engine.js tests.** `package.json`:

```json
{ "private": true, "type": "module", "scripts": { "test": "node --test" }, "devDependencies": { "jsdom": "25.0.1" } }
```

`engine.test.mjs`:

```javascript
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { JSDOM } from 'jsdom';

const root = new URL('../../../', import.meta.url);
const engine = readFileSync(new URL('composeApp/src/androidMain/assets/emandi/engine.js', root), 'utf8');
const map = JSON.parse(readFileSync(new URL('backend/app/emandi_fieldmap.json', root), 'utf8'));

function load(html) {
  const dom = new JSDOM(html, { runScripts: 'outside-only' });
  dom.window.eval(engine);
  return dom.window;
}

test('set fills inputs, selects and radios and fires change', () => {
  const w = load(`<input name="a"><select name="s"><option value="6">x</option></select>
    <input type="radio" name="r" value="d" checked><input type="radio" name="r" value="t">`);
  let changes = 0;
  w.document.addEventListener('change', () => changes++);
  assert.equal(w.__emandi.set('a', '10'), true);
  assert.equal(w.__emandi.set('s', '6'), true);
  assert.equal(w.__emandi.set('s', '99'), false);
  assert.equal(w.__emandi.set('r', 't'), true);
  assert.equal(JSON.stringify(w.__emandi.read(['a', 's', 'r'])), '{"a":"10","s":"6","r":"t"}');
  assert.ok(changes >= 3);
});

test('check lists missing names and options', () => {
  const w = load('<select name="s"><option value="1">x</option></select>');
  const missing = w.__emandi.check([{ name: 's', option: '1' }, { name: 's', option: '2' }, { name: 'z', option: null }]);
  assert.equal(JSON.stringify(missing), '["s=2","z"]');
});

test('click refuses a forbidden element and hidden elements', () => {
  const w = load('<button id="save" class="b">s</button><button id="h" style="display:none">h</button>');
  assert.equal(w.__emandi.click('.b', ['#save']), false);
  assert.equal(w.__emandi.click('#h', []), false);
});

const blank = new URL('./pages/six_r_blank.html', import.meta.url);
test('captured form still has every mapped control', { skip: !existsSync(blank) }, () => {
  const w = load(readFileSync(blank, 'utf8'));
  const f = map.fields;
  const names = [f.tradeMandi, f.date, f.sellerDetails, f.sellerMobile, f.traderType, f.crop, f.variety,
    f.grade, f.weight, f.rate, f.amount, f.mandiFee, f.cess, f.total, f.captcha].filter(Boolean);
  assert.equal(JSON.stringify(w.__emandi.check(names.map((name) => ({ name, option: null })))), '[]');
});
```

Add `automations/emandi-form6/engine-test/node_modules/` to `.gitignore`.

- [ ] **Step 7: Run all**

```bash
./gradlew jvmTest
cd backend && pytest && cd ..
cd automations/emandi-form6/engine-test && npm install && npm test && cd ../../..
```

Expected: all pass, 0 failures. The captured-page test is skipped only if Task 7 has not happened; say so.

- [ ] **Step 8: Commit** `git add core-domain core-data backend/tests automations/emandi-form6 .gitignore && git commit -m "test(6r): rules, state machine, repository, sync guard and engine.js"`

---

### Task 14: Device check and close-out

- [ ] **Step 1: Build and install** `./gradlew :composeApp:installStagingDebug` on Redmi `d93c743`, staging API, **dry run on**.
- [ ] **Step 2: Check in light and dark theme**, with real taps and Vivek logging in: receipt entry points; sheet with a reused variety marked; login; variety picker on a new crop; fill to review; fee comparison; confirm dialog ends in "Dry run complete" and the portal's Save was not clicked; row stays draft; pending list today and an earlier date; Home count; settings switch and its warning (leave it on); Show portal is readable at phone width; no sideways scroll; sign-out then reopen asks for portal login. Check result cannot be reached in dry run: say it is covered by tests only. Delete temporary screenshots.
- [ ] **Step 3: Check logs** `adb logcat -d | grep -ciE "captcha|password|RequestVerificationToken"` and inspect any hit without pasting values.
- [ ] **Step 4: Record.** Append to `PROGRESS.md` (date, agent, what changed, commands and results, what is unverified). Update `emandi-6r-autofill` in `FEATURES.json`: `passing` only with a dated `d93c743` check; otherwise `failing` with the gaps. A real filing has not happened unless Vivek approved one, so name it as unverified. Update your rows in `docs/STATUS.md`.
- [ ] **Step 5: Commit** `git add PROGRESS.md FEATURES.json docs/STATUS.md && git commit -m "docs(6r): device check evidence"`
- [ ] **Step 6: Ask Vivek** before pushing and opening the pull request. The pull request needs a plain-English summary and the flow diagram from the plan index.
