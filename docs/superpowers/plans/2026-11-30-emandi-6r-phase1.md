# eMandi 6R, phase 1: data, rules, field map, sync

Read [the index](2026-11-30-emandi-6r.md) first (constraints and path short names).

---

### Task 1: Models and draft builder

**Files:** Create `DOMAIN/sixr/SixRModels.kt`, `DOMAIN/sixr/Form6Draft.kt`

Leave the receipt's private `extractLots` as it is: the receipt shows nothing for old entries, while 6R treats them as one lot.

**Interfaces:**
- Consumes: `BuyEntry`, `BuyCropLot`, `Party`, `ShopProfile` (`DOMAIN/model`). Lots are a JSON list in `BuyEntry.remarks` after `DATA: `. `BuyEntry.commodityId` holds the crop name. `BuyEntry.vehicleNumber` holds the farmer's phone. `BuyEntry.farmerId` may be a raw name.
- Produces: `SixRStatus`, `SixRRecord`, `SixRLots.of(entry)`, `PendingSixR.compute(...)`, `SixRRecord.differsFrom(lot)`, `sixRId(buyEntryId, lotId)`, `Form6Draft`, `SixRField`, `SheetChoices`, `LastChoices.from(...)`, `Form6DraftBuilder.build(...)`.

- [ ] **Step 1: Create `SixRModels.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.BuyEntry
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json

val SIXR_TIME_ZONE: TimeZone = TimeZone.of("Asia/Kolkata")

enum class SixRStatus { DRAFT, SENT, ISSUED }

data class SixRRecord(
    val id: String,
    val shopId: String,
    val buyEntryId: String,
    val lotId: String,
    val farmerId: String,
    val status: SixRStatus = SixRStatus.DRAFT,
    val tradeMandi: String = "",
    val sellerDetails: String = "",
    val sellerMobile: String = "",
    val district: String = "",
    val cropName: String = "",
    val cropCode: String = "",
    val varietyCode: String = "",
    val varietyName: String = "",
    val gradeCode: String = "",
    val weightGrams: Long = 0L,
    val ratePaisaPerQuintal: Long = 0L,
    val mandiFeePaisa: Long = 0L,
    val cessPaisa: Long = 0L,
    val serialNumber: String? = null,
    val sentAt: Long? = null,
    val issuedAt: Long? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val revision: Long = 1L,
    val isDeleted: Boolean = false,
)

/** One row per lot, so two phones cannot create two rows for the same lot. */
fun sixRId(buyEntryId: String, lotId: String): String = "$buyEntryId:$lotId"

/** True when the lot was edited after this 6R was filed. */
fun SixRRecord.differsFrom(lot: BuyCropLot): Boolean =
    status == SixRStatus.ISSUED &&
        (weightGrams != lot.totalWeightGrams || ratePaisaPerQuintal != lot.ratePaisaPerQuintal)

object SixRLots {
    private val json = Json { ignoreUnknownKeys = true }

    /** Lots of a buy entry. An older entry without lot data counts as one lot whose id is the entry id. */
    fun of(entry: BuyEntry): List<BuyCropLot> {
        val parsed = entry.remarks?.takeIf { it.contains("DATA: ") }?.let { remarks ->
            runCatching { json.decodeFromString<List<BuyCropLot>>(remarks.substringAfter("DATA: ").trim()) }.getOrNull()
        }.orEmpty()
        return parsed.ifEmpty {
            listOf(
                BuyCropLot(
                    id = entry.id,
                    cropName = entry.commodityId,
                    totalWeightGrams = entry.totalWeightGrams,
                    ratePaisaPerQuintal = entry.ratePaisaPerQuintal,
                    grossPaisa = entry.grossPaisa,
                )
            )
        }
    }
}

data class PendingSixRItem(val entry: BuyEntry, val lot: BuyCropLot, val record: SixRRecord?)

object PendingSixR {
    /**
     * Lots still without an issued 6R. [date] filters by purchase date (IST).
     * SENT lots are listed on every date, even when the purchase was voided later.
     */
    fun compute(entries: List<BuyEntry>, records: List<SixRRecord>, date: LocalDate): List<PendingSixRItem> {
        val byId = records.filterNot { it.isDeleted }.associateBy { it.id }
        return entries.flatMap { entry ->
            SixRLots.of(entry).mapNotNull { lot ->
                val record = byId[sixRId(entry.id, lot.id)]
                val onDate = Instant.fromEpochMilliseconds(entry.entryDate)
                    .toLocalDateTime(SIXR_TIME_ZONE).date == date
                val show = when (record?.status) {
                    SixRStatus.ISSUED -> false
                    SixRStatus.SENT -> true
                    else -> onDate && !entry.isVoid && !entry.isKhaate
                }
                if (show) PendingSixRItem(entry, lot, record) else null
            }
        }
    }
}
```

