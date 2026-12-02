# OTP App Screens and Staging Check Implementation Plan

> **For agentic workers (Antigravity):** execute task by task and tick each checkbox. Steps marked **STOP** need Vivek's yes before you go on. Ask one question at a time.

**Goal:** The Android app signs up, logs in, resets the MPIN and locks on a refused session using the OTP backend, proven on Redmi `d93c743` against staging with a real WhatsApp code.

**Architecture:** `AuthApi` sends a stored device id on every auth call and maps every contract error code to `AuthError`. `RegisterViewModel` runs a five-step flow (phone, MPIN, code, new shop, new MPIN) and keeps pass tokens in memory only. `SyncEngine` records a refused session, and `App.kt` turns that flag into a locked MPIN screen without touching local entries.

**Tech Stack:** Kotlin 2.0.20 multiplatform, Compose, Ktor client, SQLDelight, FastAPI backend (already built).

## Global Constraints

- Worktree `/Users/appworx/Desktop/ms-otp-app-wt`, branch `ag/otp-app`. The PR targets `feature/otp-login`, never `main`.
- API rules: `docs/auth-otp-contract.md`. It is frozen. No backend code changes in this plan.
- The entry screen offers two choices, **लॉगिन करें** and **नई दुकान जोड़ें**. New builds never call `/auth/check-phone`.
- No "log out from all phones" button.
- The app locks only when the server rejects the session. Local entries stay. A `local_offline` session never locks.
- Passes and codes are never written to disk or logs.
- UI follows `docs/design-system/DESIGN-SYSTEM.md` §2.1 and §5 in the hub repo, and the project `DESIGN.md`: existing `Mandi*` colour tokens only, vector icons, no emoji, light and dark, 390dp with no horizontal scroll.
- Build the feature first. New tests are written in Task 8, after Vivek accepts the flow. In Tasks 1 to 5 only keep existing tests compiling and passing, and delete tests whose function was removed. Task 0A is the exception: it fixes data loss in the shipped app, so its tests come with it.
- Review fixes from 2026-12-01 are marked **Fix 1** to **Fix 8**. Do not drop them while merging snippets.
- Fix 6, decided by Vivek on 2026-12-01: the lock waits until the user leaves the entry screen. Do not change it to an immediate lock.
- Device testing uses staging only (`stagingDebug` flavour, `http://64.227.142.180:8060`). Never `10.0.2.2`.
- No push, PR, merge, deploy, `hot.md` or submodule pointer change without Vivek's yes.
- Never print a secret. Do not read `.env*` values, locally or on the server.

## Screen flow

```
PHONE ──[लॉगिन करें]──────────────► ENTER_MPIN ──login──► home
  │                                    │  PASS_REQUIRED / pass refused
  │                                    ├──► OTP (new_device) ──► login again with the same MPIN
  │                                    └──[MPIN भूल गए?]──► OTP (forgot_mpin) ──► NEW_MPIN ──► home
  └──[नई दुकान जोड़ें]──► OTP (signup) ──► NEW_SHOP ──signup──► home

verify can answer with purpose legacy_reset  ──► NEW_MPIN
otp/request answers 501 (OTP_MODE=off)       ──► signup goes straight to NEW_SHOP
refused session on a signed-in phone         ──► locked ENTER_MPIN, entries kept
```

---

### Task 0: Base and baseline

- [x] **Step 1: Confirm PR #87 is merged.** Run `gh pr view 87 --json state`. Expected `MERGED`. If it is `OPEN`, **STOP** and ask Vivek to merge it (merge commit, not squash).
- [x] **Step 2: Update the branch.**

```bash
cd /Users/appworx/Desktop/ms-otp-app-wt
git fetch origin
git merge --ff-only origin/feature/otp-login || git merge origin/feature/otp-login
```

- [x] **Step 3: Give the worktree its SDK path** (gitignored, do not copy other keys):

```bash
grep '^sdk.dir=' /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/local.properties > local.properties
```

- [x] **Step 4: Baseline.** Run `./gradlew jvmTest testDebugUnitTest`. Expected `BUILD SUCCESSFUL`, 890 JVM tests, 0 failures.
- [x] **Step 5: Commit this plan.**

```bash
git add docs/superpowers/plans/2026-12-01-otp-app-screens.md
git commit -m "docs(otp): plan the app screens slice"
```

---

### Task 0A: Keep unsynced entries and shop settings (existing app)

These three faults are in the app today (Fix 2, Fix 3, Fix 7). Finish and commit this task before Task 1.

**Files:**
- Modify: `core-database/src/commonMain/sqldelight/com/appwork/mandisamiti/database/AppDatabase.sq`
- Modify: `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/auth/SessionStore.kt`, `LocalDataWiper.kt`, `AuthRepository.kt`
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/settings/SettingsScreen.kt`, `composeApp/src/androidMain/.../MainActivity.kt`
- Modify tests: `AuthRepositoryTest.kt`, `SettingsShopProfileEditTest.kt`

- [x] **Step 1: Failing tests.** Add to `AuthRepositoryTest`:

```kotlin
    @Test
    fun editedProfileOfTheSignedInShop_stillBlocksAShopSwitch() = runTest {
        val f = fixture("shop-2")
        // An older app version saved the profile with sync_status = 0 after an edit.
        f.seedShopWithPendingCash("shop-1", profileSyncStatus = 0L, scope = this)
        f.store.save(Session("shop-1", "a", "r"))

        assertEquals(AuthError.UnsyncedOtherShop, f.repo.login("pass", "1234").exceptionOrNull())
        assertEquals(1, f.db.appDatabaseQueries.getPendingSyncTransactions().executeAsList().size)
    }

    @Test
    fun unsyncedSixR_countsAsPending_andBlocksAShopSwitch() = runTest {
        val f = fixture("shop-2")
        f.shops.saveShopProfile(
            ShopProfile(id = "shop-1", shopName = "Other", ownerName = "O", mandiName = "M", phoneNumber = "9", pinHash = "", createdAt = 1L, updatedAt = 1L, syncStatus = 1)
        )
        OfflineFirstSixRRepository(f.db).saveDraft(
            "shop-1",
            Form6Draft("buy-1", "lot-1", "farmer-1", "", LocalDate(2026, 11, 30), "", "", "", "", "", "", "", "", 1L, 1L),
        )

        assertEquals(1L, f.db.appDatabaseQueries.getPendingSyncCount().executeAsOne())
        assertEquals(1L, f.db.appDatabaseQueries.getPendingEntryCount().executeAsOne())
        assertEquals(AuthError.UnsyncedOtherShop, f.repo.login("pass", "1234").exceptionOrNull())
    }

    @Test
    fun reLogin_keepsLocalProfileEditsAndSettings() = runTest {
        val f = fixture("shop-1")
        f.shops.saveShopProfile(
            ShopProfile(id = "shop-1", shopName = "मेरा नाम", ownerName = "O", mandiName = "M", shopNumber = "12", phoneNumber = "9837000000", pinHash = "",
                defaultMonthlyInterestRate = 3.0, isSoundEnabled = false, createdAt = 5L, updatedAt = 5L, syncStatus = 1, address = "ब्लॉक बी")
        )

        assertTrue(f.repo.login("9837000000", "1234").isSuccess)

        val p = f.db.appDatabaseQueries.getShopProfile().executeAsOne()
        assertEquals("मेरा नाम", p.shop_name)
        assertEquals("12", p.shop_number)
        assertEquals(3.0, p.default_monthly_interest_rate)
        assertEquals(0L, p.is_sound_enabled)
        assertEquals("ब्लॉक बी", p.address)
        assertEquals(5L, p.created_at)
        assertEquals(1L, p.sync_status)
    }
