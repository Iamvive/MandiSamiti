package com.appwork.mandisamiti.domain.sixr

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class FillStateMachineTest {

    private class FakePortalPage : PortalPage {
        var path: String? = "/Account/Login"
        var passwordPresent: Boolean = true
        var pageReady: Boolean = true
        var otpModalVisible: Boolean = false
        var clickSucceeds: Boolean = true
        var alertText: String? = null
        val values = mutableMapOf<String, String>()
        var onAfterClick: (() -> Unit)? = null

        override suspend fun open(path: String): Boolean {
            this.path = path
            return true
        }

        override suspend fun currentPath(): String? = path

        override suspend fun check(targets: List<PortalTarget>): List<String> = emptyList()

        override suspend fun loadedWithout(name: String): Boolean = pageReady && !passwordPresent

        override suspend fun set(name: String, value: String): Boolean {
            values[name] = value
            return true
        }

        override suspend fun options(name: String): List<PortalOption> = emptyList()

        override suspend fun read(names: List<String>): Map<String, String> =
            names.mapNotNull { key -> values[key]?.let { key to it } }.toMap()

        override suspend fun click(selector: String, forbidden: List<String>): Boolean {
            if (!clickSucceeds) return false
            onAfterClick?.invoke()
            return true
        }

        override suspend fun exists(selector: String): Boolean =
            otpModalVisible && selector.contains("OTP", ignoreCase = true)

        override suspend fun text(): String = ""

        override suspend fun rows(rowSelector: String): List<List<String>> = emptyList()

        override suspend fun captchaImage(selector: String): ByteArray? = null

        override suspend fun confirm(saveSelector: String, yesSelector: String, timeoutMs: Long): Boolean = false

        override fun takeAlert(): String? = alertText.also { alertText = null }
    }

    private fun machine(page: FakePortalPage, timeoutMs: Long = 1_000L): FillStateMachine =
        FillStateMachine(
            page = page,
            map = FieldMap.bundled().copy(timeoutMs = timeoutMs),
            saveCropCache = { _, _ -> },
        )

    @Test
    fun loginReturnsLoggedInWhenAlreadyOnFormPath() = runTest {
        val page = FakePortalPage().apply { path = FieldMap.bundled().formPath }
        assertEquals(LoginOutcome.LOGGED_IN, machine(page).login("user", "pass", "cap"))
    }

    @Test
    fun loginReturnsLoggedInWhenPasswordFieldDisappearsAfterSubmit() = runTest {
        val page = FakePortalPage().apply {
            onAfterClick = {
                path = "/Traders/index"
                passwordPresent = false
            }
        }
        val outcome = machine(page).login("trader1", "secret", "AB12")
        assertEquals(LoginOutcome.LOGGED_IN, outcome)
        assertEquals("trader1", page.values[FieldMap.bundled().login.username])
        assertEquals("secret", page.values[FieldMap.bundled().login.password])
        assertEquals("AB12", page.values[FieldMap.bundled().login.captchaInput])
    }

    @Test
    fun loginReturnsNeedsOtpWhenCheckOtpModalAppears() = runTest {
        val page = FakePortalPage().apply {
            onAfterClick = {
                otpModalVisible = true
            }
        }
        assertEquals(LoginOutcome.NEEDS_OTP, machine(page).login("trader1", "secret", "AB12"))
    }

    @Test
    fun loginReturnsNeedsOtpWhenPathIsCheckOtpEvenWithoutPasswordField() = runTest {
        val page = FakePortalPage().apply {
            onAfterClick = {
                path = "/Account/CheckOTP"
                passwordPresent = false
            }
        }
        assertEquals(LoginOutcome.NEEDS_OTP, machine(page).login("trader1", "secret", "AB12"))
    }

    @Test
    fun loginReturnsFailedOnTimeout() = runTest {
        val page = FakePortalPage()
        assertEquals(LoginOutcome.FAILED, machine(page, timeoutMs = 500L).login("trader1", "secret", "AB12"))
    }

    @Test
    fun loginReturnsFailedOnPortalAlertOrMissingSubmit() = runTest {
        val alertPage = FakePortalPage().apply {
            onAfterClick = { alertText = "Invalid captcha" }
        }
        assertEquals(LoginOutcome.FAILED, machine(alertPage).login("trader1", "secret", "AB12"))

        val brokenSubmitPage = FakePortalPage().apply { clickSucceeds = false }
        assertEquals(LoginOutcome.FAILED, machine(brokenSubmitPage).login("trader1", "secret", "AB12"))
    }
}