- [ ] **Step 2: Create `Form6Draft.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

import com.appwork.mandisamiti.domain.model.BuyCropLot
import com.appwork.mandisamiti.domain.model.BuyEntry
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.domain.model.ShopProfile
import kotlinx.datetime.LocalDate

const val DEFAULT_TRADE_MANDI = "Mathura Mandi"

data class Form6Draft(
    val buyEntryId: String,
    val lotId: String,
    val farmerId: String,
    val tradeMandi: String,
    val dateOfIssue: LocalDate,
    val sellerDetails: String,
    val sellerMobile: String,
    val district: String,
    val cropName: String,
    val cropCode: String,
    val varietyCode: String,
    val varietyName: String,
    val gradeCode: String,
    val weightGrams: Long,
    val ratePaisaPerQuintal: Long,
)

enum class SixRField { TRADE_MANDI, DATE, SELLER, MOBILE, DISTRICT, CROP, VARIETY, GRADE, WEIGHT, RATE }

/** What the user typed or picked on the 6R sheet. null means "not touched". */
data class SheetChoices(
    val tradeMandi: String? = null,
    val sellerDetails: String? = null,
    val sellerMobile: String? = null,
    val district: String? = null,
    val cropCode: String? = null,
    val varietyCode: String? = null,
    val varietyName: String? = null,
    val gradeCode: String? = null,
)

data class LastChoices(
    val cropCode: String = "",
    val varietyCode: String = "",
    val varietyName: String = "",
    val gradeCode: String = "",
    val district: String = "",
) {
    companion object {
        fun cropKey(name: String): String = name.trim().lowercase().replace(Regex("\\s+"), " ")

        /** Newest row for the crop name fills crop, variety, grade. Newest row for the farmer fills district. */
        fun from(records: List<SixRRecord>, cropName: String, farmerId: String): LastChoices {
            val newest = records.filterNot { it.isDeleted }.sortedByDescending { it.updatedAt }
            val crop = newest.firstOrNull { cropKey(it.cropName) == cropKey(cropName) && it.cropCode.isNotBlank() }
            val district = newest.firstOrNull { it.farmerId == farmerId && it.district.isNotBlank() }?.district
            return LastChoices(
                cropCode = crop?.cropCode.orEmpty(),
                varietyCode = crop?.varietyCode.orEmpty(),
                varietyName = crop?.varietyName.orEmpty(),
                gradeCode = crop?.gradeCode.orEmpty(),
                district = district.orEmpty(),
            )
        }
    }
}

data class DraftResult(val draft: Form6Draft, val missing: Set<SixRField>, val reused: Set<SixRField>)

object Form6DraftBuilder {
    fun mobileDigits(raw: String): String {
        val digits = raw.filter { it in '0'..'9' }
        return when {
            digits.length == 12 && digits.startsWith("91") -> digits.drop(2)
            digits.length == 11 && digits.startsWith("0") -> digits.drop(1)
            else -> digits
        }
    }

    /** [hasSavedVarieties]: with no saved variety list the fill pauses at the live list, so variety is not missing. */
    fun build(
        lot: BuyCropLot,
        entry: BuyEntry,
        farmer: Party?,
        shop: ShopProfile?,
        last: LastChoices,
        choices: SheetChoices,
        today: LocalDate,
        hasSavedVarieties: Boolean,
    ): DraftResult {
        val district = (choices.district ?: last.district).trim()
        val name = (farmer?.name ?: entry.farmerId).trim()
        val seller = (choices.sellerDetails
            ?: listOf(name, farmer?.village.orEmpty(), district).map { it.trim() }
                .filter { it.isNotEmpty() }.joinToString(", ")).trim()
        val phone = farmer?.phone?.takeIf { it.isNotBlank() } ?: entry.vehicleNumber.orEmpty()
        val cropCode = choices.cropCode ?: last.cropCode
        // A different crop code than last time invalidates the reused variety.
        val sameCrop = cropCode == last.cropCode
        val draft = Form6Draft(
            buyEntryId = entry.id,
            lotId = lot.id,
            farmerId = entry.farmerId,
            tradeMandi = (choices.tradeMandi ?: shop?.mandiName.orEmpty()).trim().ifEmpty { DEFAULT_TRADE_MANDI },
            dateOfIssue = today,
            sellerDetails = seller,
            sellerMobile = mobileDigits(choices.sellerMobile ?: phone),
            district = district,
            cropName = lot.cropName,
            cropCode = cropCode,
            varietyCode = choices.varietyCode ?: if (sameCrop) last.varietyCode else "",
            varietyName = choices.varietyName ?: if (sameCrop) last.varietyName else "",
            gradeCode = choices.gradeCode ?: last.gradeCode,
            weightGrams = lot.totalWeightGrams,
            ratePaisaPerQuintal = lot.ratePaisaPerQuintal,
        )
        val missing = buildSet {
            if (draft.sellerDetails.isEmpty()) add(SixRField.SELLER)
            if (draft.sellerMobile.isEmpty()) add(SixRField.MOBILE)
            if (draft.district.isEmpty()) add(SixRField.DISTRICT)
            if (draft.cropCode.isEmpty()) add(SixRField.CROP)
            if (draft.varietyCode.isEmpty() && hasSavedVarieties) add(SixRField.VARIETY)
            if (draft.gradeCode.isEmpty()) add(SixRField.GRADE)
        }
        val reused = buildSet {
            if (choices.varietyCode == null && draft.varietyCode.isNotEmpty()) add(SixRField.VARIETY)
            if (choices.gradeCode == null && draft.gradeCode.isNotEmpty()) add(SixRField.GRADE)
            if (choices.district == null && draft.district.isNotEmpty()) add(SixRField.DISTRICT)
        }
        return DraftResult(draft, missing, reused)
    }
}
```

- [ ] **Step 3: Check** `./gradlew :core-domain:jvmTest`. Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 4: Commit** `git add core-domain && git commit -m "feat(6r): models and draft builder"`

---

### Task 2: Validator and fee calculation

**Files:** Create `DOMAIN/sixr/Form6Validator.kt`, `DOMAIN/sixr/Form6Fees.kt`

**Interfaces:**
- Produces: `CropCache`, `PortalOption`, `SixRIssue(field, hi, en)`, `Form6Validator.validate(draft, today, crop): List<SixRIssue>`, `Fees(amountPaisa, mandiFeePaisa, cessPaisa)`, `Form6Fees.calculate(weightGrams, ratePaisaPerQuintal, crop): Fees?`, `parseScaled(text, scale): Long?`, `formatScaled(value, scale): String`.

- [ ] **Step 1: Create `Form6Fees.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

import kotlinx.serialization.Serializable

@Serializable
data class PortalOption(val value: String, val label: String)

/** What the phone has seen on the portal for one crop code. Local only, never synced. */
@Serializable
data class CropCache(
    val feeBps: Long? = null,
    val cessBps: Long? = null,
    val directLicense: Boolean = false,
    val upMandiSthal: Boolean = false,
    val minRatePaisa: Long = 0L,
    val maxRatePaisa: Long = 0L,
    val varieties: List<PortalOption> = emptyList(),
)

data class Fees(val amountPaisa: Long, val mandiFeePaisa: Long, val cessPaisa: Long) {
    val totalPaisa: Long get() = mandiFeePaisa + cessPaisa
}

object Form6Fees {
    private fun divHalfUp(numerator: Long, denominator: Long): Long = (numerator + denominator / 2) / denominator

    /** null until the portal's rates for this crop are known. Portal rounding is unverified (half up here). */
    fun calculate(weightGrams: Long, ratePaisaPerQuintal: Long, crop: CropCache?): Fees? {
        val feeBps = crop?.feeBps ?: return null
        val cessBps = crop.cessBps ?: return null
        val amount = divHalfUp(weightGrams * ratePaisaPerQuintal, 100_000L)
        val fee = if (crop.upMandiSthal) divHalfUp(amount * feeBps * 3, 40_000L) else divHalfUp(amount * feeBps, 10_000L)
        val cess = if (crop.directLicense || crop.upMandiSthal) 0L else divHalfUp(amount * cessBps, 10_000L)
        return Fees(amount, fee, cess)
    }
}

/** "1,23,456.5" with scale 2 gives 12345650. Rounds half up past [scale]. null when it is not a number. */
fun parseScaled(text: String, scale: Int): Long? {
    val clean = text.replace(",", "").replace("₹", "").trim()
    if (!Regex("\\d{1,12}(\\.\\d*)?").matches(clean)) return null
    val whole = clean.substringBefore('.')
    val fraction = clean.substringAfter('.', "")
    var factor = 1L
    repeat(scale) { factor *= 10 }
    val kept = fraction.take(scale).padEnd(scale, '0').ifEmpty { "0" }.toLong()
    val roundUp = fraction.length > scale && fraction[scale] >= '5'
    return whole.toLong() * factor + kept + if (roundUp) 1 else 0
}

/** 12345650 with scale 2 gives "123456.5". Trailing zeros are dropped. */
fun formatScaled(value: Long, scale: Int): String {
    var factor = 1L
    repeat(scale) { factor *= 10 }
    val fraction = (value % factor).toString().padStart(scale, '0').trimEnd('0')
    return if (fraction.isEmpty()) "${value / factor}" else "${value / factor}.$fraction"
}
```

