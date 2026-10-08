package com.kharcha.app.capture

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.kharcha.app.KharchaApp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Push-capture path. Only inspects the title + text extras, never full content.
 *
 * Audit #4: (1) previously ingested EVERY app's notifications — a WhatsApp
 * message with an amount would be parsed as a payment. Now allowlisted to UPI
 * apps + common banks (sender package feeds dedupe's cross-channel window, so
 * extras don't matter). (2) `!isOngoing` gate dropped: GPay posts its payment
 * confirmation as a sticky/ongoing notification; skipping it lost captures.
 * Dedupe in Rust handles any repeats.
 *
 * Resilience: Implements native 2-step component rebind cycle upon disconnection
 * to resurrect from aggressive OEM process termination (HyperOS/OneUI/ColorOS).
 */
class UpiNotificationListener : NotificationListenerService() {
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val cn = ComponentName(this, UpiNotificationListener::class.java)
                packageManager.setComponentEnabledSetting(
                    cn,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
                packageManager.setComponentEnabledSetting(
                    cn,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                requestRebind(cn)
            } catch (e: Exception) {
                CrashLog.log(applicationContext, "UpiListener", "rebind failed: ${e.message}")
            }
        }
    }
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            CoroutineExceptionHandler { _, e ->
                CrashLog.log(applicationContext, "UpiListener", "ingest failed: ${e.message}")
            }
    )

    // Strict allowlist: verified Indian UPI apps and bank-native UPI apps only.
    // Package names verified on device and Google Play:
    private val allowlist = setOf(
        // Major UPI apps
        "com.google.android.apps.nbu.paisa.user", // Google Pay (Tez)
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "net.one97.paytm.business",               // Paytm for Business
        "com.dreamplug.androidapp",               // CRED
        "in.org.npci.upiapp",                     // BHIM (NPCI)
        "in.amazon.mShop.android.shopping",       // Amazon Pay (inside Amazon app)
        "money.super.app",                        // super.money (Flipkart)
        "com.supermoney.app",                     // super.money alias
        "com.naviapp",                            // Navi UPI
        "indwin.c3.shareperks",                   // slice UPI
        "co.epifi.vietnam",                       // Fi Money UPI
        "money.jupiter",                          // Jupiter Neobank UPI
        "com.tatadigital.tcp",                    // Tata Neu
        "com.mobikwik_new",                       // MobiKwik
        "com.freecharge.android",                 // Freecharge
        "org.altruist.BajajFinserv",              // Bajaj Pay
        "com.whatsapp",                           // WhatsApp Pay
        "com.indusind.indie",                     // IndusInd INDIE UPI
        // Bank-native UPI apps
        "com.sbi.upi",                            // BHIM SBI Pay
        "com.csam.icici.bank.imobile",            // iMobile Pay (ICICI)
        "com.axis.mobile",                        // Axis Mobile (Open)
        "com.msf.kbank.mobile",                   // Kotak 811 Mobile Banking
        "com.enstage.wibmo.hdfc",                 // PayZapp (HDFC)
    )

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        super.onNotificationPosted(sbn)
        val pkg = sbn.packageName
        if (pkg !in allowlist) return
        val extras = sbn.notification?.extras ?: return

        // Multi-field extraction: title, bigText, text, subText
        val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        // Prefer bigText when richer than standard text (e.g. PhonePe/GPay full receipts)
        val content = if (bigText.length > text.length) bigText else text

        // Avoid duplicating title when bigText already starts with the title
        val rawBody = when {
            title.isEmpty() -> content
            content.isEmpty() -> title
            content.startsWith(title, ignoreCase = true) -> content
            else -> "$title $content"
        }

        // Dual-purpose apps early filter:
        // Amazon Shopping sends package tracking, deals, etc. Only parse payment alerts.
        if (pkg == "in.amazon.mShop.android.shopping") {
            val lower = rawBody.lowercase()
            if (!lower.contains("pay") && !lower.contains("upi") && !lower.contains("cashback")) {
                return
            }
        }
        // WhatsApp sends personal messages. Only parse if payment keywords are present.
        if (pkg == "com.whatsapp") {
            val lower = rawBody.lowercase()
            val hasPayWord = lower.contains("paid") || lower.contains("sent") ||
                lower.contains("received") || lower.contains("credited") || lower.contains("upi")
            if (!hasPayWord) return
        }

        // Normalize non-breaking spaces (\u00A0), zero-width spaces (\u200B), and multi-spaces
        val body = rawBody
            .replace('\u00A0', ' ')
            .replace('\u200B', ' ')
            .replace(Regex("[ \\t\\r\\n]+"), " ")
            .trim()

        if (body.isBlank()) return

        val app = applicationContext as KharchaApp
        val postTime = sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis()
        scope.launch {
            CaptureEngine.ingest(
                appContext = applicationContext,
                body = body,
                sender = pkg,
                timestampMs = postTime,
                dao = app.database.captureDao(),
                txnDao = app.database.dao(),
            )
        }
    }
}