package expo.modules.kharchaengine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class KharchaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        KharchaNotificationListenerService.recoverListener(context, immediateToggle = true)
    }
}