- [ ] **Step 2: Create `Form6Validator.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

import kotlinx.datetime.LocalDate

data class SixRIssue(val field: SixRField, val hi: String, val en: String)

object Form6Validator {
    const val MAX_WEIGHT_GRAMS = 40_000_000L // 400 quintal
    const val MIN_RATE_PAISA = 10L           // Rs 0.10

    fun validate(draft: Form6Draft, today: LocalDate, crop: CropCache?): List<SixRIssue> = buildList {
        fun issue(field: SixRField, hi: String, en: String) = add(SixRIssue(field, hi, en))
        if (draft.dateOfIssue != today) issue(SixRField.DATE, "तारीख आज की होनी चाहिए", "Date must be today")
        if (draft.tradeMandi.length !in 1..50) issue(SixRField.TRADE_MANDI, "विक्रय स्थल 50 अक्षर तक", "Sale site: up to 50 characters")
        if (draft.sellerDetails.length !in 1..150) issue(SixRField.SELLER, "विक्रेता विवरण 1 से 150 अक्षर", "Seller details: 1 to 150 characters")
        if (!Regex("[0-9]{10}").matches(draft.sellerMobile)) issue(SixRField.MOBILE, "मोबाइल 10 अंक का होना चाहिए", "Mobile must be 10 digits")
        if (draft.weightGrams <= 0 || draft.weightGrams > MAX_WEIGHT_GRAMS) {
            issue(SixRField.WEIGHT, "वजन 0 से 400 क्विंटल", "Weight: above 0, up to 400 quintal")
        }
        if (draft.ratePaisaPerQuintal < MIN_RATE_PAISA) {
            issue(SixRField.RATE, "भाव कम से कम ₹0.10", "Rate must be at least Rs 0.10")
        } else if (crop != null && (crop.minRatePaisa != 0L || crop.maxRatePaisa != 0L) &&
            draft.ratePaisaPerQuintal !in crop.minRatePaisa..crop.maxRatePaisa
        ) {
            val min = formatScaled(crop.minRatePaisa, 2)
            val max = formatScaled(crop.maxRatePaisa, 2)
            issue(SixRField.RATE, "भाव सीमा ₹$min से ₹$max", "Rate must be between Rs $min and Rs $max")
        }
    }
}
```

- [ ] **Step 3: Check** `./gradlew :core-domain:jvmTest`. Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 4: Commit** `git add core-domain && git commit -m "feat(6r): validator and fee calculation"`

---

### Task 3: Field map (model, safety checks, bundled copy)

**Files:** Create `DOMAIN/sixr/FieldMap.kt`, `DOMAIN/sixr/BundledFieldMap.kt`, `backend/app/emandi_fieldmap.json`

**Interfaces:**
- Produces: `FieldMap` and nested classes, `FieldMap.parse(json): FieldMap?` (null on any failed check), `FieldMap.bundled()`, `isLoginMapped`, `isConfirmMapped`, `isIssuedMapped`, `missingFieldNames()`, `isAllowedPortalUrl(url)`, `PORTAL_ORIGIN`.

- [ ] **Step 1: Create `backend/app/emandi_fieldmap.json`.** Empty strings are unmapped until Task 7. `crop_code`, `crop_type_code` and the other names come from the portal notes.

```json
{
  "schemaVersion": 1,
  "version": "2026-11-30.1",
  "formPath": "/Traders/add_six_r",
  "issuedPath": "/Traders/generated_6R",
  "fields": {
    "tradeMandi": "trade_mandi", "date": "dateofissue",
    "sellerDetails": "vikreta_details", "sellerMobile": "vikreta_mobile",
    "traderType": "trader_type", "crop": "crop_code",
    "variety": "crop_type_code", "varietyText": ["crop_type", "crop_name_eng"],
    "grade": "", "gradeText": "gradename",
    "weight": "crop_qty", "rate": "crop_rate",
    "amount": "crop_amount", "mandiFee": "mandi_fees", "cess": "development_cess", "total": "total_amount",
    "captcha": "DNTCaptchaInputText", "upMandiSthal": "IsUpMandiSthal",
    "feePercent": "", "cessPercent": "", "directLicense": "", "minRate": "", "maxRate": ""
  },
  "login": { "username": "", "password": "", "captchaInput": "", "captchaImage": "", "submit": "" },
  "captchaImage": "",
  "confirm": { "save": "", "yes": "" },
  "result": { "serialRegex": "", "successMarker": "", "rejectionMarkers": [] },
  "issued": { "fromDate": "", "toDate": "", "search": "", "rows": "", "serialColumn": -1, "cropColumn": -1, "weightColumn": -1, "rateColumn": -1 },
  "fillOrder": ["tradeMandi", "date", "sellerDetails", "sellerMobile", "traderType", "crop", "variety", "grade", "weight", "rate"],
  "timeoutMs": 20000,
  "css": "header, nav, footer { display: none !important; } input, select, textarea { font-size: 16px !important; min-height: 44px; width: 100% !important; } [class*=\"col-\"] { width: 100% !important; float: none !important; }",
  "cropOptions": [
    {"value": "6", "label": "गेहूं"}, {"value": "1", "label": "धान"}, {"value": "2", "label": "चावल"},
    {"value": "4", "label": "बाजरा"}, {"value": "5", "label": "मक्का"}, {"value": "7", "label": "जौ"},
    {"value": "12", "label": "चना"}, {"value": "23", "label": "लाही तथा सरसो"}, {"value": "17", "label": "सोयाबीन"},
    {"value": "21", "label": "मूँगफली"}, {"value": "19", "label": "ग्वार"}, {"value": "14", "label": "अरहर"},
    {"value": "11", "label": "मूंग"}, {"value": "10", "label": "उर्द"}, {"value": "15", "label": "मसूर"},
    {"value": "22", "label": "तिल"}, {"value": "3", "label": "ज्वार"}, {"value": "13", "label": "मटर"}
  ],
  "gradeOptions": [
    {"value": "4", "label": "FAQ"}, {"value": "9", "label": "Non-FAQ"}, {"value": "10", "label": "Grade A"}
  ]
}
```

