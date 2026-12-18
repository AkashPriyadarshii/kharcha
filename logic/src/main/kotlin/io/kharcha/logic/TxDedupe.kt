package io.kharcha.logic

data class DedupeTx(
    val id: Int? = null, val amountPaise: Long, val merchant: String, val category: String? = null,
    val isIncome: Boolean, val upiRef: String? = null, val balancePaise: Long? = null,
    val accountMask: String? = null, val bankName: String? = null, val needsReview: Boolean? = null,
    val paymentMethod: String? = null, val note: String? = null, val sender: String,
    val timestampMs: Long, val contentHash: String? = null, val isDeleted: Boolean? = null, val userEdited: Boolean? = null,
)
data class DedupeResult<T>(val unique: List<T>, val duplicatesRemoved: Int, val repaired: Int)

object TxDedupe {
    private const val UPI_WINDOW_MS = 24L * 60 * 60 * 1000
    private const val CHARGE_WINDOW_MS = 10L * 60 * 1000
    private val upiRefRe = Regex("^\\d{12}$")
    private val artifactTextRe = Regex(
        "\\b(avl\\.?\\s*limit|available\\s*limit|avl\\.?\\s*bal(?:ance)?|available\\s*bal(?:ance)?|credit\\s*limit)\\b",
        RegexOption.IGNORE_CASE,
    )

    private fun normalizeAccountMask(mask: String?): String {
        if (mask.isNullOrEmpty()) return ""
        return mask.replace(Regex("[^a-zA-Z0-9]"), "").replace(Regex("^[xX]+"), "").lowercase()
    }

    private fun areAccountMasksCompatible(a: String?, b: String?): Boolean {
        val normA = normalizeAccountMask(a); val normB = normalizeAccountMask(b)
        if (normA.isEmpty() || normB.isEmpty()) return true
        return normA == normB || normA.endsWith(normB) || normB.endsWith(normA)
    }

