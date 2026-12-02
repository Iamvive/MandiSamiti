package com.appwork.mandisamiti.ui.auth

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.PlatformRootForTest
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.scene.MultiLayerComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.appwork.mandisamiti.data.auth.AuthApi
import com.appwork.mandisamiti.data.auth.AuthRepository
import com.appwork.mandisamiti.data.auth.InMemorySessionStore
import com.appwork.mandisamiti.data.auth.LocalDataWiper
import com.appwork.mandisamiti.data.auth.mandiHttpClient
import com.appwork.mandisamiti.data.repository.OfflineFirstShopProfileRepository
import com.appwork.mandisamiti.database.createTestDatabase
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import com.appwork.mandisamiti.ui.theme.MandiSamitiTheme
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import org.jetbrains.skia.Surface
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class AccountExistsScreenTest {
    private val hindi =
        "यह नंबर पहले से रजिस्टर्ड है। अपने पुराने पिन से लॉगिन करें। पिन याद नहीं? सहायता से संपर्क करें।"
    private val english =
        "This number is already registered. Log in with your existing PIN. Forgot it? Contact support."

    @Test
    fun accountExists_showsMessageLoginAndBothSupportActions() = runTest {
        val vm = accountExistsViewModel()
        var error: Throwable? = null
        val opened = mutableListOf<String>()
        SwingUtilities.invokeAndWait {
            try {
                render(vm, opened) { nodes ->
                    val message = nodes.firstOrNull { it.tag() == "account-exists-message" }
                    assertNotNull(message)
                    val text = message.texts().joinToString(" ")
                    assertTrue(text == hindi || text == english, text)
                    assertNotNull(nodes.firstOrNull { it.tag() == "account-exists-login" })
                    nodes.first { it.tag() == "account-exists-whatsapp" }.click()
                    nodes.first { it.tag() == "account-exists-call" }.click()
                    val labels = nodes.flatMap { it.texts() }
                    assertTrue(labels.any { it == "लॉगिन करें" || it == "Log in" }, labels.toString())
                    assertTrue(labels.any { it == "व्हाट्सएप" || it == "WhatsApp" }, labels.toString())
                    assertTrue(labels.any { it == "कॉल" || it == "Call" }, labels.toString())
                }
            } catch (failure: Throwable) {
                error = failure
            }
        }
        error?.let { throw it }
        assertEquals(listOf("https://wa.me/919368299074", "tel:+919368299074"), opened)
    }

    private suspend fun TestScope.accountExistsViewModel(): RegisterViewModel {
        val io = StandardTestDispatcher(testScheduler)
        val db = createTestDatabase()
        val repo = AuthRepository(
            api = AuthApi(mandiHttpClient(MockEngine { request ->
                val path = request.url.encodedPath
                val body = if (path.endsWith("signup")) {
                    """{"detail":{"code":"ACCOUNT_EXISTS"}}"""
                } else {
                    """{"detail":{"code":"NOT_IMPLEMENTED"}}"""
                }
                val status = if (path.endsWith("signup")) HttpStatusCode.Conflict else HttpStatusCode.NotImplemented
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            }), "https://api.test", { "test-device-01" }),
            sessionStore = InMemorySessionStore(),
            shopProfileRepository = OfflineFirstShopProfileRepository(db, io),
            wiper = LocalDataWiper(db),
            ioDispatcher = io,
        )
        val clock = object : Clock {
            var ms = 1_000_000L
            override fun now(): Instant = Instant.fromEpochMilliseconds(ms)
            fun tap() { ms += 1_000L }
        }
        val vm = RegisterViewModel(repo, SoundboxTtsManager(), backgroundScope, clock)
        vm.onPhoneNumberChanged("9837123456")
        clock.tap(); vm.chooseNewShop()
        vm.uiState.first { it.step == AuthStep.NEW_SHOP && !it.isLoading }
        vm.onShopNameChanged("राम आढ़त")
        vm.onOwnerNameChanged("राम")
        vm.onMandiNameChanged("मथुरा")
        vm.onMpinChanged("1234")
        vm.onConfirmMpinChanged("1234")
        clock.tap(); vm.submitNewShop()
        vm.uiState.first { it.accountAlreadyRegistered }
        advanceUntilIdle()
        return vm
    }

    private fun render(vm: RegisterViewModel, opened: MutableList<String>, check: (List<SemanticsNode>) -> Unit) {
        val roots = mutableSetOf<PlatformRootForTest>()
        val platform = object : PlatformContext by PlatformContext.Empty {
            override val windowInfo = object : androidx.compose.ui.platform.WindowInfo {
                override val isWindowFocused = true
                override val containerSize = IntSize(390, 900)
            }
            override val rootForTestListener = object : PlatformContext.RootForTestListener {
                override fun onRootForTestCreated(root: PlatformRootForTest) { roots += root }
                override fun onRootForTestDisposed(root: PlatformRootForTest) { roots -= root }
            }
        }
        val scene = MultiLayerComposeScene(
            density = Density(1f),
            size = IntSize(390, 900),
            coroutineContext = Dispatchers.Unconfined,
            composeSceneContext = object : ComposeSceneContext {
                override val platformContext = platform
            },
        )
        val surface = Surface.makeRasterN32Premul(390, 900)
        try {
            val uriHandler = object : UriHandler {
                override fun openUri(uri: String) { opened += uri }
            }
            scene.setContent {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    MandiSamitiTheme {
                        RegisterScreen(viewModel = vm, onRegistrationSuccess = {})
                    }
                }
            }
            repeat(4) { scene.render(surface.canvas.asComposeCanvas(), System.nanoTime()) }
            val nodes = roots.flatMap { flatten(it.semanticsOwner.rootSemanticsNode) }
            check(nodes)
        } finally {
            scene.close()
            surface.close()
        }
    }

    private fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)

    private fun SemanticsNode.click() {
        val action = config.getOrNull(SemanticsActions.OnClick)
        assertNotNull(action)
        action.action?.invoke()
    }

    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)

    private fun SemanticsNode.texts() =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
}