- [ ] **Step 2: Create `FieldMap.kt`**

```kotlin
package com.appwork.mandisamiti.domain.sixr

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val PORTAL_ORIGIN = "https://emandi.up.gov.in"
const val SUPPORTED_FIELDMAP_SCHEMA = 1

fun isAllowedPortalUrl(url: String): Boolean = url == PORTAL_ORIGIN || url.startsWith("$PORTAL_ORIGIN/")

@Serializable
data class FormFields(
    val tradeMandi: String, val date: String, val sellerDetails: String, val sellerMobile: String,
    val traderType: String, val crop: String, val variety: String, val varietyText: List<String>,
    val grade: String, val gradeText: String, val weight: String, val rate: String,
    val amount: String, val mandiFee: String, val cess: String, val total: String,
    val captcha: String, val upMandiSthal: String,
    val feePercent: String, val cessPercent: String, val directLicense: String,
    val minRate: String, val maxRate: String,
)

@Serializable
data class LoginMap(val username: String, val password: String, val captchaInput: String, val captchaImage: String, val submit: String)

@Serializable
data class ConfirmMap(val save: String, val yes: String)

@Serializable
data class ResultMap(val serialRegex: String, val successMarker: String, val rejectionMarkers: List<String>)

@Serializable
data class IssuedMap(
    val fromDate: String, val toDate: String, val search: String, val rows: String,
    val serialColumn: Int, val cropColumn: Int, val weightColumn: Int, val rateColumn: Int,
)

@Serializable
data class FieldMap(
    val schemaVersion: Int, val version: String, val formPath: String, val issuedPath: String,
    val fields: FormFields, val login: LoginMap, val captchaImage: String, val confirm: ConfirmMap,
    val result: ResultMap, val issued: IssuedMap, val fillOrder: List<String>, val timeoutMs: Long,
    val css: String, val cropOptions: List<PortalOption>, val gradeOptions: List<PortalOption>,
) {
    /** Names the fill cannot start without. */
    fun missingFieldNames(): List<String> = with(fields) {
        mapOf(
            "tradeMandi" to tradeMandi, "date" to date, "sellerDetails" to sellerDetails,
            "sellerMobile" to sellerMobile, "traderType" to traderType, "crop" to crop, "variety" to variety,
            "grade" to grade, "weight" to weight, "rate" to rate, "amount" to amount,
            "mandiFee" to mandiFee, "cess" to cess, "total" to total, "captcha" to captcha,
        ).filterValues { it.isBlank() }.keys.toList()
    }

    val isLoginMapped: Boolean get() = with(login) { listOf(username, password, captchaInput, captchaImage, submit).none { it.isBlank() } }
    val isConfirmMapped: Boolean get() = confirm.save.isNotBlank() && confirm.yes.isNotBlank()
    val isIssuedMapped: Boolean get() = with(issued) {
        listOf(fromDate, toDate, search, rows).none { it.isBlank() } &&
            listOf(serialColumn, cropColumn, weightColumn, rateColumn).all { it >= 0 }
    }

    private fun isSafe(): Boolean {
        val path = Regex("/[A-Za-z0-9_]+(/[A-Za-z0-9_]+)*")
        val cssLower = css.lowercase()
        val clicks = listOf(login.submit, issued.search).filter { it.isNotBlank() }
        val order = fillOrder
        return schemaVersion == SUPPORTED_FIELDMAP_SCHEMA &&
            path.matches(formPath) && path.matches(issuedPath) &&
            "url(" !in cssLower && "@import" !in cssLower && "\\" !in css &&
            timeoutMs in 1_000L..60_000L &&
            order.size == FILL_KEYS.size && order.toSet() == FILL_KEYS &&
            order.indexOf("crop") < order.indexOf("variety") &&
            order.indexOf("crop") < order.indexOf("weight") &&
            order.indexOf("weight") < order.indexOf("rate") &&
            clicks.none { it == confirm.save || it == confirm.yes }
    }

    companion object {
        val FILL_KEYS = setOf("tradeMandi", "date", "sellerDetails", "sellerMobile", "traderType", "crop", "variety", "grade", "weight", "rate")
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): FieldMap? =
            runCatching { json.decodeFromString<FieldMap>(text) }.getOrNull()?.takeIf { it.isSafe() }

        fun bundled(): FieldMap = requireNotNull(parse(BUNDLED_FIELDMAP_JSON)) { "Bundled field map is invalid" }
    }
}
```

- [ ] **Step 3: Create `BundledFieldMap.kt`.** Paste the whole content of `backend/app/emandi_fieldmap.json` between the triple quotes, unchanged. The JSON has no `$`, so no escaping is needed.

```kotlin
package com.appwork.mandisamiti.domain.sixr

/** Copy of backend/app/emandi_fieldmap.json. A test in Task 13 fails when the two differ. */
internal const val BUNDLED_FIELDMAP_JSON: String = """
"""
```

After pasting, the string must start with `{` on the line after `"""`.

- [ ] **Step 4: Check** `./gradlew :core-domain:jvmTest` and `python3 -m json.tool backend/app/emandi_fieldmap.json >/dev/null && echo ok`. Expected: `BUILD SUCCESSFUL` and `ok`.

- [ ] **Step 5: Commit** `git add core-domain backend/app/emandi_fieldmap.json && git commit -m "feat(6r): field map with safety checks and bundled copy"`

---

### Task 4: Table, queries and repository

**Files:**
- Create: `SQ/16.sqm`, `DOMAIN/repository/SixRRepository.kt`, `DATA/repository/OfflineFirstSixRRepository.kt`
- Modify: `SQ/AppDatabase.sq` (table next to `expenseEntryEntity` near line 318; queries at the end), `DATA/auth/LocalDataWiper.kt`

**Interfaces:**
- Produces:

```kotlin
interface SixRRepository {
    fun stream(shopId: String): Flow<List<SixRRecord>>
    suspend fun byId(id: String): SixRRecord?
    suspend fun saveDraft(shopId: String, draft: Form6Draft): SixRRecord
    suspend fun markSent(id: String, mandiFeePaisa: Long, cessPaisa: Long)
    suspend fun markIssued(id: String, serial: String)
    suspend fun returnToDraft(id: String)
    suspend fun isDryRun(): Boolean
    suspend fun setDryRun(on: Boolean)
    suspend fun cropCache(cropCode: String): CropCache?
    suspend fun saveCropCache(cropCode: String, cache: CropCache)
    suspend fun cachedFieldMap(): String?
    suspend fun saveFieldMap(json: String)
}
```