```

Imports: `OfflineFirstSixRRepository`, `com.appwork.mandisamiti.domain.sixr.Form6Draft`, `kotlinx.datetime.LocalDate`.

- [x] **Step 2: Run** `./gradlew :core-data:jvmTest`. Expected: the three new tests fail.
- [x] **Step 3 (Fix 3): count 6R rows.** In `AppDatabase.sq` add one line to each of these four queries:

| Query | Add |
| --- | --- |
| `getPendingSyncCount` | `(SELECT COUNT(*) FROM sixREntity WHERE sync_status = 0) +` |
| `getPendingEntryCount` | `SELECT id FROM sixREntity WHERE sync_status = 0 UNION` |
| `countForeignRows` | `(SELECT COUNT(*) FROM sixREntity WHERE shop_id != :shopId) +` |
| `countForeignPendingFromServerShop` | `(SELECT COUNT(*) FROM sixREntity WHERE sync_status = 0 AND shop_id IN (SELECT id FROM shopProfileEntity WHERE id != :shopId AND sync_status = 1)) +` |

Put each line first in its query: right after `SELECT (`, or after `SELECT COUNT(*) FROM (` for `getPendingEntryCount`. These are query changes only, so no `.sqm` migration.

- [x] **Step 4 (Fix 2): a profile edit must not unmark a server shop.**

In `SettingsScreen.kt` delete the line `syncStatus = 0` from the `currentProfile.copy(...)` call. Nothing pushes the shop profile, so that flag only means "this shop came from the server".

In `AppDatabase.sq`, beside `updateSoundSetting`:

```sql
markServerShop:
UPDATE shopProfileEntity SET sync_status = 1 WHERE id = ?;
```

In `LocalDataWiper.kt`:

```kotlin
    /** Restores the server mark that older profile edits cleared. */
    fun markServerShop(shopId: String) {
        database.appDatabaseQueries.markServerShop(shopId)
    }
```

In `SessionStore.kt` add, and use it for both token strings in `MainActivity.kt`:

```kotlin
/** Placeholder session for a shop that never signed in to a server. It is never locked. */
const val LOCAL_OFFLINE_TOKEN = "local_offline"
```

In `SettingsShopProfileEditTest` remove `syncStatus = 0` from the edited copy and assert that `syncStatus` stays `1`.

- [x] **Step 5 (Fix 7): re-login keeps the local profile.** Replace `adopt` in `AuthRepository.kt` (imports `kotlinx.coroutines.NonCancellable`, `kotlinx.coroutines.flow.first`):

```kotlin
    // NonCancellable: a wipe without the profile and session that follow it leaves the phone half switched.
    private suspend fun adopt(dto: AuthSessionDto, phone: String): Session = withContext(ioDispatcher + NonCancellable) {
        val shop = dto.shop
        // A signed-in shop is a server shop, even if an older profile edit cleared its mark.
        sessionStore.current()?.takeIf { it.refreshToken != LOCAL_OFFLINE_TOKEN }?.let { wiper.markServerShop(it.shopId) }
        // Read before any wipe: profile edits and shop settings live only on this phone.
        val local = shopProfileRepository.getShopProfileStream().first()
        // The local DB may hold several profile rows (e.g. shop_default + shop_mathura_default): any foreign row means wipe,
        // unless another server shop still has unsynced entries here: then refuse and change nothing.
        // Legacy demo profiles (sync_status = 0) are wiped regardless.
        // Same phone under a new server shop id (e.g. the server was reset): same business, so keep its entries and re-push them.
        var rehome = false
        if (wiper.hasDataOutsideShop(shop.id)) {
            if (wiper.hasUnsyncedServerShopDataOutside(shop.id)) {
                if (!wiper.foreignShopsAllHavePhone(shop.id, shop.phoneNumber ?: phone)) throw AuthError.UnsyncedOtherShop
                rehome = true
            } else {
                wiper.wipeAll()
            }
        }
        val now = clock.now().toEpochMilliseconds()
        val sameBusiness = local?.takeIf { it.id == shop.id || rehome }
        shopProfileRepository.saveShopProfile(
            sameBusiness?.copy(
                id = shop.id,
                phoneNumber = shop.phoneNumber ?: phone,
                pinHash = "",
                updatedAt = now,
                syncStatus = 1,
                address = sameBusiness.address ?: shop.address,
                gstin = sameBusiness.gstin ?: shop.gstin,
                licenceNo = sameBusiness.licenceNo ?: shop.licenceNo,
            ) ?: ShopProfile(
                id = shop.id,
                shopName = shop.shopName,
                ownerName = shop.ownerName ?: "",
                mandiName = shop.mandiName ?: "",
                phoneNumber = shop.phoneNumber ?: phone,
                pinHash = "",
                createdAt = now,
                updatedAt = now,
                syncStatus = 1,
                address = shop.address,
                gstin = shop.gstin,
                licenceNo = shop.licenceNo,
            )
        )
        if (rehome) wiper.rehomeForeignRowsTo(shop.id)
        Session(shop.id, dto.accessToken, dto.refreshToken).also { sessionStore.save(it) }
    }
```

- [x] **Step 6: Run** `./gradlew jvmTest testDebugUnitTest :composeApp:assembleStagingDebug`. Expected `BUILD SUCCESSFUL`.
- [x] **Step 7: Commit** `fix(auth): keep unsynced entries and shop settings across sign-ins`.

---

### Task 1: Device id and the OTP calls (`core-data`)

**Files:**
- Create: `core-data/src/androidMain/kotlin/com/appwork/mandisamiti/data/auth/AndroidDeviceIdStore.kt`
- Create: `composeApp/src/androidMain/res/xml/data_extraction_rules.xml`; modify `composeApp/src/androidMain/AndroidManifest.xml`
- Modify: `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/auth/AuthDtos.kt`, `AuthApi.kt`, `AuthRepository.kt`
- Modify (call sites): `composeApp/src/androidMain/.../MainActivity.kt`, `composeApp/src/androidMain/.../sync/MandiSyncWorker.kt`, `composeApp/src/jvmMain/.../main.kt`, and the existing tests that call `AuthApi(`

**Interfaces produced:**
- `AuthApi(http: HttpClient, baseUrl: String, deviceId: () -> String)`
- `enum class OtpPurpose { SIGNUP, NEW_DEVICE, FORGOT_MPIN, LEGACY_RESET }`, `data class OtpSent(resendAfterS: Int, expiresInS: Int)`, `data class OtpPass(token: String, purpose: OtpPurpose)`
- `AuthRepository.requestOtp(phone, purpose): Result<OtpSent>`, `verifyOtp(phone, purpose, code): Result<OtpPass>`, `signup(phone, shopName, ownerName, mandiName, mpin, pass: String? = null)`, `login(phone, mpin, pass: String? = null)`, `resetMpin(phone, resetPass, newMpin): Result<Session>`

- [x] **Step 1: Device id store.** It uses its own preferences file, so logout (which clears the session file and the database) keeps the id. The manifest already sets `allowBackup="false"`.

```kotlin
package com.appwork.mandisamiti.data.auth

import android.content.Context
import java.util.UUID

/** One id per install. It survives logout, and a reinstall makes a new one (that phone then verifies by OTP again). */
class AndroidDeviceIdStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("mandisamiti_device", Context.MODE_PRIVATE)

    fun get(): String = synchronized(LOCK) {
        prefs.getString(KEY, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY, it).commit()
        }
    }

    private companion object {
        val LOCK = Any()
        const val KEY = "device_id"
    }
}
```

- [x] **Step 1b (Fix 8): the id never moves to another phone.** On Android 12+ some phones copy app data during device-to-device transfer even with `allowBackup="false"`. Create `data_extraction_rules.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<data-extraction-rules>
    <cloud-backup>
        <exclude domain="sharedpref" path="mandisamiti_device.xml" />
    </cloud-backup>
    <device-transfer>
        <exclude domain="sharedpref" path="mandisamiti_device.xml" />
    </device-transfer>
</data-extraction-rules>
```

In the manifest, on `<application>`, beside `android:allowBackup="false"`, add `android:dataExtractionRules="@xml/data_extraction_rules"`. The file name must match the preferences name in Step 1.

- [x] **Step 2: DTOs.** In `AuthDtos.kt` add the public types:

```kotlin
enum class OtpPurpose(internal val wire: String) {
    SIGNUP("signup"), NEW_DEVICE("new_device"), FORGOT_MPIN("forgot_mpin"), LEGACY_RESET("legacy_reset");

    internal companion object {
        fun fromWire(value: String): OtpPurpose? = entries.firstOrNull { it.wire == value }
    }
}

data class OtpSent(val resendAfterS: Int, val expiresInS: Int)

/** Proof of an OTP. Held in memory only. */
data class OtpPass(val token: String, val purpose: OtpPurpose)
```

Add inside `sealed class AuthError`:

```kotlin
    /** The server runs with OTP_MODE=off (501). */
    object OtpUnavailable : AuthError("OTP_UNAVAILABLE")
    object OtpDeliveryDown : AuthError("OTP_DELIVERY_UNAVAILABLE")
    data class OtpRateLimited(val retryAfterS: Int) : AuthError("OTP_RATE_LIMITED")
    data class OtpInvalid(val attemptsLeft: Int) : AuthError("OTP_INVALID")
    object OtpExpired : AuthError("OTP_EXPIRED")
    object OtpLocked : AuthError("OTP_LOCKED")
    object AccountNotFound : AuthError("ACCOUNT_NOT_FOUND")
    /** This phone must verify by OTP before the server accepts the MPIN. */
    object PassRequired : AuthError("PASS_REQUIRED")
    /** The pass is expired, used, or for something else: ask for a new code. */
    object PassRejected : AuthError("PASS_REJECTED")
```

Replace `SignupRequest`, `LoginRequest`, `RefreshRequest` and add the new bodies:

```kotlin
@Serializable internal data class SignupRequest(
    val phone: String,
    @SerialName("shop_name") val shopName: String,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("mandi_name") val mandiName: String,
    val mpin: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("signup_pass") val signupPass: String? = null,
)
@Serializable internal data class LoginRequest(
    val phone: String,
    val mpin: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("login_pass") val loginPass: String? = null,
)
@Serializable internal data class RefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("device_id") val deviceId: String,
)
@Serializable internal data class OtpRequestBody(
    val phone: String,
    val purpose: String,
    @SerialName("device_id") val deviceId: String,
)
@Serializable internal data class OtpSentResponse(
    @SerialName("resend_after_s") val resendAfterS: Int,
    @SerialName("expires_in_s") val expiresInS: Int,
)
@Serializable internal data class OtpVerifyBody(
    val phone: String,
    val purpose: String,
    val code: String,
    @SerialName("device_id") val deviceId: String,
)
@Serializable internal data class OtpVerifyResponse(
    @SerialName("pass_token") val passToken: String,
    val purpose: String,
)
@Serializable internal data class MpinResetBody(
    val phone: String,
    @SerialName("reset_pass") val resetPass: String,
    @SerialName("new_mpin") val newMpin: String,
    @SerialName("device_id") val deviceId: String,
)
```

- [x] **Step 3: API.** Replace the body of `class AuthApi` up to `private suspend inline fun call` with:

```kotlin
class AuthApi(private val http: HttpClient, private val baseUrl: String, private val deviceId: () -> String) {