    private fun isNotificationSender(sender: String): Boolean {
        val trimmed = sender.trim()
        return trimmed.contains('.') || Regex("^notif", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
    }

    private fun normalizeBankName(bankName: String?): String {
        if (bankName.isNullOrEmpty()) return ""
        return bankName.lowercase()
            .replace(Regex("\\bstate\\s+bank\\s+of\\s+india\\b"), "sbi")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\b(bank|ltd|limited|credit|debit|card|india)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun normalizeMerchant(merchant: String?): String {
        if (merchant.isNullOrEmpty()) return ""
        return merchant.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\b(pvt|ltd|limited|private|llp|inc|india|technologies|services)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun hasValidMatchingUpiRef(a: DedupeTx, b: DedupeTx): Boolean {
        val refA = a.upiRef?.trim() ?: ""; val refB = b.upiRef?.trim() ?: ""
        return upiRefRe.matches(refA) && refA == refB
    }

    private fun hasDistinctValidUpiRefs(a: DedupeTx, b: DedupeTx): Boolean {
        val refA = a.upiRef?.trim() ?: ""; val refB = b.upiRef?.trim() ?: ""
        return upiRefRe.matches(refA) && upiRefRe.matches(refB) && refA != refB
    }

    private fun hasParseArtifactMarker(tx: DedupeTx): Boolean {
        val merchant = tx.merchant.trim(); val note = tx.note?.trim() ?: ""
        return merchant.isEmpty() || normalizeMerchant(merchant).isEmpty() ||
            Regex("^unknown$", RegexOption.IGNORE_CASE).matches(merchant) ||
            artifactTextRe.containsMatchIn(merchant) || artifactTextRe.containsMatchIn(note)
    }

    private fun isDroppedDecimalAmount(artifactPaise: Long, cleanPaise: Long): Boolean {
        if (cleanPaise <= 0 || artifactPaise <= 0) return false
        // Overflow guard (doubt review): JS floats never wrap; Long would.
        // Amounts near Long.MAX are unreachable (parser caps at JS safe int),
        // but never multiply unchecked.
        if (cleanPaise <= Long.MAX_VALUE / 100 && artifactPaise == cleanPaise * 100) return true
        if (cleanPaise <= Long.MAX_VALUE / 10 && artifactPaise == cleanPaise * 10) return true
        return artifactPaise % 100 == 0L && cleanPaise % 100 != 0L &&
            (cleanPaise / 100) * 100 == artifactPaise
    }

    fun isSameUpiTransaction(a: DedupeTx, b: DedupeTx): Boolean {
        if (!hasValidMatchingUpiRef(a, b)) return false
        if (kotlin.math.abs(a.timestampMs - b.timestampMs) > UPI_WINDOW_MS) return false
        if (a.amountPaise != b.amountPaise) return false
        if (a.isIncome != b.isIncome) return false
        return areAccountMasksCompatible(a.accountMask, b.accountMask)
    }

    fun isSameCharge(a: DedupeTx, b: DedupeTx): Boolean {
        if (isNotificationSender(a.sender) == isNotificationSender(b.sender)) return false
        if (kotlin.math.abs(a.timestampMs - b.timestampMs) > CHARGE_WINDOW_MS) return false
        if (a.amountPaise != b.amountPaise) return false
        if (a.isIncome != b.isIncome) return false
        if (!areAccountMasksCompatible(a.accountMask, b.accountMask)) return false
        if (hasDistinctValidUpiRefs(a, b)) return false
        val bankA = normalizeBankName(a.bankName); val bankB = normalizeBankName(b.bankName)
        if (bankA.isEmpty() || bankA != bankB) return false
        val merchA = normalizeMerchant(a.merchant); val merchB = normalizeMerchant(b.merchant)
        return merchA.isNotEmpty() && merchA == merchB
    }

    fun isParseArtifact(existing: DedupeTx, incoming: DedupeTx): Boolean {
        if (existing.userEdited == true) return false
        if (existing.isDeleted == true || incoming.isDeleted == true) return false
        if (existing.isIncome != incoming.isIncome) return false
        if (incoming.amountPaise <= 0) return false
        if (hasDistinctValidUpiRefs(existing, incoming)) return false
        if (hasParseArtifactMarker(incoming)) return false

        val sameUpi = hasValidMatchingUpiRef(existing, incoming) &&
            areAccountMasksCompatible(existing.accountMask, incoming.accountMask) &&
            kotlin.math.abs(existing.timestampMs - incoming.timestampMs) <= UPI_WINDOW_MS

        val bankA = normalizeBankName(existing.bankName); val bankB = normalizeBankName(incoming.bankName)
        val merchA = normalizeMerchant(existing.merchant); val merchB = normalizeMerchant(incoming.merchant)
        val sameContext = bankA.isNotEmpty() && bankA == bankB &&
            areAccountMasksCompatible(existing.accountMask, incoming.accountMask) &&
            kotlin.math.abs(existing.timestampMs - incoming.timestampMs) <= CHARGE_WINDOW_MS &&
            (hasParseArtifactMarker(existing) || (merchA.isNotEmpty() && merchA == merchB))

        if (!sameUpi && !sameContext) return false
        if (hasParseArtifactMarker(existing)) return true
        if (incoming.balancePaise != null && existing.amountPaise == incoming.balancePaise && incoming.amountPaise != incoming.balancePaise) return true
        if ((sameUpi || (existing.needsReview == true && incoming.needsReview != true)) &&
            isDroppedDecimalAmount(existing.amountPaise, incoming.amountPaise)
        ) return true
        return existing.needsReview == true && incoming.needsReview != true && existing.amountPaise == incoming.amountPaise
    }

    fun dedupeTransactions(transactions: List<DedupeTx>): DedupeResult<DedupeTx> {
        val unique = mutableListOf<DedupeTx>()
        val pairedByCharge = mutableSetOf<Int>()
        var duplicatesRemoved = 0
        var repaired = 0
        for (incoming in transactions) {
            if (incoming.isDeleted == true) { unique.add(incoming); continue }
            var handled = false
            var i = 0
            while (i < unique.size && !handled) {
                val existing = unique[i]
                if (existing.isDeleted == true) { i++; continue }
                if (isParseArtifact(existing, incoming)) {
                    val resolvedCategory = if (incoming.category != null && incoming.category != "Other") incoming.category else (existing.category ?: incoming.category)
                    unique[i] = existing.copy(
                        amountPaise = incoming.amountPaise,
                        merchant = incoming.merchant,
                        category = resolvedCategory,
                        needsReview = incoming.needsReview ?: false,
                        upiRef = incoming.upiRef ?: existing.upiRef,
                        balancePaise = incoming.balancePaise ?: existing.balancePaise,
                        accountMask = incoming.accountMask ?: existing.accountMask,
                        bankName = incoming.bankName ?: existing.bankName,
                        paymentMethod = incoming.paymentMethod ?: existing.paymentMethod,
                        note = incoming.note ?: existing.note,
                        userEdited = (existing.userEdited == true || incoming.userEdited == true),
                    )
                    repaired += 1; handled = true; break
                }
                if (isParseArtifact(incoming, existing)) { duplicatesRemoved += 1; handled = true; break }
                if (isSameUpiTransaction(existing, incoming)) { duplicatesRemoved += 1; handled = true; break }
                if (!pairedByCharge.contains(i) && isSameCharge(existing, incoming)) {
                    pairedByCharge.add(i); duplicatesRemoved += 1; handled = true; break
                }
                i++
            }
            if (!handled) unique.add(incoming)
        }
        return DedupeResult(unique, duplicatesRemoved, repaired)
    }
}

class SubmissionDeduper(private val ttlMs: Long = 5000) {
    private val lastSeen = mutableMapOf<String, Long>()
    private fun pruneExpired(nowMs: Long) {
        val it = lastSeen.entries.iterator()
        while (it.hasNext()) { if (nowMs - it.next().value >= ttlMs) it.remove() }
    }
    fun shouldAllow(key: String, nowMs: Long): Boolean {
        pruneExpired(nowMs)
        val prev = lastSeen[key]
        if (prev != null && nowMs - prev < ttlMs) return false
        lastSeen[key] = nowMs
        return true
    }
    fun shouldAllow(key: String): Boolean = shouldAllow(key, System.currentTimeMillis())
    fun release(key: String) { lastSeen.remove(key) }
    fun size(): Int = lastSeen.size
}