- [ ] **Step 1: Create `16.sqm`** with exactly this SQL. Add the same two `CREATE TABLE` statements and the index to `AppDatabase.sq`, without `IF NOT EXISTS`.

```sql
CREATE TABLE IF NOT EXISTS sixREntity (
    id TEXT PRIMARY KEY NOT NULL,
    shop_id TEXT NOT NULL,
    buy_entry_id TEXT NOT NULL,
    lot_id TEXT NOT NULL,
    farmer_id TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'DRAFT',
    trade_mandi TEXT NOT NULL DEFAULT '',
    seller_details TEXT NOT NULL DEFAULT '',
    seller_mobile TEXT NOT NULL DEFAULT '',
    district TEXT NOT NULL DEFAULT '',
    crop_name TEXT NOT NULL DEFAULT '',
    crop_code TEXT NOT NULL DEFAULT '',
    variety_code TEXT NOT NULL DEFAULT '',
    variety_name TEXT NOT NULL DEFAULT '',
    grade_code TEXT NOT NULL DEFAULT '',
    weight_grams INTEGER NOT NULL DEFAULT 0,
    rate_paisa_per_quintal INTEGER NOT NULL DEFAULT 0,
    mandi_fee_paisa INTEGER NOT NULL DEFAULT 0,
    cess_paisa INTEGER NOT NULL DEFAULT 0,
    serial_number TEXT,
    sent_at INTEGER,
    issued_at INTEGER,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    revision INTEGER NOT NULL DEFAULT 1,
    is_deleted INTEGER NOT NULL DEFAULT 0,
    sync_status INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_six_r_shop ON sixREntity(shop_id, status);
CREATE TABLE IF NOT EXISTS sixRLocalEntity (
    local_key TEXT PRIMARY KEY NOT NULL,
    local_value TEXT NOT NULL
);
```

- [ ] **Step 2: Append queries to `AppDatabase.sq`**

```sql
getSixRByShop:
SELECT * FROM sixREntity WHERE shop_id = ? AND is_deleted = 0 ORDER BY updated_at DESC;

getSixRById:
SELECT * FROM sixREntity WHERE id = ?;

upsertSixR:
INSERT OR REPLACE INTO sixREntity VALUES ?;

insertSixRIfAbsent:
INSERT OR IGNORE INTO sixREntity VALUES ?;

deleteSyncedSixR:
DELETE FROM sixREntity WHERE id = ? AND sync_status = 1;

-- An issued row from the server wins over any local row that is not an unsynced issued row.
deleteSixRForIssued:
DELETE FROM sixREntity WHERE id = ? AND (status != 'ISSUED' OR sync_status = 1);

getPendingSyncSixR:
SELECT * FROM sixREntity WHERE sync_status = 0;

markSixRSynced:
UPDATE sixREntity SET sync_status = 1 WHERE id = ? AND revision = ?;

rehomeSixR:
UPDATE sixREntity SET shop_id = :shopId, sync_status = 0 WHERE shop_id != :shopId;

wipeSixR:
DELETE FROM sixREntity;

getSixRLocal:
SELECT local_value FROM sixRLocalEntity WHERE local_key = ?;

putSixRLocal:
INSERT OR REPLACE INTO sixRLocalEntity(local_key, local_value) VALUES (?, ?);

wipeSixRLocal:
DELETE FROM sixRLocalEntity;
```

- [ ] **Step 3: Create `SixRRepository.kt`** in `DOMAIN/repository` containing the interface from "Produces", with package `com.appwork.mandisamiti.domain.repository` and imports of `Flow`, `SixRRecord`, `Form6Draft`, `CropCache`.

- [ ] **Step 4: Create `OfflineFirstSixRRepository.kt`.** Match the constructor defaults (`ioDispatcher`, `clock`) of `OfflineFirstExpenseRepository` and use the same imports it uses for SQLDelight flows.

