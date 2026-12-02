package com.appwork.mandisamiti

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import com.appwork.mandisamiti.data.auth.AndroidSessionStore
import com.appwork.mandisamiti.data.auth.AuthApi
import com.appwork.mandisamiti.data.auth.mandiHttpClient
import com.appwork.mandisamiti.platform.ReceiptPrinter
import com.appwork.mandisamiti.platform.SoundboxTtsManager
import com.appwork.mandisamiti.platform.WhatsAppShareManager
import com.appwork.mandisamiti.platform.apiBaseUrl

class MainActivity : ComponentActivity() {

    private lateinit var ttsManager: SoundboxTtsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val database = AppDatabaseHolder.get(applicationContext)
        database.transaction {
            database.appDatabaseQueries.backfillPartiesFromBuyEntries()
            database.appDatabaseQueries.backfillPartiesFromSellEntries()
            database.appDatabaseQueries.backfillPartiesFromLendEntries()
        }
        ttsManager = SoundboxTtsManager(applicationContext)
        val whatsAppShareManager = WhatsAppShareManager(applicationContext)
        val receiptPrinter = ReceiptPrinter(this)
        val sessionStore = AndroidSessionStore(applicationContext)
        if (sessionStore.current() == null) {
            val existingShop = database.appDatabaseQueries.getShopProfile().executeAsOneOrNull()
            if (existingShop != null) {
                sessionStore.save(com.appwork.mandisamiti.data.auth.Session(existingShop.id, com.appwork.mandisamiti.data.auth.LOCAL_OFFLINE_TOKEN, com.appwork.mandisamiti.data.auth.LOCAL_OFFLINE_TOKEN))
            }
        }
        val deviceIds = com.appwork.mandisamiti.data.auth.AndroidDeviceIdStore(applicationContext)
        val authApi = AuthApi(mandiHttpClient(), apiBaseUrl, deviceIds::get)
        val syncScheduler = com.appwork.mandisamiti.sync.AndroidSyncScheduler(applicationContext)
        if (sessionStore.current() != null) syncScheduler.schedulePeriodicSync()

        setContent {
            App(
                database = database,
                ttsManager = ttsManager,
                whatsAppShareManager = whatsAppShareManager,
                sessionStore = sessionStore,
                authApi = authApi,
                syncScheduler = syncScheduler,
                receiptPrinter = receiptPrinter,
                appVersion = BuildConfig.VERSION_NAME
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::ttsManager.isInitialized) {
            ttsManager.shutdown()
        }
    }
}