    suspend fun checkPhone(phone: String): Result<Boolean> =
        call("check-phone", CheckPhoneRequest(phone)) { resp ->
            val r: CheckPhoneResponse = resp.body()
            r.isNewUser
        }

    suspend fun requestOtp(phone: String, purpose: OtpPurpose): Result<OtpSent> =
        call("otp/request", OtpRequestBody(phone, purpose.wire, deviceId())) {
            val r: OtpSentResponse = it.body()
            OtpSent(r.resendAfterS, r.expiresInS)
        }

    /** The returned purpose can differ from the request: a legacy account comes back as LEGACY_RESET. */
    suspend fun verifyOtp(phone: String, purpose: OtpPurpose, code: String): Result<OtpPass> =
        call("otp/verify", OtpVerifyBody(phone, purpose.wire, code, deviceId())) {
            val r: OtpVerifyResponse = it.body()
            val granted = OtpPurpose.fromWire(r.purpose) ?: throw AuthError.Invalid
            OtpPass(r.passToken, granted)
        }

    suspend fun signup(
        phone: String,
        shopName: String,
        ownerName: String,
        mandiName: String,
        mpin: String,
        pass: String? = null,
    ): Result<AuthSessionDto> =
        call("signup", SignupRequest(phone, shopName, ownerName, mandiName, mpin, deviceId(), pass), { status, _ ->
            when (status) {
                HttpStatusCode.Unauthorized -> AuthError.AccountDisabled
                HttpStatusCode.Conflict -> AuthError.PhoneAlreadyRegistered
                else -> null
            }
        }) { it.body<AuthSessionDto>() }

    suspend fun login(phone: String, mpin: String, pass: String? = null): Result<AuthSessionDto> =
        call("login", LoginRequest(phone, mpin, deviceId(), pass)) { it.body<AuthSessionDto>() }

    suspend fun resetMpin(phone: String, resetPass: String, newMpin: String): Result<AuthSessionDto> =
        call("mpin/reset", MpinResetBody(phone, resetPass, newMpin, deviceId())) { it.body<AuthSessionDto>() }

    suspend fun refresh(refreshToken: String): Result<Pair<String, String>> =
        call("refresh", RefreshRequest(refreshToken, deviceId()), { status, _ ->
            if (status == HttpStatusCode.Unauthorized) AuthError.SessionExpired else null
        }) {
            val r: RefreshResponse = it.body()
            r.accessToken to r.refreshToken
        }