```kotlin
class OfflineFirstSixRRepository(
    private val database: AppDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : SixRRepository {
    private val q get() = database.appDatabaseQueries
    private val json = Json { ignoreUnknownKeys = true }

    override fun stream(shopId: String): Flow<List<SixRRecord>> =
        q.getSixRByShop(shopId).asFlow().mapToList(ioDispatcher).map { rows -> rows.map { it.toDomain() } }

    override suspend fun byId(id: String): SixRRecord? = withContext(ioDispatcher) {
        q.getSixRById(id).executeAsOneOrNull()?.toDomain()
    }

    override suspend fun saveDraft(shopId: String, draft: Form6Draft): SixRRecord = withContext(ioDispatcher) {
        database.transactionWithResult {
            val id = sixRId(draft.buyEntryId, draft.lotId)
            val old = q.getSixRById(id).executeAsOneOrNull()?.toDomain()
            // A sent or issued 6R is never overwritten by a draft.
            if (old != null && old.status != SixRStatus.DRAFT && !old.isDeleted) return@transactionWithResult old
            val now = clock()
            val record = SixRRecord(
                id = id, shopId = shopId, buyEntryId = draft.buyEntryId, lotId = draft.lotId,
                farmerId = draft.farmerId, tradeMandi = draft.tradeMandi, sellerDetails = draft.sellerDetails,
                sellerMobile = draft.sellerMobile, district = draft.district, cropName = draft.cropName,
                cropCode = draft.cropCode, varietyCode = draft.varietyCode, varietyName = draft.varietyName,
                gradeCode = draft.gradeCode, weightGrams = draft.weightGrams,
                ratePaisaPerQuintal = draft.ratePaisaPerQuintal,
                createdAt = old?.createdAt ?: now, updatedAt = now, revision = (old?.revision ?: 0L) + 1,
            )
            q.upsertSixR(record.toEntity())
            record
        }
    }

    private suspend fun change(id: String, allowed: Set<SixRStatus>, edit: (SixRRecord, Long) -> SixRRecord) {
        withContext(ioDispatcher) {
            database.transaction {
                val old = q.getSixRById(id).executeAsOneOrNull()?.toDomain() ?: error("6R row missing")
                check(old.status in allowed) { "6R is ${old.status}" }
                val now = clock()
                q.upsertSixR(edit(old, now).copy(updatedAt = now, revision = old.revision + 1).toEntity())
            }
        }
    }

    override suspend fun markSent(id: String, mandiFeePaisa: Long, cessPaisa: Long) =
        change(id, setOf(SixRStatus.DRAFT)) { r, now ->
            r.copy(status = SixRStatus.SENT, sentAt = now, mandiFeePaisa = mandiFeePaisa, cessPaisa = cessPaisa)
        }

    override suspend fun markIssued(id: String, serial: String) =
        change(id, setOf(SixRStatus.SENT)) { r, now ->
            r.copy(status = SixRStatus.ISSUED, serialNumber = serial, issuedAt = now)
        }

    override suspend fun returnToDraft(id: String) =
        change(id, setOf(SixRStatus.SENT)) { r, _ -> r.copy(status = SixRStatus.DRAFT, sentAt = null) }

    private suspend fun get(key: String): String? = withContext(ioDispatcher) { q.getSixRLocal(key).executeAsOneOrNull() }
    private suspend fun put(key: String, value: String) { withContext(ioDispatcher) { q.putSixRLocal(key, value) } }

    override suspend fun isDryRun(): Boolean = get("dryRun") != "false"
    override suspend fun setDryRun(on: Boolean) = put("dryRun", on.toString())
    override suspend fun cropCache(cropCode: String): CropCache? =
        get("crop:$cropCode")?.let { runCatching { json.decodeFromString<CropCache>(it) }.getOrNull() }
    override suspend fun saveCropCache(cropCode: String, cache: CropCache) = put("crop:$cropCode", json.encodeToString(cache))
    override suspend fun cachedFieldMap(): String? = get("fieldMap")
    override suspend fun saveFieldMap(json: String) = put("fieldMap", json)
}

private fun SixREntity.toDomain() = SixRRecord(
    id, shop_id, buy_entry_id, lot_id, farmer_id,
    SixRStatus.entries.firstOrNull { it.name == status } ?: SixRStatus.SENT, // unknown status is never refiled
    trade_mandi, seller_details, seller_mobile, district, crop_name, crop_code, variety_code, variety_name,
    grade_code, weight_grams, rate_paisa_per_quintal, mandi_fee_paisa, cess_paisa, serial_number, sent_at,
    issued_at, created_at, updated_at, revision, is_deleted != 0L,
)

private fun SixRRecord.toEntity() = SixREntity(
    id = id, shop_id = shopId, buy_entry_id = buyEntryId, lot_id = lotId, farmer_id = farmerId,
    status = status.name, trade_mandi = tradeMandi, seller_details = sellerDetails, seller_mobile = sellerMobile,
    district = district, crop_name = cropName, crop_code = cropCode, variety_code = varietyCode,
    variety_name = varietyName, grade_code = gradeCode, weight_grams = weightGrams,
    rate_paisa_per_quintal = ratePaisaPerQuintal, mandi_fee_paisa = mandiFeePaisa, cess_paisa = cessPaisa,
    serial_number = serialNumber, sent_at = sentAt, issued_at = issuedAt, created_at = createdAt,
    updated_at = updatedAt, revision = revision, is_deleted = if (isDeleted) 1L else 0L, sync_status = 0L,
)
```

SQLDelight generates the class `SixREntity` from table `sixREntity`. If the generated name differs, use the generated one.

- [ ] **Step 5: `LocalDataWiper.kt`.** Add `q.wipeSixR()` and `q.wipeSixRLocal()` before `q.wipeBuyEntries()`. Add `q.rehomeSixR(shopId)` after `q.rehomeExpenses(shopId)`.

- [ ] **Step 6: Check** `./gradlew jvmTest`. Expected: `BUILD SUCCESSFUL`. If a test asserts the database schema version, raise it by one.

- [ ] **Step 7: Commit** `git add core-database core-domain core-data && git commit -m "feat(6r): sixR table and repository"`

---

### Task 5: Sync client and field map download

**Files:**
- Modify: `DATA/sync/model/SyncDto.kt`, `DATA/sync/SyncEngine.kt`, `DATA/sync/remote/MandiSyncApiClient.kt`, `DATA/sync/remote/KtorMandiSyncApiClient.kt`
- Create: `DATA/repository/FieldMapRepository.kt`

**Interfaces:**
- Consumes: Task 4 queries and `SixRRepository`.
- Produces: `MandiSyncApiClient.getFieldMap(): Result<String>`, `FieldMapRepository(client, local).current(): FieldMap`.

- [ ] **Step 1: `SyncDto.kt`.** Add after `ExpenseEntrySyncDto`:

```kotlin
@Serializable
data class SixRSyncDto(
    val id: String,
    val buy_entry_id: String = "",
    val lot_id: String = "",
    val farmer_id: String = "",
    val status: String = "DRAFT",
    val trade_mandi: String = "",
    val seller_details: String = "",
    val seller_mobile: String = "",
    val district: String = "",
    val crop_name: String = "",
    val crop_code: String = "",
    val variety_code: String = "",
    val variety_name: String = "",
    val grade_code: String = "",
    val weight_grams: Long = 0L,
    val rate_paisa_per_quintal: Long = 0L,
    val mandi_fee_paisa: Long = 0L,
    val cess_paisa: Long = 0L,
    val serial_number: String? = null,
    val sent_at: Long? = null,
    val issued_at: Long? = null,
    val revision: Int = 1,
    val is_deleted: Int = 0,
    val created_at: Long = 0L,
    val updated_at: Long = 0L,
)
```

Add to the three envelope classes:
- `SyncPushRequestDto`: `@SerialName("six_r_entries") val six_r: List<SixRSyncDto> = emptyList(),`
- `SyncPushResponseDto`: `@SerialName("synced_six_r_entries") val synced_six_r: List<String> = emptyList(),`
- `SyncPullResponseDto`: `@SerialName("six_r_entries") val six_r: List<SixRSyncDto> = emptyList(),`

Open `mandiHttpClient()` and confirm its JSON config has `ignoreUnknownKeys = true`. Report it if not.

- [ ] **Step 2: `SyncEngine.pushPendingChanges`.** After the `expenses` list (line 224 to 231) add:

```kotlin
val sixR = queries.getPendingSyncSixR().executeAsList().map {
    SixRSyncDto(
        id = it.id, buy_entry_id = it.buy_entry_id, lot_id = it.lot_id, farmer_id = it.farmer_id,
        status = it.status, trade_mandi = it.trade_mandi, seller_details = it.seller_details,
        seller_mobile = it.seller_mobile, district = it.district, crop_name = it.crop_name,
        crop_code = it.crop_code, variety_code = it.variety_code, variety_name = it.variety_name,
        grade_code = it.grade_code, weight_grams = it.weight_grams,
        rate_paisa_per_quintal = it.rate_paisa_per_quintal, mandi_fee_paisa = it.mandi_fee_paisa,
        cess_paisa = it.cess_paisa, serial_number = it.serial_number, sent_at = it.sent_at,
        issued_at = it.issued_at, revision = it.revision.toInt(), is_deleted = it.is_deleted.toInt(),
        created_at = it.created_at, updated_at = it.updated_at,
    )
}
```

