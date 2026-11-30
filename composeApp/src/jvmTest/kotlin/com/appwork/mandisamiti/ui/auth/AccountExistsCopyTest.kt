package com.appwork.mandisamiti.ui.auth

import com.appwork.mandisamiti.support.MandiSupport
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AccountExistsCopyTest {
    private val hindi =
        "यह नंबर पहले से रजिस्टर्ड है। अपने पुराने पिन से लॉगिन करें। पिन याद नहीं? सहायता से संपर्क करें।"
    private val english =
        "This number is already registered. Log in with your existing PIN. Forgot it? Contact support."

    @Test
    fun messageCopyIsInStringResourcesAndMarkedPending() {
        val root = repoRoot()
        val hi = File(root, "composeApp/src/commonMain/composeResources/values/strings.xml").readText()
        val en = File(root, "composeApp/src/commonMain/composeResources/values-en/strings.xml").readText()
        assertTrue(hi.contains("PENDING OWNER APPROVAL"))
        assertTrue(en.contains("PENDING OWNER APPROVAL"))
        assertTrue(hi.contains(hindi))
        assertTrue(en.contains(english))
        assertTrue("9368299074" !in hi && "9368299074" !in en)
    }

    @Test
    fun supportNumberIsOneConstantAndBuildsCallAndWhatsApp() {
        assertEquals("tel:+919368299074", MandiSupport.callUri())
        assertEquals("https://wa.me/919368299074", MandiSupport.whatsAppUri())
        val root = repoRoot()
        val main = File(root, "composeApp/src/commonMain")
        val hits = main.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "xml") }
            .filter { "9368299074" in it.readText() }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .sorted()
            .toList()
        assertEquals(
            listOf("composeApp/src/commonMain/kotlin/com/appwork/mandisamiti/support/MandiSupport.kt"),
            hits,
        )
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        return dir ?: error("repo root not found from ${System.getProperty("user.dir")}")
    }
}
