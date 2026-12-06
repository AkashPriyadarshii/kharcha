package expo.modules.kharchaengine

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import uniffi.kharcha_core.BalanceInput
import uniffi.kharcha_core.RecurringInput
import uniffi.kharcha_core.detectRecurringSubscriptions
import uniffi.kharcha_core.simplifyDebts
import uniffi.kharcha_core.splitBill

class KharchaEngineModule : Module() {
    override fun definition() = ModuleDefinition {
        Name("KharchaEngine")

        Function("isAvailable") { true }

        Function("isNotificationListenerEnabled") {
            val ctx = appContext.reactContext ?: return@Function false
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        }

        Function("openNotificationListenerSettings") {
            val ctx = appContext.reactContext ?: return@Function null
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            null
        }

        AsyncFunction("ingestText") { body: String, sender: String, timestampMs: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaCapturePipeline.ingest(ctx, body, sender, timestampMs)?.toMap()
        }

        AsyncFunction("drainSmsInbox") { sinceMs: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction 0
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                return@AsyncFunction 0
            }
            var inserted = 0
            var processed = 0
            ctx.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} ASC"
            )?.use { c ->
                while (processed < 500 && c.moveToNext()) {
                    processed += 1
                    val sender = c.getString(0) ?: ""
                    val body = c.getString(1) ?: ""
                    val dateMs = c.getLong(2)
                    if (KharchaCapturePipeline.ingest(ctx, body, sender, dateMs) != null) {
                        inserted += 1
                    }
                }
            }
            inserted
        }

        AsyncFunction("getTransactions") {
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            KharchaDb.getInstance(ctx).getAllLive().map { it.toMap() }
        }

        AsyncFunction("updateTransaction") { id: Long, merchant: String, category: String, note: String? ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).updateTransaction(id, merchant, category, note)
            null
        }

        AsyncFunction("softDeleteTransaction") { id: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).softDelete(id)
            null
        }

        AsyncFunction("restoreTransaction") { id: Long ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            KharchaDb.getInstance(ctx).restoreTransaction(id)
            null
        }

        AsyncFunction("replaceTransactions") { txs: List<Map<String, Any?>> ->
            val ctx = appContext.reactContext ?: return@AsyncFunction null
            val validated = txs.map { raw ->
                val amountPaise = (raw["amountPaise"] as? Number)?.toLong()
                    ?: throw IllegalArgumentException("Missing or invalid amountPaise")
                val merchant = (raw["merchant"] as? String)?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("Missing or invalid merchant")
                val category = (raw["category"] as? String)?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("Missing or invalid category")
                val isIncome = raw["isIncome"] as? Boolean ?: false
                val timestampMs = (raw["timestampMs"] as? Number)?.toLong()
                    ?: throw IllegalArgumentException("Missing or invalid timestampMs")
                val sender = (raw["sender"] as? String) ?: "IMPORT"
                val contentHash = (raw["contentHash"] as? String) ?: "0"
                StoredTransaction(
                    id = 0L,
                    amountPaise = amountPaise,
                    merchant = merchant,
                    category = category,
                    isIncome = isIncome,
                    upiRef = raw["upiRef"] as? String,
                    balancePaise = (raw["balancePaise"] as? Number)?.toLong(),
                    accountMask = raw["accountMask"] as? String,
                    bankName = raw["bankName"] as? String,
                    needsReview = raw["needsReview"] as? Boolean ?: false,
                    paymentMethod = raw["paymentMethod"] as? String,
                    note = raw["note"] as? String,
                    sender = sender,
                    timestampMs = timestampMs,
                    contentHash = contentHash,
                    isDeleted = raw["isDeleted"] as? Boolean ?: false
                )
            }
            KharchaDb.getInstance(ctx).replaceTransactions(validated)
            null
        }

        AsyncFunction("addManualTransaction") { amountPaise: Long, merchant: String, category: String ->
            val ctx = appContext.reactContext ?: throw IllegalStateException("No context")
            val row = StoredTransaction(
                id = 0L,
                amountPaise = amountPaise,
                merchant = merchant,
                category = category,
                isIncome = false,
                upiRef = null,
                balancePaise = null,
                accountMask = null,
                bankName = null,
                needsReview = false,
                paymentMethod = "CASH",
                note = null,
                sender = "MANUAL",
                timestampMs = System.currentTimeMillis(),
                contentHash = "0",
                isDeleted = false
            )
            val id = KharchaDb.getInstance(ctx).insertTransaction(row)
            row.copy(id = id).toMap()
        }

        Function("splitBill") { totalPaise: Long, count: Long ->
            require(count in 1..10_000) { "Invalid split count: $count" }
            splitBill(totalPaise, count.toULong())
        }

        Function("simplifyDebts") { balances: List<Map<String, Any>> ->
            val input = balances.map {
                val name = it["name"] as? String
                    ?: throw IllegalArgumentException("Missing or invalid 'name' in balance entry")
                val netBalancePaise = (it["netBalancePaise"] as? Number)?.toLong()
                    ?: throw IllegalArgumentException("Missing or invalid 'netBalancePaise' in balance entry")
                BalanceInput(
                    name = name,
                    netBalancePaise = netBalancePaise
                )
            }
            simplifyDebts(input).map {
                mapOf(
                    "debtor" to it.debtor,
                    "creditor" to it.creditor,
                    "amountPaise" to it.amountPaise
                )
            }
        }

        AsyncFunction("detectRecurring") {
            val ctx = appContext.reactContext ?: return@AsyncFunction emptyList<Map<String, Any?>>()
            val inputs = KharchaDb.getInstance(ctx).getAllLive()
                .filter { !it.isIncome }
                .map { RecurringInput(it.merchant, it.amountPaise, it.timestampMs) }
            detectRecurringSubscriptions(inputs).map {
                mapOf(
                    "merchant" to it.merchant,
                    "amountPaise" to it.amountPaise,
                    "cadence" to it.cadence.name,
                    "occurrences" to it.occurrences.toInt(),
                    "lastTimestampMs" to it.lastTimestampMs,
                    "nextExpectedMs" to it.nextExpectedMs
                )
            }
        }
    }
}