Add `&& sixR.isEmpty()` to the early-return condition. Add `sixR.chunked(PUSH_BATCH).map { SyncPushRequestDto(six_r = it) } +` to `requests` just before the `revisions` line. Next to the expenses acknowledgement add:

```kotlin
req.six_r.filter { res.synced_six_r.contains(it.id) }.forEach {
    queries.markSixRSynced(it.id, it.revision.toLong())
    acked++
}
```

- [ ] **Step 3: `SyncEngine.pullRemoteChanges`.** Add `+ res.six_r.size` to `pageItemsCount`. After the `res.expenses.forEach` block add:

```kotlin
res.six_r.forEach { s ->
    if (s.status == "ISSUED") queries.deleteSixRForIssued(s.id) else queries.deleteSyncedSixR(s.id)
    queries.insertSixRIfAbsent(
        SixREntity(
            id = s.id, shop_id = shopId, buy_entry_id = s.buy_entry_id, lot_id = s.lot_id,
            farmer_id = s.farmer_id, status = s.status, trade_mandi = s.trade_mandi,
            seller_details = s.seller_details, seller_mobile = s.seller_mobile, district = s.district,
            crop_name = s.crop_name, crop_code = s.crop_code, variety_code = s.variety_code,
            variety_name = s.variety_name, grade_code = s.grade_code, weight_grams = s.weight_grams,
            rate_paisa_per_quintal = s.rate_paisa_per_quintal, mandi_fee_paisa = s.mandi_fee_paisa,
            cess_paisa = s.cess_paisa, serial_number = s.serial_number, sent_at = s.sent_at,
            issued_at = s.issued_at,
            created_at = s.created_at.takeIf { it > 0 } ?: res.server_sync_time,
            updated_at = s.updated_at.takeIf { it > 0 } ?: res.server_sync_time,
            revision = s.revision.toLong(), is_deleted = s.is_deleted.toLong(), sync_status = 1L,
        )
    )
}
```

- [ ] **Step 4: API client.** In the interface add:

```kotlin
suspend fun getFieldMap(): Result<String> =
    Result.failure(UnsupportedOperationException("getFieldMap not implemented"))
```

In `KtorMandiSyncApiClient` add:

```kotlin
override suspend fun getFieldMap(): Result<String> = safeCall {
    val response = send { token ->
        http.get("$baseUrl/api/v1/emandi/fieldmap") { header(HttpHeaders.Authorization, "Bearer $token") }
    }
    if (response.status != HttpStatusCode.OK) throw RuntimeException("Field map fetch failed (HTTP ${response.status.value})")
    response.bodyAsText()
}
```

- [ ] **Step 5: `FieldMapRepository.kt`**

```kotlin
class FieldMapRepository(
    private val client: MandiSyncApiClient,
    private val local: SixRRepository,
) {
    /** Fresh copy, else the last good copy, else the bundled one. Every copy passes FieldMap.parse. */
    suspend fun current(): FieldMap {
        val fresh = client.getFieldMap().getOrNull()
        if (fresh != null) {
            FieldMap.parse(fresh)?.let { local.saveFieldMap(fresh); return it }
            return FieldMap.bundled() // unknown schema or unsafe content: do not trust older server copies
        }
        return local.cachedFieldMap()?.let { FieldMap.parse(it) } ?: FieldMap.bundled()
    }
}
```

- [ ] **Step 6: Check** `./gradlew jvmTest`. Expected: `BUILD SUCCESSFUL`. Fix any test fake that no longer compiles by adding nothing but the new default parameters.

- [ ] **Step 7: Commit** `git add core-data && git commit -m "feat(6r): sync 6R rows and fetch field map"`

---

### Task 6: Backend model, migration, sync and field map endpoint

**Files:**
- Create: `backend/app/models/six_r_entry.py`, `backend/migrations/versions/0003_six_r_entries.py`, `backend/app/api/v1/endpoints/emandi.py`
- Modify: `backend/app/models/__init__.py`, `backend/app/schemas/entries.py`, `backend/app/schemas/sync.py`, `backend/app/api/v1/endpoints/sync.py`, `backend/app/api/v1/api.py`

- [ ] **Step 1: Model**

```python
import time
from sqlalchemy import Column, String, BigInteger, Integer, ForeignKey
from app.database import Base


def _now_ms() -> int:
    return int(time.time() * 1000)


class SixREntry(Base):
    __tablename__ = "six_r_entries"

    id = Column(String, primary_key=True)  # "<buy_entry_id>:<lot_id>"
    shop_id = Column(String, ForeignKey("shop_profiles.id"), nullable=False, index=True)
    buy_entry_id = Column(String, nullable=False, default="")
    lot_id = Column(String, nullable=False, default="")
    farmer_id = Column(String, nullable=False, default="")
    status = Column(String(10), nullable=False, default="DRAFT")
    trade_mandi = Column(String, nullable=False, default="")
    seller_details = Column(String, nullable=False, default="")
    seller_mobile = Column(String, nullable=False, default="")
    district = Column(String, nullable=False, default="")
    crop_name = Column(String, nullable=False, default="")
    crop_code = Column(String, nullable=False, default="")
    variety_code = Column(String, nullable=False, default="")
    variety_name = Column(String, nullable=False, default="")
    grade_code = Column(String, nullable=False, default="")
    weight_grams = Column(BigInteger, nullable=False, default=0)
    rate_paisa_per_quintal = Column(BigInteger, nullable=False, default=0)
    mandi_fee_paisa = Column(BigInteger, nullable=False, default=0)
    cess_paisa = Column(BigInteger, nullable=False, default=0)
    serial_number = Column(String, nullable=True)
    sent_at = Column(BigInteger, nullable=True)
    issued_at = Column(BigInteger, nullable=True)
    revision = Column(Integer, default=1)
    is_deleted = Column(Integer, default=0)
    sync_version = Column(Integer, default=1)
    server_seq = Column(BigInteger, nullable=False, default=0, server_default="0", index=True)
    created_at = Column(BigInteger, default=_now_ms, index=True)
    updated_at = Column(BigInteger, default=_now_ms, onupdate=_now_ms)
```

In `models/__init__.py` add `from app.models.six_r_entry import SixREntry` and `"SixREntry"` in `__all__`.

- [ ] **Step 2: Migration `0003_six_r_entries.py`**

