package io.kharcha.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class KharchaSmsReceiver : BroadcastReceiver() {

    companion object {
        private const val OPPO_SMS_ACTION = "android.provider.OppoSpeechAssist.SMS_RECEIVED"
        private val recentFingerprints = ConcurrentHashMap<String, Long>()
        private const val DEDUPE_TTL_MS = 5_000L
        private const val MAX_FINGERPRINTS = 64
        private val executor: ExecutorService = Executors.newSingleThreadExecutor()

        private fun md5(raw: String): String =
            MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION && action != OPPO_SMS_ACTION) return

        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull() ?: return
        if (parts.isEmpty()) return

        val sender = parts.first().displayOriginatingAddress ?: parts.first().originatingAddress ?: ""
        val body = parts.joinToString(separator = "") { it.displayMessageBody ?: it.messageBody ?: "" }
        val timestampMs = parts.first().timestampMillis
        if (body.isBlank()) return

        val fp = md5("$sender|$body|$timestampMs")
        val now = SystemClock.elapsedRealtime()
        val prev = recentFingerprints[fp]
        if (prev != null && (now - prev) < DEDUPE_TTL_MS) return
        recentFingerprints.entries.removeIf { now - it.value >= DEDUPE_TTL_MS }
        if (recentFingerprints.size >= MAX_FINGERPRINTS) {
            val oldestKey = recentFingerprints.minByOrNull { it.value }?.key
            if (oldestKey != null) recentFingerprints.remove(oldestKey)
        }
        recentFingerprints[fp] = now

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        executor.execute {
            try {
                KharchaCapturePipeline.ingestLive(appContext, body, sender, timestampMs)
            } catch (_: Exception) {
                // K5: never let a capture failure kill the executor thread;
                // queue log-free (body goes to the inbox queue, never a log).
                KharchaCapturePipeline.queueRealtimeError(appContext, body, sender, timestampMs)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
