package com.appwork.mandisamiti

import com.appwork.mandisamiti.analytics.AppOpenTracker
import com.appwork.mandisamiti.analytics.recordAction
import com.appwork.mandisamiti.analytics.toAnalyticsScreen
import com.appwork.mandisamiti.data.analytics.Analytics
import com.appwork.mandisamiti.data.analytics.AnalyticsEventName
import com.appwork.mandisamiti.data.analytics.AnalyticsScreen
import com.appwork.mandisamiti.ui.buy.BuyEntryScreen
import com.appwork.mandisamiti.ui.buy.BuyTransactionsListScreen
import com.appwork.mandisamiti.ui.buy.BuyTransactionReceiptScreen
import com.appwork.mandisamiti.ui.sell.SellEntryScreen
import com.appwork.mandisamiti.ui.sell.SellTransactionsListScreen
import com.appwork.mandisamiti.ui.sell.SellTransactionReceiptScreen
import com.appwork.mandisamiti.ui.lend.LendEntryScreen
import com.appwork.mandisamiti.ui.expense.ExpenseEntryScreen
import com.appwork.mandisamiti.ui.expense.labelHi
import com.appwork.mandisamiti.ui.stock.StockBreakdownSheet
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.first

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.appwork.mandisamiti.data.auth.AuthApi
import com.appwork.mandisamiti.data.auth.AuthRepository
import com.appwork.mandisamiti.data.auth.LocalDataWiper
import com.appwork.mandisamiti.data.auth.mandiHttpClient
import com.appwork.mandisamiti.data.auth.SessionStore
import com.appwork.mandisamiti.data.repository.OfflineFirstCashTransactionRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstDealRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstPartyRepository
import com.appwork.mandisamiti.data.repository.OfflineFirstShopProfileRepository
import com.appwork.mandisamiti.data.sync.NoOpSyncScheduler
import com.appwork.mandisamiti.data.sync.SyncEngine
import com.appwork.mandisamiti.data.sync.SyncScheduler
import com.appwork.mandisamiti.data.sync.remote.KtorMandiSyncApiClient
import com.appwork.mandisamiti.database.AppDatabase
import com.appwork.mandisamiti.domain.model.Deal
import com.appwork.mandisamiti.domain.model.Party
import com.appwork.mandisamiti.platform.MandiBackHandler
import com.appwork.mandisamiti.platform.apiBaseUrl
import com.appwork.mandisamiti.platform.ReceiptPrinter
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import com.appwork.mandisamiti.platform.WhatsAppShareManager
import com.appwork.mandisamiti.platform.rememberCameraSlipPicker
import com.appwork.mandisamiti.ui.auth.RegisterScreen
import com.appwork.mandisamiti.ui.auth.RegisterViewModel
import com.appwork.mandisamiti.ui.auth.holdsDraft
import com.appwork.mandisamiti.ui.auth.savedCodeStep
import com.appwork.mandisamiti.ui.auth.shouldLock
import com.appwork.mandisamiti.ui.deal.DealEntryScreen
import com.appwork.mandisamiti.ui.deal.DealEntryViewModel
import com.appwork.mandisamiti.ui.home.HomeScreen
import com.appwork.mandisamiti.ui.home.HomeViewModel
import com.appwork.mandisamiti.ui.ledger.KhataLedgerTabScreen
import com.appwork.mandisamiti.ui.ledger.PartyLedgerScreen
import com.appwork.mandisamiti.ui.ledger.PartyLedgerViewModel
import com.appwork.mandisamiti.ui.register.DailyCashRegisterScreen
import com.appwork.mandisamiti.ui.register.DailyRegisterViewModel
import com.appwork.mandisamiti.ui.settings.LogoutResult
import com.appwork.mandisamiti.ui.settings.LogoutUseCase
import com.appwork.mandisamiti.ui.settings.logoutBlockedMessage
import com.appwork.mandisamiti.ui.slip.ReceiptHtmlRenderer
import com.appwork.mandisamiti.ui.slip.ReceiptPreviewScreen
import com.appwork.mandisamiti.ui.sync.FirstSyncScreen
import com.appwork.mandisamiti.ui.sync.FirstSyncViewModel
import com.appwork.mandisamiti.ui.udhaar.UdhaarLandingScreen
import com.appwork.mandisamiti.ui.udhaar.UdhaarLandingViewModel
import com.appwork.mandisamiti.ui.udhaar.UdhaarPersonScreen
import com.appwork.mandisamiti.ui.udhaar.UdhaarPersonViewModel
import com.appwork.mandisamiti.domain.model.LendDirection
import com.appwork.mandisamiti.ui.theme.MandiSamitiTheme
import com.appwork.mandisamiti.ui.settings.StartupLanguage
import com.appwork.mandisamiti.ui.settings.startupLanguage
import androidx.compose.foundation.layout.fillMaxSize
import com.appwork.mandisamiti.domain.sixr.differsFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

sealed interface Screen {
    data class Register(val isReLogin: Boolean = false, val isLocked: Boolean = false) : Screen
    data object FirstSync : Screen
    data object Home : Screen
    data class DealEntry(val existingDealId: String? = null) : Screen
    data class PartyLedger(val partyId: String, val returnScreen: Screen? = null) : Screen
    data class ReceiptPreview(val deal: Deal, val farmer: Party, val buyer: Party?, val ledgerPartyId: String? = null) : Screen
    data object DailyRegister : Screen

    // Revamp Screens (Tasks 11-15)
    data class BuyEntry(val existingId: String? = null, val initialPartyId: String? = null, val returnScreen: Screen? = null) : Screen
    data class BuyPayment(val entryId: String, val returnScreen: Screen? = null) : Screen
    data object BuyList : Screen
    data class BuyReceipt(val id: String, val returnScreen: Screen? = null) : Screen
    data class SellEntry(val existingId: String? = null, val initialPartyId: String? = null, val returnScreen: Screen? = null) : Screen
    data object SellList : Screen
    data class SellReceipt(val id: String, val returnScreen: Screen? = null) : Screen
    data class GrainLendEntry(val returnScreen: Screen = Screen.LendList) : Screen
    data object LendList : Screen
    data class UdhaarPerson(val partyId: String, val direction: LendDirection) : Screen
    data class ExpenseEntry(val existingId: String? = null) : Screen
    data object ExpenseList : Screen
    data class StockSheet(val returnScreen: Screen = Screen.Home) : Screen
    data class SixR(val entryId: String, val lotId: String, val returnScreen: Screen) : Screen
    data object SixRPending : Screen
    data object AllKhata : Screen
    data object SubscriptionContact : Screen
}

/** Sell slip deposit: live JAMA_RECEIVED rows that are not udhaar repayments (lendId null). */
internal fun sellDepositPaisa(cash: List<com.appwork.mandisamiti.domain.model.CashTransaction>): Long =
    cash.filter { !it.isVoid && it.transactionType == com.appwork.mandisamiti.domain.model.TransactionType.JAMA_RECEIVED && it.lendId == null }
        .sumOf { it.amountPaisa }

/** Navigation helper to construct Screen.PartyLedger with the correct return target. */
internal fun partyKhataScreen(partyId: String, returnScreen: Screen = Screen.Home): Screen.PartyLedger =
    Screen.PartyLedger(partyId, returnScreen)

fun Screen.backTarget(): Screen = when (this) {
    is Screen.BuyEntry -> returnScreen ?: Screen.BuyList
    is Screen.BuyPayment -> Screen.BuyReceipt(entryId, returnScreen)
    is Screen.BuyReceipt -> returnScreen ?: Screen.BuyList
    is Screen.BuyList -> Screen.Home
    is Screen.SellEntry -> returnScreen ?: Screen.SellList
    is Screen.SellReceipt -> returnScreen ?: Screen.SellList
    is Screen.SellList -> Screen.Home
    is Screen.GrainLendEntry -> returnScreen
    is Screen.LendList -> Screen.Home
    is Screen.UdhaarPerson -> Screen.LendList
    is Screen.ExpenseEntry -> if (existingId != null) Screen.ExpenseList else Screen.Home
    is Screen.ExpenseList -> Screen.ExpenseEntry()
    is Screen.StockSheet -> returnScreen
    is Screen.SixR -> returnScreen
    is Screen.SixRPending -> Screen.Home
    is Screen.AllKhata -> Screen.Home
    is Screen.SubscriptionContact -> Screen.Home
    is Screen.DealEntry -> Screen.Home
    is Screen.PartyLedger -> returnScreen ?: Screen.Home
    is Screen.ReceiptPreview -> Screen.Home
    is Screen.DailyRegister -> Screen.Home
    is Screen.Register, is Screen.FirstSync, is Screen.Home -> Screen.Home
}

