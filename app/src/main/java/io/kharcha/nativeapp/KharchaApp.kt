package io.kharcha.nativeapp

import android.app.Application
import io.kharcha.engine.KharchaCapturePipeline
import io.kharcha.nativeapp.notifications.TransactionAlertNotifications

/**
 * Application entry point: registers the realtime transaction-logged
 * notification hook even when an SMS or bank alert wakes the process
 * without MainActivity open.
 */
class KharchaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        KharchaCapturePipeline.setOnLiveTransactionInsertedListener { ctx, tx ->
            TransactionAlertNotifications.post(ctx, tx)
        }
    }
}
