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
