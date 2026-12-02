package com.appwork.mandisamiti.data.auth

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val authJson = Json { ignoreUnknownKeys = true }

fun mandiHttpClient(engine: HttpClientEngine? = null): HttpClient {
    val config: io.ktor.client.HttpClientConfig<*>.() -> Unit = {
        install(ContentNegotiation) { json(authJson) }
    }
    return if (engine == null) HttpClient(config) else HttpClient(engine, config)
}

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

    /**
     * POSTs [body]; non-2xx goes through [mapError] (null falls back to [fallbackError]), 2xx through [parse].
     * IO and parse failures become [AuthError]; CancellationException always propagates.
     */
    private suspend inline fun <reified Req : Any, R> call(
        path: String,
        body: Req,
        mapError: (HttpStatusCode, String) -> AuthError? = { _, _ -> null },
        parse: (HttpResponse) -> R,
    ): Result<R> {
        return try {
            val response = http.post("$baseUrl/api/v1/auth/$path") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            if (response.status.value in 200..299) {
                Result.success(parse(response))
            } else {
                val text = try { response.bodyAsText() } catch (e: CancellationException) { throw e } catch (e: Exception) { "" }
                Result.failure(codedError(text) ?: mapError(response.status, text) ?: fallbackError(response.status))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AuthError) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(AuthError.Network(e.message ?: e::class.simpleName ?: "IO error"))
        }
    }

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

    /** 400/422 = server rejected our input; anything else unmapped stays a network-style failure. */
    private fun fallbackError(status: HttpStatusCode): AuthError = when (status) {
        HttpStatusCode.BadRequest, HttpStatusCode.UnprocessableEntity -> AuthError.Invalid
        else -> AuthError.Network("HTTP ${status.value}")
    }

    private fun detailElement(text: String) =
        runCatching { authJson.parseToJsonElement(text).jsonObject["detail"] }.getOrNull()

    private fun detailObject(text: String): JsonObject? =
        runCatching { detailElement(text)?.jsonObject }.getOrNull()
}
