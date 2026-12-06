package expo.modules.kharchaengine

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class KharchaNotificationListenerService : NotificationListenerService() {

    companion object {
        private val executor: ExecutorService = Executors.newSingleThreadExecutor()

        val DEFAULT_UPI_PACKAGES = setOf(
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "in.amazon.mShop.android.shopping",
            "com.dreamplug.androidapp",
            "com.whatsapp",
            "com.sbi.lotusintouch",
            "com.csam.icici.bank.imobile",
            "com.snapwork.hdfc"
        )
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(ComponentName(this, KharchaNotificationListenerService::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg !in DEFAULT_UPI_PACKAGES) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        if (bigText.isNotEmpty()) text = bigText
        if (text.isEmpty() && notification.tickerText != null) {
            text = notification.tickerText.toString().trim()
        }
        val combined = listOf(title, text).filter { it.isNotEmpty() }.joinToString(" · ")
        if (combined.isEmpty()) return

        val appContext = applicationContext
        val postTime = sbn.postTime
        executor.execute {
            KharchaCapturePipeline.ingest(appContext, combined, pkg, postTime)
        }
    }
}
