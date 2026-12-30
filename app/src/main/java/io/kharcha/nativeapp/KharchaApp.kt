package io.kharcha.nativeapp

import android.app.Application
import android.util.Log
import io.kharcha.data.SettingsStore
import io.kharcha.engine.KharchaCapturePipeline
import io.kharcha.nativeapp.notifications.TransactionAlertNotifications
import io.kharcha.nativeapp.ui.PrivacyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Application entry point: registers the realtime transaction-logged
 * notification hook and keeps the stealth flag cached off-thread so
 * background SMS captures never call runBlocking.
 */
class KharchaApp : Application() {
    internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val privacyStore = PrivacyStore(SettingsStore(applicationContext))
        appScope.launch {
            try {
                privacyStore.stealthFlow().collect { enabled ->
                    TransactionAlertNotifications.updateCachedStealth(enabled)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("KharchaApp", "Failed to observe stealth preference", e)
            }
        }
        KharchaCapturePipeline.setOnLiveTransactionInsertedListener { ctx, tx ->
            TransactionAlertNotifications.post(ctx, tx)
        }
    }
}