@Composable
fun App(
    database: AppDatabase,
    ttsManager: SoundboxTtsManager,
    whatsAppShareManager: WhatsAppShareManager,
    sessionStore: SessionStore,
    authApi: AuthApi,
    syncScheduler: SyncScheduler = remember { NoOpSyncScheduler() },
    receiptPrinter: ReceiptPrinter? = null,
    appVersion: String = "2.0.0",
    analytics: Analytics = remember(database, appVersion) { Analytics(database, appVersion) },
) {
    val coroutineScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        AppOpenTracker.trackIfNeeded(analytics, this)
    }
    val shopRepo = remember { OfflineFirstShopProfileRepository(database) }
    val partyRepo = remember { OfflineFirstPartyRepository(database) }
    val dealRepo = remember { OfflineFirstDealRepository(database) }
    val cashRepo = remember { OfflineFirstCashTransactionRepository(database) }
    val tradeSettingsRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstTradeSettingsRepository(database) }
    val buyRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstBuyRepository(database) }
    val sellRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstSellRepository(database) }
    val lendRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstLendRepository(database) }
    val lendUseCase = remember {
        com.appwork.mandisamiti.domain.usecase.LendTransactionUseCase(
            lendRepo,
            { com.appwork.mandisamiti.domain.id.IdGenerator.newId() },
            { kotlinx.datetime.Clock.System.now().toEpochMilliseconds() },
        )
    }
    val udhaarUseCase = remember {
        com.appwork.mandisamiti.domain.usecase.UdhaarUseCase(
            lendRepo,
            { com.appwork.mandisamiti.domain.id.IdGenerator.newId() },
            { kotlinx.datetime.Clock.System.now().toEpochMilliseconds() },
        )
    }
    val expenseRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstExpenseRepository(database) }
    val quotaRepo = remember { com.appwork.mandisamiti.data.repository.QuotaRepository(database, sessionStore, baseUrl = apiBaseUrl) }
    val stockAuditRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstStockAuditRepository(database) }
    val stockUseCase = remember { com.appwork.mandisamiti.domain.usecase.StockInventoryUseCase(expenseRepo, stockAuditRepo) }
    val wiper = remember { LocalDataWiper(database) }
    val authRepo = remember {
        AuthRepository(
            api = authApi,
            sessionStore = sessionStore,
            shopProfileRepository = shopRepo,
            wiper = wiper,
        )
    }
    val syncApi = remember {
        KtorMandiSyncApiClient(mandiHttpClient(), apiBaseUrl, sessionStore, authApi::refresh)
    }
    val sixRRepo = remember { com.appwork.mandisamiti.data.repository.OfflineFirstSixRRepository(database) }
    val fieldMapRepo = remember { com.appwork.mandisamiti.data.repository.FieldMapRepository(syncApi, sixRRepo) }
    val syncEngine = remember {
        SyncEngine(
            database,
            syncApi,
            analytics = analytics,
        )
    }
    val logoutUseCase = remember {
        LogoutUseCase(
            syncEngine,
            authApi,
            sessionStore,
            wiper,
            onBeforeWipe = {
                syncScheduler.cancelAll()
                com.appwork.mandisamiti.platform.clearPortalSession()
            },
        )
    }
    val cameraPicker = rememberCameraSlipPicker()
    val snackbarHostState = remember { SnackbarHostState() }

    // The stored session alone decides the start screen, synchronously: no async lookup, no Register flash.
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
    LaunchedEffect(currentScreen) {
        com.appwork.mandisamiti.platform.CrashContext.setScreen(currentScreen::class.simpleName ?: "Unknown")
    }
    var signOutInFlight by remember { mutableStateOf(false) }
    var lendListSelectedTab by rememberSaveable { mutableStateOf(0) }
    var homeTab by rememberSaveable { mutableStateOf(com.appwork.mandisamiti.ui.navigation.NavigationTab.DASHBOARD) }
    var allKhataSearchQuery by rememberSaveable { mutableStateOf("") }
    var allKhataFilter by rememberSaveable { mutableStateOf(com.appwork.mandisamiti.ui.home.PartyFilter.ALL) }
    var allKhataTypeFilter by rememberSaveable { mutableStateOf(com.appwork.mandisamiti.ui.home.PartyTypeFilter.ALL) }

    MandiSamitiTheme {
        val activeSession = session
        // Every shop-scoped screen needs a session; a refused one locks to the MPIN screen and keeps local entries.
        val screen = when {
            activeSession == null -> Screen.Register()
            shouldLock(activeSession, needsLogin) && currentScreen != draftScreen ->
                Screen.Register(isReLogin = true, isLocked = true)
            else -> currentScreen
        }
        val visibleAnalyticsScreen = screen.toAnalyticsScreen(if (screen is Screen.Home) homeTab else null)
        var lastRecordedScreen by remember { mutableStateOf<AnalyticsScreen?>(null) }
        LaunchedEffect(visibleAnalyticsScreen) {
            if (visibleAnalyticsScreen != lastRecordedScreen) {
                lastRecordedScreen = visibleAnalyticsScreen
                analytics.track(AnalyticsEventName.SCREEN_VIEW, screen = visibleAnalyticsScreen)
            }
        }
        val shopId = activeSession?.shopId
        val tradeSettings by tradeSettingsRepo.getTradeSettingsStream().collectAsState(initial = null)
        val requiredSixREntryIds by remember { sixRRepo.observeRequiredSixREntryIds() }.collectAsState(initial = emptySet())
        // Settings are seeded synchronously but the first composition still sees null: wait instead of flashing Hindi.
        if (startupLanguage(tradeSettings) is StartupLanguage.Loading) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize())
        } else when (screen) {
            is Screen.Register -> {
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
                RegisterScreen(
                    viewModel = registerViewModel,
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
                )
            }

            is Screen.FirstSync -> {
                val firstSyncViewModel = remember(shopId) {
                    FirstSyncViewModel(
                        shopId = shopId!!,
                        // Push first: pending edits from before a re-login must not be overtaken by the pull.
                        pull = { id, p -> syncEngine.pushThenPull(id, p) },
                        viewModelScope = coroutineScope,
                    )
                }
                val firstSyncState by firstSyncViewModel.state.collectAsState()
                // A failed first download must never lock the user out: entries are local, background sync retries.
                LaunchedEffect(firstSyncState) {
                    if (firstSyncState is com.appwork.mandisamiti.ui.sync.FirstSyncState.Failed) currentScreen = Screen.Home
                }
                FirstSyncScreen(
                    state = firstSyncState,
                    onRetry = firstSyncViewModel::retry,
                    onSkip = { currentScreen = Screen.Home },
                    onDone = { currentScreen = Screen.Home },
                )
            }

            is Screen.Home -> {
                val homeViewModel = remember(shopId) {
                    HomeViewModel(
                        shopId = shopId!!,
                        shopProfileRepository = shopRepo,
                        partyRepository = partyRepo,
                        tradeSettingsRepository = tradeSettingsRepo,
                        buyRepository = buyRepo,
                        sellRepository = sellRepo,
                        lendRepository = lendRepo,
                        expenseRepository = expenseRepo,
                        cashRepository = cashRepo,
                        quotaRepository = quotaRepo,
                        stockUseCase = stockUseCase,
                        stockAuditRepository = stockAuditRepo,
                        viewModelScope = coroutineScope,
                        onLocalWrite = { syncScheduler.scheduleOneTimeSync() },
                        pendingSyncCountProvider = { syncEngine.getPendingEntryCount().toInt() },
                        initialTab = homeTab,
                        analytics = analytics,
                    )
                }
                val homeState by homeViewModel.uiState.collectAsState()
                LaunchedEffect(homeState.currentTab) {
                    homeTab = homeState.currentTab
                }
                val registerViewModel = remember(shopId) {
                    DailyRegisterViewModel(
                        shopId = shopId!!,
                        cashRepository = cashRepo,
                        partyRepository = partyRepo,
                        shopProfileRepository = shopRepo,
                        ttsManager = ttsManager,
                        buyRepository = buyRepo,
                        sellRepository = sellRepo,
                        lendRepository = lendRepo,
                        expenseRepository = expenseRepo,
                        viewModelScope = coroutineScope,
                        drawerCountRepository = com.appwork.mandisamiti.data.repository.OfflineFirstDrawerCountRepository(database),
                        analytics = analytics,
                        onLocalWrite = { syncScheduler.scheduleOneTimeSync() },
                        onDayClosed = {
                            syncScheduler.scheduleOneTimeSync()
                            coroutineScope.launch {
                                try {
                                    if (!shopId.isNullOrBlank()) syncEngine.pushThenPull(shopId!!)
                                } catch (_: Exception) {}
                            }
                        }
                    )
                }
                val stockBuys by buyRepo.getBuyEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val stockSells by sellRepo.getSellEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val stockParties by partyRepo.getPartiesStream(shopId ?: "").collectAsState(initial = emptyList())
                val homeBuys by remember(shopId) { buyRepo.getBuyEntriesStream(shopId!!) }.collectAsState(initial = emptyList())
                val homeSixR by remember(shopId) { sixRRepo.stream(shopId!!) }.collectAsState(initial = emptyList())
                val pendingSixR = com.appwork.mandisamiti.domain.sixr.PendingSixR.compute(
                    homeBuys,
                    homeSixR,
                    com.appwork.mandisamiti.domain.parchi.ParchiDate.today(
                        kotlinx.datetime.Clock.System.now(),
                        com.appwork.mandisamiti.domain.sixr.SIXR_TIME_ZONE,
                    ),
                    requiredSixREntryIds,
                ).size
                var sixRDryRun by remember { mutableStateOf(true) }
                var emandiUsername by remember { mutableStateOf("") }
                LaunchedEffect(shopId) {
                    sixRDryRun = sixRRepo.isDryRun()
                    emandiUsername = sixRRepo.emandiUsername().orEmpty()
                }
                HomeScreen(
                    pendingSixRCount = pendingSixR,
                    onOpenPendingSixR = { currentScreen = Screen.SixRPending },
                    sixRDryRun = sixRDryRun,
                    onSixRDryRunChange = { on ->
                        coroutineScope.launch {
                            sixRRepo.setDryRun(on)
                            sixRDryRun = on
                        }
                    },
                    emandiUsername = emandiUsername,
                    onEmandiUsernameChange = { username ->
                        coroutineScope.launch {
                            sixRRepo.setEmandiUsername(username)
                            emandiUsername = sixRRepo.emandiUsername().orEmpty()
                        }
                    },
                    stockBuys = stockBuys,
                    stockSells = stockSells,
                    stockPartyNames = stockParties.associate { it.id to it.name },
                    viewModel = homeViewModel,
                    registerViewModel = registerViewModel,
                    shopId = shopId!!,
                    onSyncNow = { syncEngine.pushThenPull(shopId!!) },
                    needsLogin = needsLogin,
                    onReLogin = {
                        currentScreen = Screen.Register(isReLogin = true)
                    },
                    snackbarHostState = snackbarHostState,
                    onNavigateToNewEntry = {
                        currentScreen = Screen.BuyEntry(null)
                    },
                    onNavigateToPartyKhata = { party ->
                        currentScreen = partyKhataScreen(party.id, returnScreen = Screen.Home)
                    },
                    onNavigateToPartyKhataFromParchi = { party ->
                        homeTab = com.appwork.mandisamiti.ui.navigation.NavigationTab.PARCHI
                        homeViewModel.selectTab(com.appwork.mandisamiti.ui.navigation.NavigationTab.PARCHI)
                        currentScreen = partyKhataScreen(party.id, returnScreen = Screen.Home)
                    },
                    onNavigateToAllKhata = {
                        currentScreen = Screen.AllKhata
                    },
                    onNavigateToDayClosing = {
                        currentScreen = Screen.DailyRegister
                    },
                    onShareWhatsApp = { reportText ->
                        whatsAppShareManager.shareText(reportText, null)
                    },
                    onNavigateToBuy = { currentScreen = Screen.BuyEntry(null) },
                    onNavigateToSell = { currentScreen = Screen.SellEntry(null) },
                    onNavigateToLend = { currentScreen = Screen.LendList },
                    onNavigateToExpense = { currentScreen = Screen.ExpenseEntry() },
                    onNavigateToBuyList = { currentScreen = Screen.BuyList },
                    onNavigateToSellList = { currentScreen = Screen.SellList },
                    onNavigateToLendList = { currentScreen = Screen.LendList },
                    onNavigateToStockSheet = { currentScreen = Screen.StockSheet() },
                    onNavigateToBuyReceipt = { id -> currentScreen = Screen.BuyReceipt(id, Screen.Home) },
                    onNavigateToSellReceipt = { id -> currentScreen = Screen.SellReceipt(id, Screen.Home) },
                    onNavigateToQuotaPlans = { currentScreen = Screen.SubscriptionContact },
                    onSignOut = {
                        // Ignore a second tap while a sign-out is already running.
                        if (!signOutInFlight) {
                            signOutInFlight = true
                            coroutineScope.launch {
                                try {
                                    when (val result = logoutUseCase()) {
                                        is LogoutResult.Blocked ->
                                            snackbarHostState.showSnackbar(logoutBlockedMessage(result.pendingCount))
                                        LogoutResult.LoggedOut -> {
                                            session = null
                                            currentScreen = Screen.Register()
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    snackbarHostState.showSnackbar("लॉगआउट नहीं हो सका — दोबारा कोशिश करें")
                                } finally {
                                    signOutInFlight = false
                                }
                            }
                        }
                    }
                )
            }

            is Screen.DealEntry -> {
                MandiBackHandler { currentScreen = Screen.Home }
                val dealViewModel = remember(shopId, screen.existingDealId) {
                    DealEntryViewModel(
                        shopId = shopId!!,
                        existingDealId = screen.existingDealId,
                        dealRepository = dealRepo,
                        partyRepository = partyRepo,
                        shopProfileRepository = shopRepo,
                        tradeSettingsRepository = tradeSettingsRepo,
                        quotaRepository = quotaRepo,
                        ttsManager = ttsManager,
                        viewModelScope = coroutineScope
                    )
                }
                DealEntryScreen(
                    viewModel = dealViewModel,
                    onNavigateBack = { currentScreen = Screen.Home },
                    onNavigateToUpgrade = { currentScreen = Screen.SubscriptionContact },
                    onDealSavedSuccess = { dealId ->
                        syncScheduler.scheduleOneTimeSync()
                        coroutineScope.launch {
                            val deal = dealRepo.getDealById(dealId)
                            if (deal != null) {
                                val farmer = partyRepo.getPartyById(deal.farmerId)
                                val buyer = deal.buyerId?.let { partyRepo.getPartyById(it) }
                                if (farmer != null) {
                                    currentScreen = Screen.ReceiptPreview(deal, farmer, buyer)
                                    return@launch
                                }
                            }
                            currentScreen = Screen.Home
                        }
                    }
                )
            }

            is Screen.PartyLedger -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val ledgerViewModel = remember(shopId, screen.partyId) {
                    PartyLedgerViewModel(
                        shopId = shopId!!,
                        partyId = screen.partyId,
                        partyRepository = partyRepo,
                        cashRepository = cashRepo,
                        dealRepository = dealRepo,
                        shopProfileRepository = shopRepo,
                        ttsManager = ttsManager,
                        buyRepository = buyRepo,
                        sellRepository = sellRepo,
                        lendRepository = lendRepo,
                        udhaarUseCase = udhaarUseCase,
                        syncScheduler = syncScheduler,
                        viewModelScope = coroutineScope,
                        analytics = analytics,
                    )
                }
                PartyLedgerScreen(
                    viewModel = ledgerViewModel,
                    onNavigateBack = { currentScreen = screen.backTarget() },
                    onShareWhatsAppReceipt = { dealId ->
                        coroutineScope.launch {
                            val deal = dealRepo.getDealById(dealId)
                            if (deal != null) {
                                val farmer = partyRepo.getPartyById(deal.farmerId)
                                val buyer = deal.buyerId?.let { partyRepo.getPartyById(it) }
                                if (farmer != null) {
                                    currentScreen = Screen.ReceiptPreview(deal, farmer, buyer, ledgerPartyId = screen.partyId)
                                }
                            }
                        }
                    },
                    onEditDeal = { dealId -> currentScreen = Screen.DealEntry(dealId) },
                    onOpenBuyReceipt = { buyId -> currentScreen = Screen.BuyReceipt(buyId, Screen.PartyLedger(screen.partyId, screen.returnScreen)) },
                    onOpenSellReceipt = { sellId -> currentScreen = Screen.SellReceipt(sellId, Screen.PartyLedger(screen.partyId, screen.returnScreen)) },
                    onNewBuy = {
                        val ledger = Screen.PartyLedger(screen.partyId, screen.returnScreen)
                        currentScreen = Screen.BuyEntry(initialPartyId = screen.partyId, returnScreen = ledger)
                    },
                    onNewSell = {
                        val ledger = Screen.PartyLedger(screen.partyId, screen.returnScreen)
                        currentScreen = Screen.SellEntry(initialPartyId = screen.partyId, returnScreen = ledger)
                    },
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    udhaarPersonViewModelFactory = { direction ->
                        com.appwork.mandisamiti.ui.udhaar.UdhaarPersonViewModel(
                            partyId = screen.partyId,
                            direction = direction,
                            shopId = shopId,
                            lendRepository = lendRepo,
                            partyRepository = partyRepo,
                            udhaarUseCase = udhaarUseCase,
                            analytics = analytics,
                        )
                    }
                )
            }

            is Screen.ReceiptPreview -> {
                MandiBackHandler { currentScreen = Screen.Home }
                val shopProfile by shopRepo.getShopProfileStream().collectAsState(initial = null)
                shopProfile?.let { profile ->
                    ReceiptPreviewScreen(
                        shopProfile = profile,
                        farmer = screen.farmer,
                        buyer = screen.buyer,
                        deal = screen.deal,
                        ledgerPartyId = screen.ledgerPartyId,
                        isEnglish = tradeSettings?.isEnglish ?: false,
                        whatsAppShareManager = whatsAppShareManager,
                        ttsManager = ttsManager,
                        onPrint = receiptPrinter?.let { printer ->
                            {
                                val job = "सौदा_${screen.deal.id.takeLast(6)}"
                                val html = ReceiptHtmlRenderer.renderDealReceiptHtml(screen.deal, profile, screen.farmer, screen.buyer)
                                printer.printHtml(job, html)
                                coroutineScope.launch {
                                    try {
                                        analytics.track(AnalyticsEventName.SLIP_PRINTED)
                                    } catch (_: Throwable) {}
                                }
                            }
                        },
                        onShareSuccess = {
                            coroutineScope.launch {
                                try {
                                    analytics.track(AnalyticsEventName.SLIP_SHARED)
                                } catch (_: Throwable) {}
                            }
                        },
                        onNavigateBack = { currentScreen = Screen.Home }
                    )
                }
            }

            is Screen.DailyRegister -> {
                MandiBackHandler { currentScreen = Screen.Home }
                val registerViewModel = remember(shopId) {
                    DailyRegisterViewModel(
                        shopId = shopId!!,
                        cashRepository = cashRepo,
                        partyRepository = partyRepo,
                        shopProfileRepository = shopRepo,
                        ttsManager = ttsManager,
                        buyRepository = buyRepo,
                        sellRepository = sellRepo,
                        lendRepository = lendRepo,
                        expenseRepository = expenseRepo,
                        viewModelScope = coroutineScope,
                        drawerCountRepository = com.appwork.mandisamiti.data.repository.OfflineFirstDrawerCountRepository(database),
                        analytics = analytics,
                        onLocalWrite = { syncScheduler.scheduleOneTimeSync() },
                        onDayClosed = {
                            syncScheduler.scheduleOneTimeSync()
                            coroutineScope.launch {
                                try {
                                    if (!shopId.isNullOrBlank()) syncEngine.pushThenPull(shopId!!)
                                } catch (_: Exception) {}
                            }
                        }
                    )
                }
                DailyCashRegisterScreen(
                    viewModel = registerViewModel,
                    onNavigateBack = { currentScreen = Screen.Home },
                    onShareWhatsApp = { reportText ->
                        whatsAppShareManager.shareText(reportText, null)
                    },
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    showBackButton = true
                )
            }

            is Screen.BuyEntry -> {
                val lends by lendRepo.getLendEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val parties by partyRepo.getPartiesStream(shopId ?: "").collectAsState(initial = emptyList())
                val initialNeedsSixR = screen.existingId != null && screen.existingId in requiredSixREntryIds
                val buyForm = remember(tradeSettings, screen.existingId, screen.initialPartyId) {
                    com.appwork.mandisamiti.ui.buy.BuyEntryFormState(
                        tradeSettings = tradeSettings,
                        needsSixR = initialNeedsSixR,
                    )
                }
                var syncedInitialNeedsSixR by remember(screen.existingId) { mutableStateOf(initialNeedsSixR) }
                LaunchedEffect(screen.existingId, requiredSixREntryIds) {
                    val existingId = screen.existingId ?: return@LaunchedEffect
                    if (!syncedInitialNeedsSixR && existingId in requiredSixREntryIds) {
                        buyForm.needsSixR = true
                        syncedInitialNeedsSixR = true
                    }
                }
                // Loan section: the picked or phone-matched party's open GIVEN money loans, with interest due as of now.
                val loanPartyId = com.appwork.mandisamiti.ui.buy.BuyPartyResolver.existing(parties, buyForm.selectedFarmerId, buyForm.phone)?.id
                LaunchedEffect(loanPartyId, lends, buyForm.parchiDatePick) {
                    if (loanPartyId == null) {
                        buyForm.setLoan(null, 0L, 0L, false)
                        buyForm.setLoanCutBlocked(false)
                        buyForm.setDeposit(0L)
                        return@LaunchedEffect
                    }
                    // Loan cut is counted as of the parchi day (P), not the current time.
                    val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
                    val parchiDay = buyForm.parchiDateOn(kotlinx.datetime.Clock.System, tz)
                    val now = com.appwork.mandisamiti.domain.parchi.ParchiDate.parchiTimestamp(parchiDay, kotlinx.datetime.Clock.System.now(), tz)
                    val givenMoney = lends.filter { !it.isVoid && it.partyId == loanPartyId && it.direction == com.appwork.mandisamiti.domain.model.LendDirection.GIVEN && it.lendType == com.appwork.mandisamiti.domain.model.LendType.MONEY }
                    // Any open or closed loan repaid on a later day turns the loan cut off for this parchi date.
                    var laterRepayment = false
                    for (lend in givenMoney) {
                        val repaid = lendRepo.getSettlements(lend.id).filter { !it.isVoid }
                        if (repaid.any { com.appwork.mandisamiti.domain.parchi.ParchiDate.dayOf(it.settledAt, tz) > parchiDay }) laterRepayment = true
                    }
                    val open = givenMoney
                        .filter { com.appwork.mandisamiti.domain.parchi.ParchiDate.dayOf(it.entryDate, tz) <= parchiDay }
                        .sortedBy { it.entryDate }
                    var totalPrincipal = 0L
                    var totalInterest = 0L
                    var hasPesgi = false
                    var anyOpen = false
                    for (lend in open) {
                        val live = lendRepo.getSettlements(lend.id).filter { !it.isVoid }
                        val principal = (lend.amountPaisa - live.sumOf { if (it.principalPaisa == 0L && it.interestPaisa == 0L) it.amountPaisa else it.principalPaisa }).coerceAtLeast(0L)
                        if (principal <= 0L) continue
                        anyOpen = true
                        if (lend.kind == com.appwork.mandisamiti.domain.model.LendKind.PESGI) {
                            hasPesgi = true
                        }
                        val rate = lend.monthlyRatePercent
                        val interest = com.appwork.mandisamiti.domain.math.RuralInterestEngine.interestDue(
                            lend.amountPaisa, rate, lend.entryDate, live, now
                        )
                        totalPrincipal += principal
                        totalInterest += interest
                    }
                    val lendIdMarker = if (anyOpen) open.first().id else null
                    if (lendIdMarker != buyForm.loanLendId || totalPrincipal != buyForm.loanPrincipalPaisa || totalInterest != buyForm.loanInterestDuePaisa || hasPesgi != buyForm.hasPesgi) {
                        buyForm.setLoan(lendIdMarker, totalPrincipal, totalInterest, hasPesgi)
                    }
                    buyForm.setLoanCutBlocked(laterRepayment)
                    val partyCash = cashRepo.getTransactionsByPartyStream(loanPartyId).first()
                    val deposit = sellDepositPaisa(partyCash)
                    buyForm.setDeposit(deposit)
                }
                BuyEntryScreen(
                    shopId = shopId ?: "",
                    existingId = screen.existingId,
                    initialPartyId = screen.initialPartyId,
                    buyRepository = buyRepo,
                    tradeSettings = tradeSettings,
                    formState = buyForm,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    parties = parties,
                    activeLoanChecker = { farmerName ->
                        lends.any { !it.isVoid && it.status != com.appwork.mandisamiti.domain.model.LendStatus.SETTLED && it.partyId.equals(farmerName, ignoreCase = true) }
                    },
                    onSaved = { entry, party ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.BUY_SAVED, coroutineScope) {
                                if (screen.existingId == null) {
                                    val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                                    val advance = com.appwork.mandisamiti.domain.model.CashTransaction(
                                        id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                        shopId = entry.shopId,
                                        partyId = entry.farmerId,
                                        transactionType = com.appwork.mandisamiti.domain.model.TransactionType.UDHAR_GIVEN,
                                        amountPaisa = entry.advancePaidPaisa,
                                        transactionDate = buyForm.cashRowTimestamp(),
                                        createdAt = now,
                                        updatedAt = now,
                                    )
                                    com.appwork.mandisamiti.ui.khaate.saveKhaateAware(entry.isKhaate, entry.shopId, "FARMER", partyRepo) {
                                        buyRepo.saveBuyCheckout(
                                            entry = entry,
                                            party = party,
                                            payments = if (advance.amountPaisa > 0) listOf(advance) else emptyList(),
                                            loanCutPaisa = if (entry.isKhaate) 0L else buyForm.loanCutPaisa(),
                                            parchiDateMillis = entry.entryDate,
                                        )
                                    }

                                    val isSound = shopRepo.getShopProfileStream().first()?.isSoundEnabled ?: true
                                    val weightQtl = com.appwork.mandisamiti.domain.math.MandiMathEngine.gramsToQuintals(entry.totalWeightGrams)
                                    val amountRs = com.appwork.mandisamiti.domain.math.MandiMathEngine.paisaToRupeesString(entry.netPayablePaisa)
                                    val speech = "कुल वजन $weightQtl क्विंटल, कुल राशि ₹$amountRs।"
                                    ttsManager.speak(speech, isSound)
                                } else {
                                    com.appwork.mandisamiti.ui.khaate.saveKhaateAware(entry.isKhaate, entry.shopId, "FARMER", partyRepo) { buyRepo.editBuyEntry(entry) }
                                }
                                sixRRepo.setSixRRequired(entry.id, !entry.isKhaate && buyForm.needsSixR)
                            }
                            syncScheduler.scheduleOneTimeSync()
                            currentScreen = if (entry.isKhaate) {
                                screen.backTarget()
                            } else if (screen.existingId == null) {
                                Screen.BuyPayment(entry.id, screen.returnScreen)
                            } else {
                                Screen.BuyReceipt(entry.id, screen.returnScreen)
                            }
                        }
                    },
                    onBack = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.BuyPayment -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                var buyEntry by remember { mutableStateOf<com.appwork.mandisamiti.domain.model.BuyEntry?>(null) }
                var paymentParty by remember { mutableStateOf<com.appwork.mandisamiti.domain.model.Party?>(null) }
                LaunchedEffect(screen.entryId) {
                    buyEntry = buyRepo.getBuyEntryById(screen.entryId)
                    paymentParty = buyEntry?.farmerId?.let { partyRepo.getPartyById(it) }
                }
                buyEntry?.let { entry ->
                    com.appwork.mandisamiti.ui.buy.BuyPaymentScreen(
                        entry = entry,
                        farmerName = paymentParty?.name ?: entry.farmerId,
                        isEnglish = tradeSettings?.isEnglish ?: false,
                        onSavePayment = { paidAmtPaisa, cashAtMs ->
                            coroutineScope.launch {
                                recordAction(analytics.takeIf { paidAmtPaisa > 0L }, AnalyticsEventName.PAYMENT_SAVED, coroutineScope) {
                                    val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                                    if (paidAmtPaisa > 0L) {
                                        val isFullPaid = (entry.paidPaisa + paidAmtPaisa) >= entry.netPayablePaisa
                                        // Mohari: the cash row falls on the parchi's own day (cashAtMs is C from the payment screen).
                                        val isTodaySlip = com.appwork.mandisamiti.domain.cash.CashDrawer.isSameDay(entry.entryDate, cashAtMs)
                                        val tx = com.appwork.mandisamiti.domain.model.CashTransaction(
                                            id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                            shopId = entry.shopId,
                                            partyId = entry.farmerId,
                                            transactionType = com.appwork.mandisamiti.domain.model.TransactionType.UDHAR_GIVEN,
                                            amountPaisa = paidAmtPaisa,
                                            transactionDate = cashAtMs,
                                            paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.CASH,
                                            remarks = if (isFullPaid && isTodaySlip) "खरीद भुगतान (मोहरी): पर्ची #${entry.slipNo ?: ""}" else "खरीद भुगतान: पर्ची #${entry.slipNo ?: ""}",
                                            createdAt = now,
                                            updatedAt = now,
                                            sourceEntryType = "BUY",
                                            sourceEntryId = entry.id,
                                        )
                                        cashRepo.recordTransaction(tx)
                                    }
                                    val updated = entry.copy(
                                        paidPaisa = entry.paidPaisa + paidAmtPaisa,
                                        updatedAt = now,
                                        revision = entry.revision + 1L
                                    )
                                    buyRepo.editBuyEntry(updated)

                                    val finalPayable = com.appwork.mandisamiti.ui.buy.BuyPaymentCalculations.calculateFinalPayable(entry.netPayablePaisa, entry.paidPaisa)
                                    val unpaidCreditPaisa = com.appwork.mandisamiti.ui.buy.BuyPaymentCalculations.calculateRemainingLeft(finalPayable, paidAmtPaisa)
                                    if (unpaidCreditPaisa > 0L) {
                                        val creditTx = com.appwork.mandisamiti.domain.model.CashTransaction(
                                            id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                            shopId = entry.shopId,
                                            partyId = entry.farmerId,
                                            transactionType = com.appwork.mandisamiti.domain.model.TransactionType.JAMA_RECEIVED,
                                            amountPaisa = unpaidCreditPaisa,
                                            paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.BOOK_ENTRY,
                                            transactionDate = entry.entryDate, // P: the parchi day
                                            remarks = "${paymentParty?.name ?: "किसान"} • खरीद पर्ची #${entry.slipNo ?: ""} बाकी जमा (क्रेडिट)",
                                            createdAt = now,
                                            updatedAt = now,
                                            sourceEntryType = "BUY_CREDIT",
                                            sourceEntryId = entry.id,
                                        )
                                        cashRepo.recordTransaction(creditTx)
                                    }
                                }
                                syncScheduler.scheduleOneTimeSync()
                                currentScreen = Screen.BuyReceipt(entry.id, screen.returnScreen)
                            }
                        },
                        onSkip = {
                            coroutineScope.launch {
                                val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                                val finalPayable = com.appwork.mandisamiti.ui.buy.BuyPaymentCalculations.calculateFinalPayable(entry.netPayablePaisa, entry.paidPaisa)
                                if (finalPayable > 0L) {
                                    val creditTx = com.appwork.mandisamiti.domain.model.CashTransaction(
                                        id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                        shopId = entry.shopId,
                                        partyId = entry.farmerId,
                                        transactionType = com.appwork.mandisamiti.domain.model.TransactionType.JAMA_RECEIVED,
                                        amountPaisa = finalPayable,
                                        paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.BOOK_ENTRY,
                                        transactionDate = entry.entryDate, // P: the parchi day
                                        remarks = "${paymentParty?.name ?: "किसान"} • खरीद पर्ची #${entry.slipNo ?: ""} बाकी जमा (क्रेडिट)",
                                        createdAt = now,
                                        updatedAt = now,
                                        sourceEntryType = "BUY_CREDIT",
                                        sourceEntryId = entry.id,
                                    )
                                    cashRepo.recordTransaction(creditTx)
                                    syncScheduler.scheduleOneTimeSync()
                                }
                                currentScreen = Screen.BuyReceipt(entry.id, screen.returnScreen)
                            }
                        }
                    )
                }
            }
            is Screen.BuyList -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val buys by buyRepo.getBuyEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val parties by partyRepo.getPartiesStream(shopId ?: "").collectAsState(initial = emptyList())
                BuyTransactionsListScreen(
                    entries = buys,
                    partyNamesById = parties.associate { it.id to it.name },
                    onOpen = { id -> currentScreen = Screen.BuyReceipt(id) },
                    onNew = { currentScreen = Screen.BuyEntry(null) },
                    onBack = { currentScreen = screen.backTarget() },
                    onVoid = { id, reason ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, coroutineScope) {
                                buyRepo.voidBuyEntry(id, reason)
                            }
                            syncScheduler.scheduleOneTimeSync()
                        }
                    }
                )
            }
            is Screen.BuyReceipt -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                var buyEntry by remember { mutableStateOf<com.appwork.mandisamiti.domain.model.BuyEntry?>(null) }
                var receiptParty by remember(screen.id) { mutableStateOf<com.appwork.mandisamiti.domain.model.Party?>(null) }
                val receiptShop by shopRepo.getShopProfileStream().collectAsState(initial = null)
                val allCashTransactions by cashRepo.getTransactionsByShopStream(shopId ?: "").collectAsState(initial = emptyList())
                val allBuys by buyRepo.getBuyEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val allSells by sellRepo.getSellEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val gallaCashPaisa = remember(allCashTransactions, allBuys, allSells) {
                    com.appwork.mandisamiti.domain.cash.CashDrawer.balancePaisa(allCashTransactions, allBuys, allSells)
                }
                LaunchedEffect(screen.id) {
                    buyEntry = buyRepo.getBuyEntryById(screen.id)
                    receiptParty = buyEntry?.farmerId?.let { partyRepo.getPartyById(it) }
                }
                val payments = remember(allCashTransactions, screen.id) {
                    allCashTransactions
                        .filter {
                            it.sourceEntryType == "BUY" &&
                            it.sourceEntryId == screen.id &&
                            !it.isDeleted &&
                            !it.isVoid &&
                            it.transactionType == com.appwork.mandisamiti.domain.model.TransactionType.UDHAR_GIVEN &&
                            it.paymentMode == com.appwork.mandisamiti.domain.model.PaymentMode.CASH
                        }
                        .sortedBy { it.transactionDate }
                }
                val sixRRows by remember(shopId) { sixRRepo.stream(shopId ?: "") }.collectAsState(initial = emptyList())
                val sixRLots = buyEntry?.takeIf { !it.isVoid && !it.isKhaate }?.let { e ->
                    com.appwork.mandisamiti.domain.sixr.SixRLots.of(e).map { lot ->
                        val record = sixRRows.firstOrNull { it.id == com.appwork.mandisamiti.domain.sixr.sixRId(e.id, lot.id) }
                        com.appwork.mandisamiti.ui.sixr.LotSixR(
                            lot.id,
                            "${lot.cropName} · ${com.appwork.mandisamiti.ui.buy.formatQuintals2(lot.totalWeightGrams)}",
                            record,
                            record?.differsFrom(lot) == true
                        )
                    }
                }.orEmpty()
                BuyTransactionReceiptScreen(
                    id = screen.id,
                    entry = buyEntry,
                    farmerName = receiptParty?.name ?: buyEntry?.farmerId.orEmpty(),
                    shopName = receiptShop?.shopName.orEmpty(),
                    mandiName = receiptShop?.mandiName.orEmpty(),
                    shopAddress = receiptShop?.address,
                    shopGstin = receiptShop?.gstin,
                    shopLicenceNo = receiptShop?.licenceNo,
                    shopPhone = receiptShop?.phoneNumber,
                    partyVillage = receiptParty?.village,
                    partyPhone = receiptParty?.phone,
                    whatsAppApps = whatsAppShareManager::installedApps,
                    gallaCashPaisa = gallaCashPaisa,
                    payments = payments,
                    onSettleCash = { amountPaisa ->
                        val entryToSettle = buyEntry ?: return@BuyTransactionReceiptScreen
                        val currentShop = shopId ?: return@BuyTransactionReceiptScreen
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.PAYMENT_SAVED, coroutineScope) {
                                val newPaid = entryToSettle.paidPaisa + amountPaisa
                                val updatedBuy = entryToSettle.copy(
                                    paidPaisa = newPaid,
                                    updatedAt = kotlinx.datetime.Clock.System.now().toEpochMilliseconds(),
                                    revision = entryToSettle.revision + 1
                                )
                                buyRepo.editBuyEntry(updatedBuy)

                                val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                                val isFullPaid = newPaid >= entryToSettle.netPayablePaisa
                                val isTodaySlip = com.appwork.mandisamiti.domain.cash.CashDrawer.isSameDay(entryToSettle.entryDate, now)
                                val slipRef = entryToSettle.slipNo?.let { "#$it" } ?: entryToSettle.id.takeLast(5)
                                val tx = com.appwork.mandisamiti.domain.model.CashTransaction(
                                    id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                    shopId = currentShop,
                                    partyId = entryToSettle.farmerId,
                                    transactionType = com.appwork.mandisamiti.domain.model.TransactionType.UDHAR_GIVEN,
                                    amountPaisa = amountPaisa,
                                    paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.CASH,
                                    transactionDate = now,
                                    remarks = if (isFullPaid && isTodaySlip) "खरीद पर्ची $slipRef भुगतान (मोहरी)" else "खरीद पर्ची $slipRef भुगतान",
                                    createdAt = now,
                                    updatedAt = now,
                                    sourceEntryType = "BUY",
                                    sourceEntryId = entryToSettle.id
                                )
                                cashRepo.recordTransaction(tx)
                            }
                            syncScheduler.scheduleOneTimeSync()
                            buyEntry = buyRepo.getBuyEntryById(screen.id)
                        }
                    },
                    onShareWhatsApp = { text, phone, app ->
                        whatsAppShareManager.shareText(text, phone, app)
                        coroutineScope.launch {
                            try {
                                analytics.track(AnalyticsEventName.SLIP_SHARED)
                            } catch (_: Throwable) {}
                        }
                    },
                    onPrint = receiptPrinter?.let { printer ->
                        { html ->
                            val job = "पर्चा_${screen.id.takeLast(6)}"
                            printer.printHtml(job, html)
                            coroutineScope.launch {
                                try {
                                    analytics.track(AnalyticsEventName.SLIP_PRINTED)
                                } catch (_: Throwable) {}
                            }
                        }
                    },
                    onEdit = { currentScreen = Screen.BuyEntry(it, returnScreen = screen.returnScreen) },
                    onDelete = {
                        val idToDelete = buyEntry?.id ?: return@BuyTransactionReceiptScreen
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, coroutineScope) {
                                buyRepo.voidBuyEntry(idToDelete, com.appwork.mandisamiti.domain.model.VoidReason.WRONG_ENTRY)
                            }
                            syncScheduler.scheduleOneTimeSync()
                            currentScreen = screen.backTarget()
                        }
                    },
                    onNewBuy = {
                        currentScreen = Screen.BuyEntry(
                            initialPartyId = buyEntry?.takeUnless { it.isKhaate }?.farmerId,
                            returnScreen = screen.returnScreen ?: Screen.BuyList
                        )
                    },
                    sixRLots = sixRLots,
                    onSixRClick = { lotId -> currentScreen = Screen.SixR(screen.id, lotId, screen) },
                    needsSixR = buyEntry?.id?.let { it in requiredSixREntryIds } ?: false,
                    onToggleNeedsSixR = { required ->
                        val entryId = buyEntry?.id ?: return@BuyTransactionReceiptScreen
                        coroutineScope.launch {
                            sixRRepo.setSixRRequired(entryId, required)
                        }
                    },
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    onBack = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.SellEntry -> {
                var stockLines by remember(shopId) { mutableStateOf<List<com.appwork.mandisamiti.domain.model.StockLine>>(emptyList()) }
                val parties by partyRepo.getPartiesStream(shopId ?: "").collectAsState(initial = emptyList())
                val lends by lendRepo.getLendEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val sellForm = remember(tradeSettings, screen.existingId, screen.initialPartyId) {
                    com.appwork.mandisamiti.ui.sell.SellEntryFormState(tradeSettings)
                }
                val buyerPartyId = com.appwork.mandisamiti.ui.buy.BuyPartyResolver.existing(parties, sellForm.selectedBuyerId, sellForm.phone)?.id
                LaunchedEffect(buyerPartyId, lends) {
                    val open = lends
                        .filter { !it.isVoid && it.partyId == buyerPartyId && it.lendType == com.appwork.mandisamiti.domain.model.LendType.MONEY }
                        .sortedBy { it.entryDate }
                    var totalDebt = 0L
                    for (lend in open) {
                        val live = lendRepo.getSettlements(lend.id).filter { !it.isVoid }
                        val principal = (lend.amountPaisa - live.sumOf { it.principalPaisa }).coerceAtLeast(0L)
                        if (principal <= 0L) continue
                        val rate = lend.monthlyRatePercent
                        val interest = com.appwork.mandisamiti.domain.math.RuralInterestEngine.interestDue(
                            lend.amountPaisa, rate, lend.entryDate, live, kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                        )
                        totalDebt += (principal + interest)
                    }
                    sellForm.setLoan(totalDebt)

                    if (buyerPartyId != null) {
                        val partyCash = cashRepo.getTransactionsByPartyStream(buyerPartyId).first()
                        val deposit = sellDepositPaisa(partyCash)
                        sellForm.setDeposit(deposit)
                    } else {
                        sellForm.setDeposit(0L)
                    }
                }
                LaunchedEffect(shopId) {
                    if (shopId != null) {
                        stockLines = stockUseCase.lines(shopId)
                    }
                }
                SellEntryScreen(
                    shopId = shopId ?: "",
                    existingId = screen.existingId,
                    initialPartyId = screen.initialPartyId,
                    sellRepository = sellRepo,
                    tradeSettings = tradeSettings,
                    formState = sellForm,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    stockLines = stockLines,
                    parties = parties,
                    onSaved = { entry, party ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.SELL_SAVED, coroutineScope) {
                                val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                                if (party != null) {
                                    partyRepo.saveParty(party)
                                }
                                if (screen.existingId == null) {
                                    com.appwork.mandisamiti.ui.khaate.saveKhaateAware(entry.isKhaate, entry.shopId, "BUYER", partyRepo) {
                                        sellRepo.saveSellEntry(entry)
                                    }
                                    if (entry.receivedPaisa > 0L) {
                                        val advanceTx = com.appwork.mandisamiti.domain.model.CashTransaction(
                                            id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                            shopId = entry.shopId,
                                            partyId = entry.buyerId,
                                            transactionType = com.appwork.mandisamiti.domain.model.TransactionType.JAMA_RECEIVED,
                                            amountPaisa = entry.receivedPaisa,
                                            transactionDate = sellForm.cashRowTimestamp(),
                                            paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.CASH,
                                            remarks = "बिक्री अग्रिम: पर्ची #${entry.slipNo ?: ""}",
                                            createdAt = now,
                                            updatedAt = now,
                                            sourceEntryType = "SELL",
                                            sourceEntryId = entry.id,
                                        )
                                        cashRepo.recordTransaction(advanceTx)
                                    }

                                    val isSound = shopRepo.getShopProfileStream().first()?.isSoundEnabled ?: true
                                    val weightQtl = com.appwork.mandisamiti.domain.math.MandiMathEngine.gramsToQuintals(entry.totalWeightGrams)
                                    val amountRs = com.appwork.mandisamiti.domain.math.MandiMathEngine.paisaToRupeesString(entry.totalReceivablePaisa)
                                    val speech = "कुल वजन $weightQtl क्विंटल, कुल राशि ₹$amountRs।"
                                    ttsManager.speak(speech, isSound)
                                } else {
                                    com.appwork.mandisamiti.ui.khaate.saveKhaateAware(entry.isKhaate, entry.shopId, "BUYER", partyRepo) { sellRepo.editSellEntry(entry) }
                                }
                            }
                            syncScheduler.scheduleOneTimeSync()
                            currentScreen = if (entry.isKhaate) screen.backTarget() else Screen.SellReceipt(entry.id, screen.returnScreen)
                        }
                    },
                    onBack = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.SellList -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val sells by sellRepo.getSellEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val parties by partyRepo.getPartiesStream(shopId ?: "").collectAsState(initial = emptyList())
                SellTransactionsListScreen(
                    entries = sells,
                    partyNamesById = parties.associate { it.id to it.name },
                    partyPhonesById = parties.mapNotNull { p -> p.phone?.takeIf { it.isNotBlank() }?.let { p.id to it } }.toMap(),
                    onOpen = { id -> currentScreen = Screen.SellReceipt(id) },
                    onNew = { currentScreen = Screen.SellEntry(null) },
                    onBack = { currentScreen = screen.backTarget() },
                    onVoid = { id, reason ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, coroutineScope) {
                                sellRepo.voidSellEntry(id, reason)
                            }
                            syncScheduler.scheduleOneTimeSync()
                        }
                    }
                )
            }
            is Screen.SellReceipt -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                var sellEntry by remember { mutableStateOf<com.appwork.mandisamiti.domain.model.SellEntry?>(null) }
                var receiptParty by remember(screen.id) { mutableStateOf<com.appwork.mandisamiti.domain.model.Party?>(null) }
                val receiptShop by shopRepo.getShopProfileStream().collectAsState(initial = null)
                val sellCashTransactions by cashRepo.getTransactionsByShopStream(shopId ?: "").collectAsState(initial = emptyList())
                val sellAllBuys by buyRepo.getBuyEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val sellAllSells by sellRepo.getSellEntriesStream(shopId ?: "").collectAsState(initial = emptyList())
                val sellGallaCashPaisa = remember(sellCashTransactions, sellAllBuys, sellAllSells) {
                    com.appwork.mandisamiti.domain.cash.CashDrawer.balancePaisa(sellCashTransactions, sellAllBuys, sellAllSells)
                }
                LaunchedEffect(screen.id) {
                    sellEntry = sellRepo.getSellEntryById(screen.id)
                    receiptParty = sellEntry?.buyerId?.let { partyRepo.getPartyById(it) }
                }
                SellTransactionReceiptScreen(
                    id = screen.id,
                    whatsAppApps = whatsAppShareManager::installedApps,
                    entry = sellEntry,
                    buyerName = receiptParty?.name ?: sellEntry?.buyerId.orEmpty(),
                    shopName = receiptShop?.shopName.orEmpty(),
                    mandiName = receiptShop?.mandiName.orEmpty(),
                    shopAddress = receiptShop?.address,
                    shopGstin = receiptShop?.gstin,
                    shopLicenceNo = receiptShop?.licenceNo,
                    shopPhone = receiptShop?.phoneNumber,
                    partyVillage = receiptParty?.village,
                    partyPhone = receiptParty?.phone,
                    gallaCashPaisa = sellGallaCashPaisa,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    onSettleCash = { amountPaisa ->
                        val current = sellEntry ?: return@SellTransactionReceiptScreen
                        val currentShop = shopId ?: return@SellTransactionReceiptScreen
                        coroutineScope.launch {
                            val fresh = sellRepo.getSellEntryById(current.id) ?: return@launch
                            if (fresh.isVoid) return@launch
                            val applied = minOf(amountPaisa, fresh.balanceDuePaisa)
                            if (applied <= 0L) return@launch
                            recordAction(analytics, AnalyticsEventName.PAYMENT_SAVED, coroutineScope) {
                                val now = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()
                                sellRepo.editSellEntry(
                                    fresh.copy(
                                        receivedPaisa = fresh.receivedPaisa + applied,
                                        balanceDuePaisa = fresh.balanceDuePaisa - applied,
                                        updatedAt = now,
                                        revision = fresh.revision + 1
                                    )
                                )
                                val slipRef = fresh.slipNo?.let { "#$it" } ?: fresh.id.takeLast(5)
                                cashRepo.recordTransaction(
                                    com.appwork.mandisamiti.domain.model.CashTransaction(
                                        id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                        shopId = currentShop,
                                        partyId = fresh.buyerId,
                                        transactionType = com.appwork.mandisamiti.domain.model.TransactionType.JAMA_RECEIVED,
                                        amountPaisa = applied,
                                        paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.CASH,
                                        transactionDate = now,
                                        remarks = "बिक्री पर्ची $slipRef नकद प्राप्त",
                                        createdAt = now,
                                        updatedAt = now,
                                        sourceEntryType = "SELL",
                                        sourceEntryId = fresh.id
                                    )
                                )
                            }
                            syncScheduler.scheduleOneTimeSync()
                            sellEntry = sellRepo.getSellEntryById(screen.id)
                        }
                    },
                    onShareWhatsApp = { text, phone, app ->
                        whatsAppShareManager.shareText(text, phone, app)
                        coroutineScope.launch {
                            try {
                                analytics.track(AnalyticsEventName.SLIP_SHARED)
                            } catch (_: Throwable) {}
                        }
                    },
                    onPrint = receiptPrinter?.let { printer ->
                        { html ->
                            val job = "बिल_${screen.id.takeLast(6)}"
                            printer.printHtml(job, html)
                            coroutineScope.launch {
                                try {
                                    analytics.track(AnalyticsEventName.SLIP_PRINTED)
                                } catch (_: Throwable) {}
                            }
                        }
                    },
                    onEdit = { currentScreen = Screen.SellEntry(it, returnScreen = screen.returnScreen) },
                    onDelete = {
                        val idToDelete = sellEntry?.id ?: return@SellTransactionReceiptScreen
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, coroutineScope) {
                                sellRepo.voidSellEntry(idToDelete, com.appwork.mandisamiti.domain.model.VoidReason.WRONG_ENTRY)
                            }
                            syncScheduler.scheduleOneTimeSync()
                            currentScreen = screen.backTarget()
                        }
                    },
                    onNewSell = {
                        currentScreen = Screen.SellEntry(
                            initialPartyId = sellEntry?.takeUnless { it.isKhaate }?.buyerId,
                            returnScreen = screen.returnScreen ?: Screen.SellList
                        )
                    },
                    onBack = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.GrainLendEntry -> {
                val parties by partyRepo.getPartiesStream(shopId ?: "").collectAsState(initial = emptyList())
                LendEntryScreen(
                    shopId = shopId ?: "",
                    parties = parties,
                    lendRepository = lendRepo,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    grainOnly = true,
                    onSaved = { entry, party ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.UDHAAR_SAVED, coroutineScope) {
                                if (party != null) partyRepo.saveParty(party)
                                lendRepo.saveLendEntry(entry)
                            }
                            syncScheduler.scheduleOneTimeSync()
                            currentScreen = Screen.LendList
                        }
                    },
                    onBack = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.LendList -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val udhaarViewModel = remember(shopId) {
                    UdhaarLandingViewModel(shopId, lendRepo, partyRepo, udhaarUseCase, analytics = analytics)
                }
                UdhaarLandingScreen(
                    viewModel = udhaarViewModel,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    initialPage = lendListSelectedTab,
                    onPageChanged = { lendListSelectedTab = it },
                    onPartyClick = { partyId, direction ->
                        currentScreen = Screen.UdhaarPerson(partyId, direction)
                    },
                    onBack = { currentScreen = Screen.Home },
                    onLoanSaved = { syncScheduler.scheduleOneTimeSync() }
                )
            }
            is Screen.UdhaarPerson -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val personViewModel = remember(shopId, screen.partyId, screen.direction) {
                    UdhaarPersonViewModel(
                        partyId = screen.partyId,
                        direction = screen.direction,
                        shopId = shopId,
                        lendRepository = lendRepo,
                        partyRepository = partyRepo,
                        udhaarUseCase = udhaarUseCase,
                        analytics = analytics,
                    )
                }
                UdhaarPersonScreen(
                    viewModel = personViewModel,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    onBack = { currentScreen = screen.backTarget() },
                    onRepaymentSaved = { syncScheduler.scheduleOneTimeSync() },
                    onOpenKhata = { party ->
                        currentScreen = partyKhataScreen(party.id, returnScreen = screen)
                    }
                )
            }
            is Screen.ExpenseEntry -> {
                var existing by remember(screen.existingId) { mutableStateOf<com.appwork.mandisamiti.domain.model.ExpenseEntry?>(null) }
                var loaded by remember(screen.existingId) { mutableStateOf(screen.existingId == null) }
                LaunchedEffect(screen.existingId) {
                    screen.existingId?.let { existing = expenseRepo.getExpenseById(it); loaded = true }
                }
                if (loaded) ExpenseEntryScreen(
                    shopId = shopId ?: "",
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    existing = existing,
                    onOpenList = { currentScreen = Screen.ExpenseList },
                    onSaved = { entry ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.EXPENSE_SAVED, coroutineScope) {
                                val expenseDetails = entry.remarks?.trim().orEmpty()
                                val expenseLabel = expenseDetails.substringBefore('\n').ifBlank { entry.category.labelHi() }
                                val note = expenseDetails.substringAfter('\n', "").trim()
                                val baseRem = "खर्च: $expenseLabel${if (note.isBlank()) "" else " - $note"}"
                                if (screen.existingId != null) {
                                    expenseRepo.editExpense(entry, baseRem)
                                } else {
                                    expenseRepo.saveExpense(entry)
                                    if (entry.paymentMode == com.appwork.mandisamiti.domain.model.ExpensePaymentMode.CASH) {
                                        cashRepo.recordTransaction(
                                            com.appwork.mandisamiti.domain.model.CashTransaction(
                                                id = com.appwork.mandisamiti.domain.id.IdGenerator.newId(),
                                                shopId = shopId ?: "",
                                                partyId = "EXPENSE_${entry.category.name}",
                                                transactionType = com.appwork.mandisamiti.domain.model.TransactionType.UDHAR_GIVEN,
                                                amountPaisa = entry.amountPaisa,
                                                paymentMode = com.appwork.mandisamiti.domain.model.PaymentMode.CASH,
                                                transactionDate = entry.entryDate,
                                                remarks = "$baseRem [EXPENSE:${entry.id}]",
                                                createdAt = entry.createdAt,
                                                updatedAt = entry.updatedAt,
                                            )
                                        )
                                    }
                                }
                            }
                            syncScheduler.scheduleOneTimeSync()
                            currentScreen = if (screen.existingId != null) Screen.ExpenseList else Screen.Home
                        }
                    },
                    onBack = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.ExpenseList -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val expenses by expenseRepo.getExpensesStream(shopId ?: "").collectAsState(initial = emptyList())
                com.appwork.mandisamiti.ui.expense.ExpenseListScreen(
                    entries = expenses,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    onOpen = { id -> currentScreen = Screen.ExpenseEntry(id) },
                    onDeleteExpense = { id ->
                        coroutineScope.launch {
                            recordAction(analytics, AnalyticsEventName.ENTRY_DELETED, coroutineScope) {
                                expenseRepo.voidExpense(id, com.appwork.mandisamiti.domain.model.VoidReason.WRONG_ENTRY)
                            }
                            syncScheduler.scheduleOneTimeSync()
                        }
                    },
                    onBack = { currentScreen = Screen.Home },
                )
            }
            is Screen.AllKhata -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val allKhataViewModel = remember(shopId) {
                    HomeViewModel(
                        shopId = shopId!!,
                        shopProfileRepository = shopRepo,
                        partyRepository = partyRepo,
                        tradeSettingsRepository = tradeSettingsRepo,
                        viewModelScope = coroutineScope,
                        onLocalWrite = { syncScheduler.scheduleOneTimeSync() },
                        pendingSyncCountProvider = null,
                        initialSearchQuery = allKhataSearchQuery,
                        initialFilter = allKhataFilter,
                        initialTypeFilter = allKhataTypeFilter,
                    )
                }
                val allKhataState by allKhataViewModel.uiState.collectAsState()
                KhataLedgerTabScreen(
                    uiState = allKhataState,
                    onSearchQueryChanged = { query ->
                        allKhataSearchQuery = query
                        allKhataViewModel.onSearchQueryChanged(query)
                    },
                    onFilterSelected = { filter ->
                        allKhataFilter = filter
                        allKhataViewModel.onFilterSelected(filter)
                    },
                    onTypeFilterSelected = { typeFilter ->
                        allKhataTypeFilter = typeFilter
                        allKhataViewModel.onTypeFilterSelected(typeFilter)
                    },
                    onPartyClick = { party ->
                        currentScreen = partyKhataScreen(party.id, returnScreen = Screen.AllKhata)
                    },
                    onCreateParty = { name, village, phone, type, gstin, mandiLicense ->
                        allKhataViewModel.createParty(name, village, phone, type, gstin, mandiLicense)
                    },
                    onUpdatePartyPhone = { party, phone -> allKhataViewModel.updatePartyPhone(party, phone) },
                    onPhoneNeeded = { onAdd -> onAdd() },
                    onBack = { currentScreen = screen.backTarget() },
                    isEnglish = allKhataState.isEnglish
                )
            }
            is Screen.StockSheet -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                var stockLines by remember { mutableStateOf<List<com.appwork.mandisamiti.domain.model.StockLine>>(emptyList()) }
                LaunchedEffect(shopId) {
                    shopId?.let { stockLines = stockUseCase.lines(it) }
                }
                StockBreakdownSheet(
                    stockLines = stockLines,
                    onDismiss = { currentScreen = screen.backTarget() }
                )
            }
            is Screen.SubscriptionContact -> {
                MandiBackHandler { currentScreen = screen.backTarget() }
                val quota by quotaRepo.getQuotaStatus(shopId).collectAsState(initial = null)
                val shopProfile by shopRepo.getShopProfileStream().collectAsState(initial = null)
                com.appwork.mandisamiti.ui.billing.SubscriptionContactScreen(
                    quota = quota,
                    shopName = shopProfile?.shopName,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    onBack = { currentScreen = Screen.Home }
                )
            }
            is Screen.SixRPending -> {
                com.appwork.mandisamiti.platform.MandiBackHandler { currentScreen = Screen.Home }
                com.appwork.mandisamiti.ui.sixr.PendingSixRScreen(
                    shopId = shopId.orEmpty(),
                    buyRepository = buyRepo,
                    partyRepository = partyRepo,
                    sixRRepository = sixRRepo,
                    isEnglish = tradeSettings?.isEnglish ?: false,
                    onOpen = { entryId, lotId -> currentScreen = Screen.SixR(entryId, lotId, Screen.SixRPending) },
                    onBack = { currentScreen = Screen.Home }
                )
            }
            is Screen.SixR -> {
                var map by remember { mutableStateOf<com.appwork.mandisamiti.domain.sixr.FieldMap?>(null) }
                LaunchedEffect(Unit) { map = fieldMapRepo.current() }
                val loaded = map
                if (loaded != null) {
                    val portal = com.appwork.mandisamiti.platform.rememberPortalHandle(loaded.css)
                    if (portal == null) {
                        com.appwork.mandisamiti.ui.sixr.SixRUnsupported(
                            isEnglish = tradeSettings?.isEnglish ?: false,
                            onBack = { currentScreen = screen.backTarget() }
                        )
                    } else {
                        val scope = rememberCoroutineScope()
                        val vm = remember(screen, portal) {
                            com.appwork.mandisamiti.ui.sixr.SixRViewModel(
                                shopId = shopId.orEmpty(),
                                entryId = screen.entryId,
                                lotId = screen.lotId,
                                buyRepository = buyRepo,
                                partyRepository = partyRepo,
                                shopRepository = shopRepo,
                                sixR = sixRRepo,
                                fieldMap = loaded,
                                page = portal.page,
                                scope = scope
                            )
                        }
                        com.appwork.mandisamiti.ui.sixr.SixRScreen(
                            viewModel = vm,
                            portal = portal,
                            isEnglish = tradeSettings?.isEnglish ?: false,
                            onBack = {
                                syncScheduler.scheduleOneTimeSync()
                                currentScreen = screen.backTarget()
                            }
                        )
                    }
                }
            }
        }
    }
}