```python
"""Add six_r_entries table for eMandi 6R records.

Revision ID: 0003_six_r_entries
Revises: 0002_analytics_events
Create Date: 2026-11-30
"""
from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0003_six_r_entries"
down_revision: Union[str, Sequence[str], None] = "0002_analytics_events"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

TEXT_COLUMNS = (
    "buy_entry_id", "lot_id", "farmer_id", "trade_mandi", "seller_details", "seller_mobile",
    "district", "crop_name", "crop_code", "variety_code", "variety_name", "grade_code",
)
AMOUNT_COLUMNS = ("weight_grams", "rate_paisa_per_quintal", "mandi_fee_paisa", "cess_paisa")


def upgrade() -> None:
    op.create_table(
        "six_r_entries",
        sa.Column("id", sa.String(), nullable=False),
        sa.Column("shop_id", sa.String(), nullable=False),
        sa.Column("status", sa.String(length=10), nullable=False),
        *[sa.Column(name, sa.String(), nullable=False) for name in TEXT_COLUMNS],
        *[sa.Column(name, sa.BigInteger(), nullable=False) for name in AMOUNT_COLUMNS],
        sa.Column("serial_number", sa.String(), nullable=True),
        sa.Column("sent_at", sa.BigInteger(), nullable=True),
        sa.Column("issued_at", sa.BigInteger(), nullable=True),
        sa.Column("revision", sa.Integer(), nullable=True),
        sa.Column("is_deleted", sa.Integer(), nullable=True),
        sa.Column("sync_version", sa.Integer(), nullable=True),
        sa.Column("server_seq", sa.BigInteger(), server_default="0", nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=True),
        sa.Column("updated_at", sa.BigInteger(), nullable=True),
        sa.ForeignKeyConstraint(["shop_id"], ["shop_profiles.id"]),
        sa.PrimaryKeyConstraint("id"),
    )
    for column in ("shop_id", "server_seq", "created_at"):
        op.create_index(f"ix_six_r_entries_{column}", "six_r_entries", [column])


def downgrade() -> None:
    op.drop_table("six_r_entries")
```

- [ ] **Step 3: Schemas.** In `schemas/entries.py` (it already imports `BaseModel`, `Optional`, `ConfigDict`; add `Literal` and `Field` if missing):

```python
class SixREntryCreate(BaseModel):
    id: str = Field(max_length=200)
    buy_entry_id: str = ""
    lot_id: str = ""
    farmer_id: str = ""
    status: Literal["DRAFT", "SENT", "ISSUED"] = "DRAFT"
    trade_mandi: str = Field("", max_length=50)
    seller_details: str = Field("", max_length=300)
    seller_mobile: str = Field("", max_length=20)
    district: str = Field("", max_length=100)
    crop_name: str = ""
    crop_code: str = ""
    variety_code: str = ""
    variety_name: str = ""
    grade_code: str = ""
    weight_grams: int = 0
    rate_paisa_per_quintal: int = 0
    mandi_fee_paisa: int = 0
    cess_paisa: int = 0
    serial_number: Optional[str] = None
    sent_at: Optional[int] = None
    issued_at: Optional[int] = None
    revision: int = 1
    is_deleted: int = 0


class SixREntryResponse(SixREntryCreate):
    shop_id: str
    sync_version: int
    created_at: int
    updated_at: int
    server_seq: int = 0

    model_config = ConfigDict(from_attributes=True)
```

In `schemas/sync.py` import both and add: request `six_r_entries: List[SixREntryCreate] = Field(default_factory=list, max_length=100)`; push response `synced_six_r_entries: List[str] = []`; pull response `six_r_entries: List[SixREntryResponse] = []`.

- [ ] **Step 4: `sync.py`.** Import `SixREntry` and `SixREntryResponse`. Next to `synced_expenses = []` add `synced_six_r = []`. After the expense loop, before `await db.commit()`:

```python
    # 10. Sync eMandi 6R records
    for s_in in payload.six_r_entries:
        result = await db.execute(select(SixREntry).where(SixREntry.id == s_in.id))
        existing = result.scalars().first()
        data = s_in.model_dump(exclude={"id"})
        if existing is None:
            db.add(SixREntry(id=s_in.id, shop_id=shop_id, sync_version=1, created_at=now_ms,
                             updated_at=now_ms, server_seq=next_seq(shop), **data))
            synced_six_r.append(s_in.id)
        elif existing.shop_id == shop_id:
            current = existing.revision or 0
            issued = existing.status == "ISSUED"
            # An issued 6R cannot move back. An issued push wins even from an older revision.
            locked = issued and (s_in.status != "ISSUED" or s_in.is_deleted)
            portal_truth = s_in.status == "ISSUED" and not issued
            if not locked and (portal_truth or s_in.revision > current):
                for key, value in data.items():
                    setattr(existing, key, value)
                existing.revision = max(s_in.revision, current + 1) if portal_truth else s_in.revision
                existing.sync_version += 1
                existing.updated_at = now_ms
                existing.server_seq = next_seq(shop)
            elif locked or s_in.revision < current:
                existing.server_seq = next_seq(shop)  # send the server row back to this phone
            synced_six_r.append(s_in.id)
```

In the `SyncPushResponse(...)` call add `synced_six_r_entries=synced_six_r,`. In `sync_pull` add `(SixREntry, SixREntryResponse),` to `kinds`, `SixREntryResponse: [],` to `out`, and `six_r_entries=out[SixREntryResponse],` to the response.

- [ ] **Step 5: Field map endpoint `emandi.py`**

```python
import json
from pathlib import Path

from fastapi import APIRouter, Depends

from app.core.security import get_current_user_payload

router = APIRouter()
FIELDMAP_PATH = Path(__file__).resolve().parents[3] / "emandi_fieldmap.json"


@router.get("/fieldmap", summary="eMandi portal field map")
async def get_fieldmap(current_user: dict = Depends(get_current_user_payload)):
    return json.loads(FIELDMAP_PATH.read_text(encoding="utf-8"))
```

In `api.py` import `emandi` and add `api_router.include_router(emandi.router, prefix="/emandi", tags=["eMandi"])`.

- [ ] **Step 6: Check** `cd backend && pytest`. Expected: all pass, including `test_migrations.py`. Also `grep -n "emandi\|\.json" backend/.dockerignore` must not exclude the JSON file.

- [ ] **Step 7: Commit** `git add backend && git commit -m "feat(6r): backend sync, migration 0003 and field map endpoint"`

- [ ] **Step 8: Report phase 1 and ask Vivek to deploy staging.** Do not run the deploy yourself unless Vivek says to.
