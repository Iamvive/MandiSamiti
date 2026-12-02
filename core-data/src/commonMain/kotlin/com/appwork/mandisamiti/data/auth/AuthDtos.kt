package com.appwork.mandisamiti.data.auth

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ShopDto(
    val id: String,
    @SerialName("shop_name") val shopName: String,
    @SerialName("owner_name") val ownerName: String? = null,
    @SerialName("mandi_name") val mandiName: String? = null,
    @SerialName("phone_number") val phoneNumber: String? = null,
    @SerialName("address") val address: String? = null,
    @SerialName("gstin") val gstin: String? = null,
    @SerialName("licence_no") val licenceNo: String? = null,
)

@Serializable
data class AuthSessionDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    val shop: ShopDto,
)

enum class OtpPurpose(internal val wire: String) {
    SIGNUP("signup"), NEW_DEVICE("new_device"), FORGOT_MPIN("forgot_mpin"), LEGACY_RESET("legacy_reset");

    internal companion object {
        fun fromWire(value: String): OtpPurpose? = entries.firstOrNull { it.wire == value }
    }
}

data class OtpSent(val resendAfterS: Int, val expiresInS: Int)

/** Proof of an OTP. Held in memory only. */
data class OtpPass(val token: String, val purpose: OtpPurpose)

sealed class AuthError(message: String) : Exception(message) {
    data class MpinInvalid(val attemptsLeft: Int) : AuthError("MPIN_INVALID")
    /** Too many wrong MPINs for this phone; server locks it for 24h. */
    object AccountLocked : AuthError("ACCOUNT_LOCKED")
    /** Server refused: account deactivated, or legacy staff account that cannot self re-onboard. */
    object AccountDisabled : AuthError("ACCOUNT_DISABLED")
    object PhoneAlreadyRegistered : AuthError("PHONE_ALREADY_REGISTERED")
    object SessionExpired : AuthError("SESSION_EXPIRED")
    /** Server rejected the input (400 or 422 validation). */
    object Invalid : AuthError("INVALID")
    /** This phone holds another server shop's unsynced entries; login refused so they are not wiped. */
    object UnsyncedOtherShop : AuthError("UNSYNCED_OTHER_SHOP")
    data class Network(val causeMessage: String) : AuthError("NETWORK")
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
}

@Serializable internal data class CheckPhoneRequest(val phone: String)
@Serializable internal data class CheckPhoneResponse(@SerialName("is_new_user") val isNewUser: Boolean)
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
@Serializable internal data class RefreshResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
)