    suspend fun logout(refreshToken: String): Result<Unit> =
        call("logout", RefreshRequest(refreshToken, deviceId())) { }
```

Replace the `call` signature and its failure line, and add `codedError` above `fallbackError`. Delete the now unused `detailString` and `detailCode` helpers.

```kotlin
    private suspend inline fun <reified Req : Any, R> call(
        path: String,
        body: Req,
        mapError: (HttpStatusCode, String) -> AuthError? = { _, _ -> null },
        parse: (HttpResponse) -> R,
    ): Result<R> {
```

```kotlin
                Result.failure(codedError(text) ?: mapError(response.status, text) ?: fallbackError(response.status))
```

```kotlin
    /** `{"detail": {"code": ...}}` from the contract. Null for string details and unknown codes. */
    private fun codedError(text: String): AuthError? {
        val detail = detailObject(text) ?: return null
        fun text(key: String) = runCatching { detail[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
        fun number(key: String) = runCatching { detail[key]?.jsonPrimitive?.intOrNull }.getOrNull() ?: 0
        return when (text("code")) {
            "MPIN_INVALID" -> AuthError.MpinInvalid(number("attempts_left"))
            "ACCOUNT_LOCKED" -> AuthError.AccountLocked
            "ACCOUNT_DISABLED" -> AuthError.AccountDisabled
            "ACCOUNT_EXISTS" -> AuthError.PhoneAlreadyRegistered
            "ACCOUNT_NOT_FOUND" -> AuthError.AccountNotFound
            "PASS_REQUIRED" -> AuthError.PassRequired
            "PASS_INVALID", "PASS_PURPOSE", "PASS_PHONE", "PASS_USED" -> AuthError.PassRejected
            "OTP_INVALID" -> AuthError.OtpInvalid(number("attempts_left"))
            "OTP_EXPIRED" -> AuthError.OtpExpired
            "OTP_LOCKED" -> AuthError.OtpLocked
            "OTP_RATE_LIMITED", "OTP_DEVICE_RATE_LIMITED", "OTP_DAILY_CAP" ->
                AuthError.OtpRateLimited(number("retry_after_s"))
            "OTP_DELIVERY_UNAVAILABLE" -> AuthError.OtpDeliveryDown
            "NOT_IMPLEMENTED" -> AuthError.OtpUnavailable
            else -> null
        }
    }
```

`REFRESH_REUSE`, `DEVICE_MISMATCH` and `INVALID_REFRESH` are left unmapped on purpose, so `refresh` turns all three into `SessionExpired`. `checkPhone` stays until Task 3.

- [x] **Step 4: Repository.** In `AuthRepository.kt` replace `signup` and `login` and add:

```kotlin
    suspend fun requestOtp(phone: String, purpose: OtpPurpose): Result<OtpSent> = api.requestOtp(phone, purpose)

    suspend fun verifyOtp(phone: String, purpose: OtpPurpose, code: String): Result<OtpPass> =
        api.verifyOtp(phone, purpose, code)

    suspend fun signup(phone: String, shopName: String, ownerName: String, mandiName: String, mpin: String, pass: String? = null): Result<Session> =
        api.signup(phone, shopName, ownerName, mandiName, mpin, pass).mapCatchingSuspend { adopt(it, phone) }

    suspend fun login(phone: String, mpin: String, pass: String? = null): Result<Session> =
        api.login(phone, mpin, pass).mapCatchingSuspend { adopt(it, phone) }

    suspend fun resetMpin(phone: String, resetPass: String, newMpin: String): Result<Session> =
        api.resetMpin(phone, resetPass, newMpin).mapCatchingSuspend { adopt(it, phone) }
```

- [x] **Step 5: Call sites.**

`MainActivity.kt`:

```kotlin
val deviceIds = com.appwork.mandisamiti.data.auth.AndroidDeviceIdStore(applicationContext)
val authApi = AuthApi(mandiHttpClient(), apiBaseUrl, deviceIds::get)
```

`MandiSyncWorker.kt`:

```kotlin
refresh = AuthApi(http, apiBaseUrl, com.appwork.mandisamiti.data.auth.AndroidDeviceIdStore(applicationContext)::get)::refresh
```

`main.kt` (desktop, in-memory session, so an in-memory id is enough):

```kotlin
val desktopDeviceId = java.util.UUID.randomUUID().toString()
val authApi = AuthApi(mandiHttpClient(), apiBaseUrl) { desktopDeviceId }
```

In the existing tests (`AuthApiTest`, `AuthRepositoryTest`, `RegisterViewModelTest`, `AccountExistsScreenTest`, `LogoutUseCaseTest`) add `{ "test-device-01" }` as the third argument of every `AuthApi(` call.

- [x] **Step 6: Run** `./gradlew jvmTest testDebugUnitTest :composeApp:assembleStagingDebug`. Expected `BUILD SUCCESSFUL`. If an old test asserts an exact request body or error that the contract changed, update that assertion to the contract and list it in the commit message. If a failure is not explained by this task, **STOP**.
- [x] **Step 7: Commit** `feat(auth): send a device id and add the OTP calls`.

---

### Task 2: Remember a refused session (`core-data`)

**Files:** Modify `core-data/src/commonMain/kotlin/com/appwork/mandisamiti/data/sync/SyncEngine.kt`

**Interfaces produced:** `SyncEngine.needsLoginNow(): Boolean`, `SyncEngine.observeNeedsLogin(): Flow<Boolean>` (`LOCAL_OFFLINE_TOKEN` already exists from Task 0A)

Today only the background worker sets `needs_login`. A refusal during a sync the user started is lost.

- [ ] **Step 1:** Add to `SyncEngine`, beside `needsLogin()`:

```kotlin
    /** Synchronous read, so the first frame after launch can already be the locked screen. */
    fun needsLoginNow(): Boolean = queries.getSyncMetadataLong(KEY_NEEDS_LOGIN).executeAsOneOrNull() == 1L

    fun observeNeedsLogin(): Flow<Boolean> =
        queries.getSyncMetadataLong(KEY_NEEDS_LOGIN).asFlow().mapToOneOrNull(ioDispatcher).map { it == 1L }

    private suspend fun noteAuthRefusal(error: Throwable?) {
        if (error is SyncAuthExpired) setNeedsLogin(true)
    }
```

Imports: `app.cash.sqldelight.coroutines.asFlow`, `app.cash.sqldelight.coroutines.mapToOneOrNull`, `kotlinx.coroutines.flow.Flow`, `kotlinx.coroutines.flow.map`, `com.appwork.mandisamiti.data.sync.remote.SyncAuthExpired`.

- [ ] **Step 2:** In `pushThenPull`, add `noteAuthRefusal(result.exceptionOrNull())` on the line before `recordSync(...)`. In `syncFull`, add `noteAuthRefusal((result as? SyncResult.Failure)?.error)` on the line before `recordSync(...)`. Leave the worker's own `setNeedsLogin(true)` in place.
- [ ] **Step 3:** Run `./gradlew jvmTest :composeApp:assembleStagingDebug`. Expected `BUILD SUCCESSFUL`.
- [ ] **Step 4: Commit** `feat(auth): remember a refused session from any sync`.

**Do not** add a refresh lock. `KtorMandiSyncApiClient.kt` already has one file-level `refreshLock` for the whole process.

---

### Task 3: The sign-in flow (`RegisterViewModel`)

**Files:**
- Modify: `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/auth/RegisterViewModel.kt`
- Modify: `AuthApi.kt`, `AuthDtos.kt`, `AuthRepository.kt` (remove `checkPhone`, `CheckPhoneRequest`, `CheckPhoneResponse`)
- Modify tests: delete test functions that call `checkPhone` or `submitPhone`

**Interfaces produced:** `AuthStep { PHONE, ENTER_MPIN, OTP, NEW_SHOP, NEW_MPIN }`; functions `chooseLogin()`, `chooseNewShop()`, `forgotMpin()`, `resendCode()`, `onOtpChanged(String)`, `submitOtp()`, `submitMpin()`, `submitNewShop()`, `submitNewMpin()`, `goToExistingLogin()`, `goBackToPhone()`; constructor flag `startAtMpin`.

- [ ] **Step 1: Digits.** Replace `normalizePhoneDigits` with:

```kotlin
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
```

- [ ] **Step 2: State.** Set `enum class AuthStep { PHONE, ENTER_MPIN, OTP, NEW_SHOP, NEW_MPIN }`. Add to `RegisterUiState`:

```kotlin
    val otpCode: String = "",
    val otpPurpose: OtpPurpose? = null,
    val resendInS: Int = 0,
    /** The code was right but this number has no account. */
    val accountNotFound: Boolean = false,
    /** Fix 4: login, signup or reset is in flight, so Back and phone edits wait for the reply. */
    val isSubmitting: Boolean = false,
```

and the getter `val isOtpValid: Boolean get() = otpCode.length == 6`.

**Fix 5:** below the state class add the two functions that let the code step survive an activity restart. Only the step, number and purpose are saved, never a code, pass or MPIN.

```kotlin
/** "PURPOSE:phone" while a code is being typed, otherwise null. */
internal fun RegisterUiState.savedCodeStep(): String? =
    otpPurpose?.takeIf { step == AuthStep.OTP }?.let { "${it.name}:$phoneNumber" }

internal fun parseCodeStep(saved: String?): Pair<String, OtpPurpose>? {
    if (saved == null) return null
    val purpose = OtpPurpose.entries.firstOrNull { it.name == saved.substringBefore(':') } ?: return null
    val phone = saved.substringAfter(':')
    return if (phone.length == 10) phone to purpose else null
}
```

- [ ] **Step 3: Constructor.**

```kotlin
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
```

Keep `lastClickTime` and `isClickThrottled()`. Imports: `OtpPass`, `OtpPurpose`, `kotlinx.coroutines.Job`, `kotlinx.coroutines.delay`.

- [ ] **Step 4: Inputs.** Keep the shop, owner, mandi, MPIN and confirm handlers. In `onPhoneNumberChanged` add `pass = null`, `pendingMpin = null`, and `accountNotFound = false` in the `copy`. **Fix 4:** make its first lines:

```kotlin
        if (_uiState.value.isSubmitting) return
        if (normalizePhoneDigits(value) != _uiState.value.phoneNumber && otpJob?.isActive == true) {
            otpJob?.cancel()
            _uiState.update { it.copy(isLoading = false) }
        }
```

(`value` is the handler's parameter; keep its existing name if it differs.) Add:

```kotlin
    fun onOtpChanged(value: String) {
        _uiState.update { it.copy(otpCode = asciiDigits(value).take(6), generalErrorMessage = null) }
    }
```

- [ ] **Step 5: Actions.** Delete `submitPhone`, `submitNewShop`, `submitMpin`, `goToExistingLogin`, `goBackToPhone`, `resetToPhone` and `fail`, then add:

```kotlin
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
```

- [ ] **Step 6:** Remove `checkPhone` from `AuthApi` and `AuthRepository`, and delete `CheckPhoneRequest` and `CheckPhoneResponse`. Delete the test functions that use them or `submitPhone`.
- [ ] **Step 7:** Commit together with Task 4 (the screen does not compile until then).

---

### Task 4: The screens (`RegisterScreen.kt`)

**Files:** Modify `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/auth/RegisterScreen.kt`

- [ ] **Step 1: Back handling.** Replace the `MandiBackHandler` block with:

```kotlin
    if (uiState.step != AuthStep.PHONE) {
        com.appwork.mandisamiti.platform.MandiBackHandler(onBack = viewModel::goBackToPhone)
    } else if (onBack != null) {
        com.appwork.mandisamiti.platform.MandiBackHandler(onBack = onBack)
    }
```

- [ ] **Step 2: Step dots.** Replace the second `StepDot` call with:

```kotlin
                        StepDot(
                            number = "2",
                            label = if (uiState.step == AuthStep.OTP) "कोड" else "MPIN",
                            isActive = uiState.step != AuthStep.PHONE,
                            isDone = false,
                        )
```

- [ ] **Step 3: Error card.** The condition stays `uiState.generalErrorMessage != null && uiState.step != AuthStep.ENTER_MPIN`, so OTP, new shop and new MPIN errors show in the card.
- [ ] **Step 4: Steps.** Replace the `when (uiState.step)` block with:

```kotlin
                when (uiState.step) {
                    AuthStep.PHONE -> PhoneSection(
                        phoneNumber = uiState.phoneNumber,
                        phoneError = uiState.phoneError,
                        isValid = uiState.isPhoneValid,
                        isLoading = uiState.isLoading,
                        onPhoneChange = viewModel::onPhoneNumberChanged,
                        onLogin = viewModel::chooseLogin,
                        onNewShop = viewModel::chooseNewShop,
                    )

                    AuthStep.ENTER_MPIN -> EnterMpinSection(
                        mpin = uiState.mpin,
                        isLoading = uiState.isLoading,
                        isValid = uiState.isEnterMpinValid,
                        errorMessage = uiState.generalErrorMessage,
                        onMpinChange = viewModel::onMpinChanged,
                        onSubmit = viewModel::submitMpin,
                        onForgotMpin = viewModel::forgotMpin,
                    )

                    AuthStep.OTP -> OtpSection(
                        phoneNumber = uiState.phoneNumber,
                        code = uiState.otpCode,
                        resendInS = uiState.resendInS,
                        isValid = uiState.isOtpValid,
                        isLoading = uiState.isLoading,
                        onCodeChange = viewModel::onOtpChanged,
                        onSubmit = viewModel::submitOtp,
                        onResend = viewModel::resendCode,
                    )

                    AuthStep.NEW_SHOP -> NewShopSection(
                        uiState = uiState,
                        onShopChange = viewModel::onShopNameChanged,
                        onOwnerChange = viewModel::onOwnerNameChanged,
                        onMandiChange = viewModel::onMandiNameChanged,
                        onMpinChange = viewModel::onMpinChanged,
                        onConfirmMpinChange = viewModel::onConfirmMpinChanged,
                        onSubmit = viewModel::submitNewShop,
                    )

                    AuthStep.NEW_MPIN -> NewMpinSection(
                        uiState = uiState,
                        onMpinChange = viewModel::onMpinChanged,
                        onConfirmMpinChange = viewModel::onConfirmMpinChanged,
                        onSubmit = viewModel::submitNewMpin,
                    )
                }
```

- [ ] **Step 5: Phone section.** Change its parameters `onSubmit: () -> Unit` to `onLogin: () -> Unit, onNewShop: () -> Unit`. In `keyboardActions` call `onLogin()` instead of `onSubmit()`. Replace the "आगे बढ़ें" button with:

```kotlin
            AuthActionButton(
                text = "लॉगिन करें",
                enabled = isValid && !isLoading,
                isLoading = false,
                onClick = onLogin,
                leadingIcon = Icons.Default.Lock,
                modifier = Modifier.testTag("auth-login"),
            )

            AuthActionButton(
                text = "नई दुकान जोड़ें",
                enabled = isValid,
                isLoading = isLoading,
                onClick = onNewShop,
                leadingIcon = Icons.Default.Store,
                containerColor = MandiSurfaceElevated,
                contentColor = MandiTextPrimary,
                modifier = Modifier.testTag("auth-new-shop"),
            )
```

- [ ] **Step 6: MPIN section.** Add parameter `onForgotMpin: () -> Unit` and, under the login button:

```kotlin
            AuthActionButton(
                text = "MPIN भूल गए?",
                enabled = !isLoading,
                isLoading = false,
                onClick = onForgotMpin,
                containerColor = MandiSurfaceElevated,
                contentColor = MandiTextPrimary,
                modifier = Modifier.testTag("auth-forgot-mpin"),
            )
```

- [ ] **Step 7: Two new sections**, below `EnterMpinSection`:

```kotlin
@Composable
private fun OtpSection(
    phoneNumber: String,
    code: String,
    resendInS: Int,
    isValid: Boolean,
    isLoading: Boolean,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onResend: () -> Unit,
) {
    val focusManager = LocalFocusManager.current

    AuthCard {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "व्हाट्सएप कोड दर्ज करें",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary,
            )
            Text(
                text = "+91 $phoneNumber पर 6 अंकों का कोड भेजा गया है",
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                color = MandiTextSecondary,
            )
            OutlinedTextField(
                value = code,
                onValueChange = onCodeChange,
                label = { Text("6-अंकीय कोड *") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        focusManager.clearFocus()
                        if (isValid && !isLoading) onSubmit()
                    }
                ),
                singleLine = true,
                textStyle = mpinTextStyle(),
                modifier = Modifier.fillMaxWidth().testTag("auth-otp-code"),
                colors = textFieldColors(),
            )
            AuthActionButton(
                text = "कोड जाँचें",
                enabled = isValid,
                isLoading = isLoading,
                onClick = onSubmit,
                leadingIcon = Icons.Default.Check,
                modifier = Modifier.testTag("auth-otp-submit"),
            )
            AuthActionButton(
                text = if (resendInS > 0) "नया कोड $resendInS सेकंड में" else "नया कोड भेजें",
                enabled = resendInS == 0 && !isLoading,
                isLoading = false,
                onClick = onResend,
                containerColor = MandiSurfaceElevated,
                contentColor = MandiTextPrimary,
                modifier = Modifier.testTag("auth-otp-resend"),
            )
        }
    }
}

@Composable
private fun NewMpinSection(
    uiState: RegisterUiState,
    onMpinChange: (String) -> Unit,
    onConfirmMpinChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    AuthCard {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "नया MPIN बनाएँ",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MandiTextPrimary,
            )
            Text(
                text = "बाकी सभी फ़ोन से लॉगआउट हो जाएगा",
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                color = MandiTextSecondary,
            )
            OutlinedTextField(
                value = uiState.mpin,
                onValueChange = onMpinChange,
                label = { Text("नया MPIN *") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
                singleLine = true,
                textStyle = mpinTextStyle(),
                modifier = Modifier.fillMaxWidth().testTag("auth-new-mpin"),
                colors = textFieldColors(),
            )
            OutlinedTextField(
                value = uiState.confirmMpin,
                onValueChange = onConfirmMpinChange,
                label = { Text("MPIN दोबारा *") },
                visualTransformation = PasswordVisualTransformation(),
                isError = uiState.confirmMpinError != null,
                supportingText = {
                    uiState.confirmMpinError?.let { Text(it, color = MandiRedText, fontSize = 11.sp) }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                singleLine = true,
                textStyle = mpinTextStyle(),
                modifier = Modifier.fillMaxWidth().testTag("auth-confirm-mpin"),
                colors = textFieldColors(),
            )
            AuthActionButton(
                text = "MPIN सेव करें",
                enabled = uiState.isMpinValid,
                isLoading = uiState.isLoading,
                onClick = onSubmit,
                leadingIcon = Icons.Default.Check,
                modifier = Modifier.testTag("auth-new-mpin-submit"),
            )
        }
    }
}
```

`AccountNotFound` needs no extra card: its message shows in the error card on the phone step, above the "नई दुकान जोड़ें" button.

- [ ] **Step 8:** Run `./gradlew jvmTest testDebugUnitTest :composeApp:assembleStagingDebug`. Expected `BUILD SUCCESSFUL`. `AccountExistsScreenTest` may still press the old "आगे बढ़ें" button: change it to press the `auth-new-shop` node and return `501` from `otp/request` in its mock engine.
- [ ] **Step 9: Commit** `feat(auth): OTP sign-in, signup and MPIN reset screens`.

---

### Task 5: Lock on a refused session (`App.kt`)

**Files:** Create `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/ui/auth/SessionLock.kt`; modify `composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/App.kt`, `core-data/.../data/auth/LocalDataWiper.kt`, `AuthRepository.kt`

- [ ] **Step 0 (Fix 1): a shop switch must not drop the lock.** `wipeAll()` deletes `needs_login` while the login is still running. In `LocalDataWiper.kt` change the signature and the first lines of the transaction (import `com.appwork.mandisamiti.data.sync.SyncEngine`):

```kotlin
    suspend fun wipeAll(keepNeedsLogin: Boolean = false) {
        val q = database.appDatabaseQueries
        database.transaction {
            val needsLogin = q.getSyncMetadataLong(SyncEngine.KEY_NEEDS_LOGIN).executeAsOneOrNull()
            q.wipeSyncMetadata()
            if (keepNeedsLogin && needsLogin != null) q.setSyncMetadataLong(SyncEngine.KEY_NEEDS_LOGIN, needsLogin)
```

In `AuthRepository.adopt` call `wiper.wipeAll(keepNeedsLogin = true)`. Logout keeps calling `wipeAll()`. Only a successful login clears the flag (Step 4).

- [ ] **Step 1:**

```kotlin
package com.appwork.mandisamiti.ui.auth

import com.appwork.mandisamiti.Screen
import com.appwork.mandisamiti.data.auth.LOCAL_OFFLINE_TOKEN
import com.appwork.mandisamiti.data.auth.Session

/** Locked: the server refused this sign-in. Offline-only shops have no server sign-in to refuse. */
internal fun shouldLock(session: Session?, needsLogin: Boolean): Boolean =
    session != null && needsLogin && session.refreshToken != LOCAL_OFFLINE_TOKEN

/** Fix 6: screens where the user may be halfway through typing. A refusal waits until they leave. */
internal fun Screen.holdsDraft(): Boolean = when (this) {
    is Screen.BuyEntry, is Screen.BuyPayment, is Screen.SellEntry, is Screen.DealEntry,
    is Screen.GrainLendEntry, is Screen.ExpenseEntry, is Screen.UdhaarPerson,
    is Screen.PartyLedger, is Screen.DailyRegister, is Screen.SixR -> true
    else -> false
}
```

- [ ] **Step 2:** In `App.kt` change the route class to `data class Register(val isReLogin: Boolean = false, val isLocked: Boolean = false) : Screen`.
- [ ] **Step 3:** Replace the `var session` and `var currentScreen` lines with (Fix 5 and Fix 6):

```kotlin
    var session by remember { mutableStateOf(sessionStore.current()) }
    // Fix 5: survives an activity restart, so a user coming back from WhatsApp is still on the code step.
    var codeStepDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var currentScreen by remember {
        mutableStateOf<Screen>(
            when {
                session == null -> Screen.Register()
                codeStepDraft != null -> Screen.Register(isReLogin = true)
                else -> Screen.Home
            }
        )
    }
    var needsLogin by remember { mutableStateOf(syncEngine.needsLoginNow()) }
    // Fix 6: the entry screen that was open when the server refused the session. It stays until the user leaves it.
    var draftScreen by remember { mutableStateOf<Screen?>(null) }
    LaunchedEffect(Unit) {
        syncEngine.observeNeedsLogin().collect { refused ->
            if (refused && !needsLogin) draftScreen = currentScreen.takeIf { it.holdsDraft() }
            needsLogin = refused
        }
    }
```

Then replace the two lines that compute `screen` with:

```kotlin
        val activeSession = session
        // Every shop-scoped screen needs a session; a refused one locks to the MPIN screen and keeps local entries.
        val screen = when {
            activeSession == null -> Screen.Register()
            shouldLock(activeSession, needsLogin) && currentScreen != draftScreen ->
                Screen.Register(isReLogin = true, isLocked = true)
            else -> currentScreen
        }
```

Delete the later line `val needsLogin by produceState(false, shopId) { value = syncEngine.needsLogin() }`. The Home screen keeps receiving `needsLogin`, which now shows the old banner only for offline-only shops. Remove the `produceState` import if unused.

- [ ] **Step 4:** In the `is Screen.Register ->` branch, delete the `shopProfile` collection and the old `prefillPhone` line, and use:

```kotlin
                // Fix 1: read once. A shop switch wipes the profile mid-login, and a new value would recreate the view model.
                val prefillPhone = remember(screen.isReLogin) {
                    if (screen.isReLogin) database.appDatabaseQueries.getShopProfile().executeAsOneOrNull()?.phone_number else null
                }
                val registerViewModel = remember(screen.isReLogin, screen.isLocked) {
                    RegisterViewModel(
                        authRepository = authRepo,
                        ttsManager = ttsManager,
                        viewModelScope = coroutineScope,
                        initialPhoneNumber = prefillPhone,
                        startAtMpin = screen.isLocked,
                        restoredCodeStep = codeStepDraft,
                    )
                }
                LaunchedEffect(registerViewModel) {
                    registerViewModel.uiState.collect { codeStepDraft = it.savedCodeStep() }
                }
```

Replace `onRegistrationSuccess` and `onBack` with:

```kotlin
                    onRegistrationSuccess = { newSession ->
                        // Use the session AuthRepository returned (already saved): no read-back that could fail silently.
                        // Fix 1: switch session and route first, clear the lock last. The lock screen stays up until the
                        // flag clears, so the old shop's screen can never show in between.
                        session = newSession
                        currentScreen = Screen.FirstSync
                        syncScheduler.schedulePeriodicSync()
                        coroutineScope.launch {
                            syncEngine.setNeedsLogin(false)
                            syncScheduler.scheduleOneTimeSync()
                            analytics.track(AnalyticsEventName.LOGIN_SUCCESS)
                        }
                    },
                    onBack = if (!screen.isLocked && (screen.isReLogin || activeSession != null)) {
                        { currentScreen = Screen.Home }
                    } else null
```

- [ ] **Step 5:** Run `./gradlew jvmTest testDebugUnitTest :composeApp:assembleStagingDebug`. Expected `BUILD SUCCESSFUL`.
- [ ] **Step 6: Commit** `feat(auth): lock to the MPIN screen when the server refuses the session`.

---

### Task 6: Staging server with `OTP_MODE=optional`

- [ ] **Step 1: STOP.** Ask Vivek for a yes to deploy `ag/otp-app` to staging, and whether the Meta items are ready: app with WhatsApp, phone number id, approved authentication template (name and language), system-user token, app secret, verify token. Vivek types them into `/opt/mandisamiti-staging/.env.staging` on the server. You never see or print the values.
- [ ] **Step 2: Check the keys are set, without values:**

```bash
ssh appworx-core-vps 'cd /opt/mandisamiti-staging && for k in OTP_MODE OTP_PEPPER AUTH_EVENT_PEPPER WHATSAPP_SENDER WHATSAPP_TOKEN WHATSAPP_PHONE_NUMBER_ID WHATSAPP_APP_SECRET WHATSAPP_VERIFY_TOKEN WHATSAPP_TEMPLATE_NAME WHATSAPP_TEMPLATE_LANG; do if grep -qE "^$k=.+" .env.staging; then echo "$k set"; else echo "$k missing"; fi; done; grep -qx "OTP_MODE=optional" .env.staging && echo "mode optional"; grep -qx "WHATSAPP_SENDER=whatsapp" .env.staging && echo "sender whatsapp"'
```

Expected: ten `set` lines, `mode optional`, `sender whatsapp`. Anything missing: **STOP** and name the key.

- [ ] **Step 3: Back up the staging database** (staging was last seen at Alembic `0003_six_r_entries`; this deploy runs `0004` to `0006`, never yet run on staging data):

```bash
ssh appworx-core-vps 'mkdir -p /root/backups && cd /opt/mandisamiti-staging && docker compose --env-file .env.staging -f docker-compose.staging.yml exec -T db pg_dump -U mandi_staging_user mandisamiti_staging > /root/backups/staging-before-otp-$(date +%Y%m%d-%H%M).sql && ls -l /root/backups | tail -1'
```

Expected: a non-empty file.

- [ ] **Step 4: Deploy** from the worktree. The `.venv` link lets the script run pytest; rsync excludes it.

```bash
cd /Users/appworx/Desktop/ms-otp-app-wt
ln -s /Users/appworx/Desktop/Vivek-K/projects/MandiSamiti/backend/.venv backend/.venv
bash backend/scripts/deploy_staging.sh
rm backend/.venv
```

Expected: pytest passes, migrations reach `0006_six_r_other_serials`, smoke test passes. A migration failure: **STOP**, report the redacted error, do not edit migrations.

- [ ] **Step 5: Probe** with an invalid body, which sends no message:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://64.227.142.180:8060/api/v1/auth/otp/request -H 'Content-Type: application/json' -d '{}'
```

Expected `422`.

---

### Task 7: Redmi check and Vivek's sign-off

Staging build only. The app id ends in `.staging`. **Before installing**, open any existing staging install and confirm nothing is waiting to sync. Do not uninstall or clear app data without Vivek's yes.

- [ ] Build and install: `./gradlew :composeApp:assembleStagingDebug`, then `adb -s d93c743 install -r <apk path printed by the build>`.
- [ ] Ask Vivek for the test phone number to use. One question. Rows 12 and 13 need a second test number; ask for it when you reach them.
- [ ] **Fix 8:** run `./gradlew :composeApp:processStagingDebugManifest` and confirm the merged manifest has `dataExtractionRules`. A real device-to-device transfer is not tested: list it as unverified.
- [ ] Check each row on the device, in light and dark, and record pass or fail with a screenshot:

| # | Action | Expected |
| --- | --- | --- |
| 1 | New number, नई दुकान जोड़ें | WhatsApp code arrives, shop form opens, signup reaches home |
| 2 | Wrong code once | "कोड गलत है" with attempts left |
| 3 | Resend | Disabled for 60 seconds, then sends |
| 4 | Log out, log in with the same number | MPIN only, no code |
| 5 | MPIN भूल गए? | Code, new MPIN, home. Old MPIN refused afterwards |
| 6 | New shop with a registered number | "पहले से रजिस्टर्ड" card, its login button opens MPIN |
| 7 | Airplane mode, add an entry, reconnect | No lock, entry syncs |
| 8 | Add an unsynced entry offline, end the session on the server (below), reconnect, sync | Locked MPIN screen, no back to home; after login the entry is still there and syncs |
| 9 | Close and reopen while locked | Still locked |
| 10 | Every auth screen at 390dp width and large font | No clipped or sideways-scrolling content, no emoji |
| 11 | Before row 8, edit the shop name and address in Settings and turn sound off. Check after the row 8 login | All three unchanged |
| 12 | While locked in row 8 (entry still unsynced), Back, log in to a second test shop | Refused with the other-shop message. The first shop's entry is still there |
| 13 | Lock again with everything synced, log in to the second test shop. Tap Back while it is loading | Back does nothing while loading, the lock stays until the second shop opens, the first shop never flashes |
| 14 | On the code step, open WhatsApp, change theme and font size, return | Same number and code step, the code still works |
| 15 | Request a code, press Back or change the number before the reply (slow network) | The late reply does nothing |
| 16 | Fill half a sell form, end the session on the server, wait for a sync | The form stays. Saving or leaving it opens the lock, and the entry is kept |

For row 8, with Vivek's yes, revoke only the test shop's tokens (replace `<test phone>`):

```bash
ssh appworx-core-vps "cd /opt/mandisamiti-staging && docker compose --env-file .env.staging -f docker-compose.staging.yml exec -T db psql -U mandi_staging_user -d mandisamiti_staging -c \"UPDATE refresh_tokens SET revoked_at = (extract(epoch from now())*1000)::bigint, revoked_reason = 'logout' WHERE revoked_at IS NULL AND user_id IN (SELECT id FROM users WHERE phone_number = '<test phone>');\""
```

Check the table and column names first with `\d refresh_tokens` and `\d users`. The sync keeps working until the access token expires, so wait for that or ask Vivek how to shorten the test.

- [ ] Not coverable here: the new-device code in `required` mode and the 30-day session end. List both as unverified.
- [ ] **STOP.** Give Vivek the results and ask whether the flow is final. Fix what Vivek reports, then repeat the affected rows.

---

### Task 8: Tests (after Vivek accepts the flow)

**Files:** Modify `AuthApiTest.kt`, `RegisterViewModelTest.kt`, `LocalDataWiperTest.kt`; create `composeApp/src/jvmTest/kotlin/com/appwork/mandisamiti/ui/auth/SessionLockTest.kt`

- [ ] **Step 1: Lock rule.**

```kotlin
package com.appwork.mandisamiti.ui.auth

import com.appwork.mandisamiti.data.auth.LOCAL_OFFLINE_TOKEN
import com.appwork.mandisamiti.data.auth.Session
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionLockTest {
    private val real = Session("s1", "a", "r")

    @Test fun refusedServerSessionLocks() = assertTrue(shouldLock(real, needsLogin = true))
    @Test fun healthySessionStaysOpen() = assertFalse(shouldLock(real, needsLogin = false))
    @Test fun offlineOnlyShopNeverLocks() =
        assertFalse(shouldLock(Session("s1", LOCAL_OFFLINE_TOKEN, LOCAL_OFFLINE_TOKEN), needsLogin = true))
    @Test fun noSessionIsNotALock() = assertFalse(shouldLock(null, needsLogin = true))
    @Test fun entryScreensDeferTheLock() = assertTrue(Screen.SellEntry().holdsDraft())
    @Test fun homeDoesNotDeferTheLock() = assertFalse(Screen.Home.holdsDraft())
    @Test fun codeStepRoundTrips() {
        val state = RegisterUiState(phoneNumber = "9837123456", step = AuthStep.OTP, otpPurpose = OtpPurpose.NEW_DEVICE)
        assertEquals("9837123456" to OtpPurpose.NEW_DEVICE, parseCodeStep(state.savedCodeStep()))
        assertNull(state.copy(step = AuthStep.NEW_SHOP).savedCodeStep())
        assertNull(parseCodeStep("junk"))
    }
}
```

Imports: `com.appwork.mandisamiti.Screen`, `com.appwork.mandisamiti.data.auth.OtpPurpose`, `kotlin.test.assertEquals`, `kotlin.test.assertNull`.

Add to `LocalDataWiperTest` (**Fix 1**; follow that file's way of building the database):

```kotlin
    @Test
    fun shopSwitchWipeKeepsTheLock_logoutWipeClearsIt() = runTest {
        val db = createTestDatabase()
        val q = db.appDatabaseQueries
        q.setSyncMetadataLong(SyncEngine.KEY_NEEDS_LOGIN, 1L)

        LocalDataWiper(db).wipeAll(keepNeedsLogin = true)
        assertEquals(1L, q.getSyncMetadataLong(SyncEngine.KEY_NEEDS_LOGIN).executeAsOneOrNull())

        LocalDataWiper(db).wipeAll()
        assertNull(q.getSyncMetadataLong(SyncEngine.KEY_NEEDS_LOGIN).executeAsOneOrNull())
    }
```

- [ ] **Step 2: API tests**, added to `AuthApiTest` (its `api`, `json`, `bodyJson`, `error` helpers exist):

```kotlin
    @Test
    fun login_sendsDeviceId_andOmitsAnAbsentPass() = runTest {
        val reqs = mutableListOf<HttpRequestData>()
        api(reqs) { json(HttpStatusCode.OK, sessionJson) }.login("9837123456", "1234")
        val body = reqs.single().bodyJson()
        assertEquals("\"test-device-01\"", body["device_id"].toString())
        assertFalse("login_pass" in body)
    }

    @Test
    fun contractCodes_mapToAuthErrors() = runTest {
        val cases = listOf(
            401 to "PASS_REQUIRED" to AuthError.PassRequired,
            401 to "PASS_USED" to AuthError.PassRejected,
            401 to "OTP_EXPIRED" to AuthError.OtpExpired,
            401 to "OTP_LOCKED" to AuthError.OtpLocked,
            404 to "ACCOUNT_NOT_FOUND" to AuthError.AccountNotFound,
            409 to "ACCOUNT_EXISTS" to AuthError.PhoneAlreadyRegistered,
            501 to "NOT_IMPLEMENTED" to AuthError.OtpUnavailable,
            503 to "OTP_DELIVERY_UNAVAILABLE" to AuthError.OtpDeliveryDown,
            429 to "OTP_DAILY_CAP" to AuthError.OtpRateLimited(0),
        )
        for ((response, expected) in cases) {
            val (status, code) = response
            val r = api { json(HttpStatusCode.fromValue(status), """{"detail":{"code":"$code"}}""") }
                .verifyOtp("9837123456", OtpPurpose.SIGNUP, "123456")
            assertEquals(expected, r.error(), code)
        }
    }

    @Test
    fun refresh_reuseAndMismatch_areSessionExpired() = runTest {
        for (code in listOf("REFRESH_REUSE", "DEVICE_MISMATCH", "INVALID_REFRESH")) {
            val r = api { json(HttpStatusCode.Unauthorized, """{"detail":{"code":"$code"}}""") }.refresh("r")
            assertEquals(AuthError.SessionExpired, r.error(), code)
        }
    }

    @Test
    fun verifyOtp_returnsTheNarrowedPurpose() = runTest {
        val r = api { json(HttpStatusCode.OK, """{"pass_token":"p","purpose":"legacy_reset","expires_in_s":600,"is_new_user":true}""") }
            .verifyOtp("9837123456", OtpPurpose.SIGNUP, "123456")
        assertEquals(OtpPass("p", OtpPurpose.LEGACY_RESET), r.getOrThrow())
    }
```

Imports: `OtpPass`, `OtpPurpose`, `kotlin.test.assertFalse`.

- [ ] **Step 3: View model tests**, added to `RegisterViewModelTest`:

```kotlin
    private fun MockRequestHandleScope.sent() =
        json(HttpStatusCode.Accepted, """{"resend_after_s":60,"expires_in_s":300}""")

    private fun MockRequestHandleScope.verified(purpose: String) =
        json(HttpStatusCode.OK, """{"pass_token":"pass-1","purpose":"$purpose","expires_in_s":600,"is_new_user":false}""")

    private fun MockRequestHandleScope.refused(status: HttpStatusCode, code: String) =
        json(status, """{"detail":{"code":"$code"}}""")

    private suspend fun Fixture.toStep(step: AuthStep) { vm.uiState.first { it.step == step && !it.isLoading } }

    private fun Fixture.tapThen(action: () -> Unit) { clock.tap(); action() }

    @Test
    fun newDeviceLogin_asksForCode_thenLogsInWithTheSameMpin() = runTest {
        var logins = 0
        val f = fixture { req ->
            val path = req.url.encodedPath
            when {
                path.endsWith("login") -> if (logins++ == 0) refused(HttpStatusCode.Unauthorized, "PASS_REQUIRED")
                    else json(HttpStatusCode.OK, sessionJson)
                path.endsWith("otp/request") -> sent()
                else -> verified("new_device")
            }
        }
        f.vm.onPhoneNumberChanged("9837123456"); f.vm.chooseLogin()
        f.vm.onMpinChanged("1234"); f.tapThen(f.vm::submitMpin)
        f.toStep(AuthStep.OTP)
        f.vm.onOtpChanged("123456"); f.tapThen(f.vm::submitOtp)
        f.vm.uiState.first { it.completedSession != null }
        assertTrue(f.bodyOf("login")[1].contains("\"login_pass\":\"pass-1\""))
        assertTrue(f.bodyOf("login")[1].contains("\"mpin\":\"1234\""))
    }

    @Test
    fun newShop_withOtpOff_goesStraightToTheShopForm() = runTest {
        val f = fixture { refused(HttpStatusCode.NotImplemented, "NOT_IMPLEMENTED") }
        f.vm.onPhoneNumberChanged("9837123456"); f.tapThen(f.vm::chooseNewShop)
        f.toStep(AuthStep.NEW_SHOP)
        assertNull(f.vm.uiState.value.generalErrorMessage)
    }

    @Test
    fun legacyAccount_goesToNewMpin_andResetsWithThePass() = runTest {
        val f = fixture { req ->
            val path = req.url.encodedPath
            when {
                path.endsWith("otp/request") -> sent()
                path.endsWith("otp/verify") -> verified("legacy_reset")
                else -> json(HttpStatusCode.OK, sessionJson)
            }
        }
        f.vm.onPhoneNumberChanged("9837123456"); f.tapThen(f.vm::chooseNewShop)
        f.toStep(AuthStep.OTP)
        f.vm.onOtpChanged("123456"); f.tapThen(f.vm::submitOtp)
        f.toStep(AuthStep.NEW_MPIN)
        f.vm.onMpinChanged("4321"); f.vm.onConfirmMpinChanged("4321"); f.tapThen(f.vm::submitNewMpin)
        f.vm.uiState.first { it.completedSession != null }
        assertTrue(f.bodyOf("mpin/reset").single().contains("\"reset_pass\":\"pass-1\""))
    }

    @Test
    fun wrongCode_staysOnTheCodeStep_andClearsIt() = runTest {
        val f = fixture { req ->
            if (req.url.encodedPath.endsWith("otp/request")) sent()
            else json(HttpStatusCode.Unauthorized, """{"detail":{"code":"OTP_INVALID","attempts_left":4}}""")
        }
        f.vm.onPhoneNumberChanged("9837123456"); f.tapThen(f.vm::forgotMpin)
        f.toStep(AuthStep.OTP)
        f.vm.onOtpChanged("000000"); f.tapThen(f.vm::submitOtp)
        val s = f.vm.uiState.first { it.generalErrorMessage != null }
        assertEquals(AuthStep.OTP, s.step)
        assertEquals("", s.otpCode)
    }

    @Test
    fun changingTheNumber_dropsTheLateCodeReply() = runTest {
        val f = fixture { sent() }
        f.vm.onPhoneNumberChanged("9837123456"); f.tapThen(f.vm::chooseNewShop)
        f.vm.onPhoneNumberChanged("9837123457")
        testScheduler.advanceUntilIdle()
        assertEquals(AuthStep.PHONE, f.vm.uiState.value.step)
        assertFalse(f.vm.uiState.value.isLoading)
    }

    @Test
    fun backDuringLogin_isIgnored() = runTest {
        val f = fixture { json(HttpStatusCode.OK, sessionJson) }
        f.vm.onPhoneNumberChanged("9837123456"); f.vm.chooseLogin()
        f.vm.onMpinChanged("1234"); f.tapThen(f.vm::submitMpin)
        f.vm.goBackToPhone()
        assertEquals(AuthStep.ENTER_MPIN, f.vm.uiState.value.step)
        f.vm.uiState.first { it.completedSession != null }
    }

    @Test
    fun unknownNumber_afterACorrectCode_offersNewShop() = runTest {
        val f = fixture { req ->
            if (req.url.encodedPath.endsWith("otp/request")) sent()
            else refused(HttpStatusCode.NotFound, "ACCOUNT_NOT_FOUND")
        }
        f.vm.onPhoneNumberChanged("9837123456"); f.tapThen(f.vm::forgotMpin)
        f.toStep(AuthStep.OTP)
        f.vm.onOtpChanged("123456"); f.tapThen(f.vm::submitOtp)
        val s = f.vm.uiState.first { it.accountNotFound }
        assertEquals(AuthStep.PHONE, s.step)
    }
```

- [ ] **Step 4:** Run `./gradlew jvmTest testDebugUnitTest`. Expected all pass. A test that fails because of an app bug: use `superpowers:systematic-debugging`, fix the app, repeat the affected Task 7 row.
- [ ] **Step 5: Commit** `test(auth): cover the OTP app flow and the session lock`.

---

### Task 9: Record and hand back

- [ ] Append a `PROGRESS.md` entry (time, runtime, changes, real test counts, device rows passed, unverified list). In `FEATURES.json` add `otp-app-screens` with that evidence; set `passing` only if Task 7 and Task 8 are complete. `otp-s4-enforcement` stays as it is unless Vivek says otherwise. Add a `docs/STATUS.md` row. Run `python3 scripts/check_tracker.py`.
- [ ] Delete test-only screenshots and temp files.
- [ ] **STOP.** Ask Vivek whether to push `ag/otp-app` and open a PR into `feature/otp-login`.

## Out of this plan

Production deploy, `OTP_MODE=required`, PR #75, SMS channel, key rotation, `auth_events` purge, "log out from all phones".

Low review findings of 2026-12-01, not fixed here. Report them in Task 9, do not fix them:

- A refused refresh that finishes after re-login can lock the app again; a crash before `setNeedsLogin(false)` reopens locked.
- In `optional` mode, a rejected signup pass followed by a failed code request lets the next submit sign up with no pass.
- A rate-limited request can open the code screen with no message and a long countdown in seconds.
- A refusal during the logout push is not recorded.
- `MainActivity` saves `local_offline` over a session it cannot read.
- MPIN digits are not converted to ASCII (check stored MPINs before changing).

Limits of the fixes above: dialogs on Home do not defer the lock; an entry screen that stays open after saving stays unlocked until the user leaves it; after an activity restart, steps after the code (new shop, new MPIN) start over.

## Known risk to report, not fix

If the server rotates a refresh token and the reply is lost on a weak network, the next refresh counts as reuse. In `optional` or `required` mode the app then locks, and in `required` mode that phone needs a new code. This follows the contract.
