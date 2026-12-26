package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TxDedupeTest {
    private fun makeTx(
        id: Int? = 1, amountPaise: Long = 34000, merchant: String = "Zomato", category: String? = "Food",
        isIncome: Boolean = false, upiRef: String? = "623829102812", balancePaise: Long? = 1240000L,
        accountMask: String? = "1234", bankName: String? = "HDFC", needsReview: Boolean? = false,
        paymentMethod: String? = "UPI", note: String? = null, sender: String = "AD-HDFCBK-S",
        timestampMs: Long = BASE, contentHash: String? = "hash-1", isDeleted: Boolean? = false, userEdited: Boolean? = null,
    ) = DedupeTx(id, amountPaise, merchant, category, isIncome, upiRef, balancePaise, accountMask, bankName, needsReview, paymentMethod, note, sender, timestampMs, contentHash, isDeleted, userEdited)

    @Test fun sameUpi() {
        val a = makeTx(sender = "AD-HDFCBK-S", accountMask = "1234", timestampMs = BASE)
        val b = makeTx(id = 2, sender = "com.phonepe.app", accountMask = null, timestampMs = BASE + 2 * HOUR)
        assertTrue(TxDedupe.isSameUpiTransaction(a, b))
        val c = makeTx(id = 3, accountMask = "XX1234", timestampMs = BASE + 24 * HOUR)
        assertTrue(TxDedupe.isSameUpiTransaction(a, c))
    }

    @Test fun sameUpiRejects() {
        val a = makeTx()
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(upiRef = null)))
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(upiRef = "123456")))
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(upiRef = "623829102813")))
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(timestampMs = BASE + 24 * HOUR + 1)))
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(amountPaise = 34100)))
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(isIncome = true)))
        assertFalse(TxDedupe.isSameUpiTransaction(a, makeTx(accountMask = "5678")))
    }

    @Test fun sameCharge() {
        val sms = makeTx(upiRef = null, sender = "AD-HDFCBK-S", bankName = "HDFC Bank", merchant = "Zomato Pvt Ltd", amountPaise = 45000, timestampMs = BASE)
        val notif = makeTx(id = 2, upiRef = null, sender = "com.google.android.apps.nbu.paisa.user", bankName = "hdfc", merchant = "ZOMATO", amountPaise = 45000, timestampMs = BASE + 5 * MINUTE)
        assertTrue(TxDedupe.isSameCharge(sms, notif)); assertTrue(TxDedupe.isSameCharge(notif, sms))
    }

    @Test fun sameChargeRejects() {
        val sms1 = makeTx(upiRef = null, sender = "AD-HDFCBK-S", bankName = "HDFC", merchant = "Starbucks")
        assertFalse(TxDedupe.isSameCharge(sms1, makeTx(id = 2, upiRef = null, sender = "VM-HDFCBK-T", bankName = "HDFC", merchant = "Starbucks", timestampMs = BASE + 2 * MINUTE)))
        assertFalse(TxDedupe.isSameCharge(sms1, makeTx(id = 3, upiRef = null, sender = "com.phonepe.app", bankName = "HDFC", merchant = "Starbucks", timestampMs = BASE + 11 * MINUTE)))
        assertFalse(TxDedupe.isSameCharge(sms1, makeTx(id = 4, upiRef = null, sender = "com.phonepe.app", bankName = "ICICI", merchant = "Starbucks", timestampMs = BASE + MINUTE)))
        assertFalse(TxDedupe.isSameCharge(sms1, makeTx(id = 5, upiRef = null, sender = "com.phonepe.app", bankName = "HDFC", merchant = "Blue Tokai", timestampMs = BASE + MINUTE)))
        assertFalse(TxDedupe.isSameCharge(sms1, makeTx(id = 6, upiRef = null, sender = "com.phonepe.app", bankName = "HDFC", merchant = "Starbucks", amountPaise = 25000, timestampMs = BASE + MINUTE)))
        // masks + distinct refs
        val sms = makeTx(id = 50, upiRef = null, sender = "AD-HDFCBK-S", bankName = "HDFC", merchant = "Zomato", accountMask = "1234", timestampMs = BASE)
        assertFalse(TxDedupe.isSameCharge(sms, makeTx(id = 51, upiRef = null, sender = "com.phonepe.app", bankName = "HDFC", merchant = "Zomato", accountMask = "5678", timestampMs = BASE + MINUTE)))
        val s52 = makeTx(id = 52, upiRef = "111122223333", sender = "AD-HDFCBK-S", bankName = "HDFC", merchant = "Zomato", accountMask = "1234", timestampMs = BASE)
        assertFalse(TxDedupe.isSameCharge(s52, makeTx(id = 53, upiRef = "444455556666", sender = "com.phonepe.app", bankName = "HDFC", merchant = "Zomato", accountMask = "1234", timestampMs = BASE + MINUTE)))
    }

    @Test fun parseArtifact() {
        val avl = makeTx(id = 10, amountPaise = 5000000, merchant = "Avl Limit Rs 50000", needsReview = true, upiRef = "623829102812")
        val clean = makeTx(id = 11, amountPaise = 34000, merchant = "Zomato", balancePaise = 5000000, needsReview = false, upiRef = "623829102812")
        assertTrue(TxDedupe.isParseArtifact(avl, clean))
        assertFalse(TxDedupe.isParseArtifact(avl.copy(userEdited = true), clean))
        val dropped = makeTx(id = 12, amountPaise = 3405000, merchant = "Swiggy", upiRef = "529018471234")
        val accurate = makeTx(id = 13, amountPaise = 34050, merchant = "Swiggy", upiRef = "529018471234")
        assertTrue(TxDedupe.isParseArtifact(dropped, accurate))
        assertFalse(TxDedupe.isParseArtifact(accurate, dropped))
        val truncated = makeTx(id = 14, amountPaise = 34000, merchant = "Swiggy", upiRef = "529018471234")
        assertTrue(TxDedupe.isParseArtifact(truncated, accurate))
        // empty normalized incoming
        assertFalse(TxDedupe.isParseArtifact(makeTx(id = 40, merchant = "Avl Limit Rs 500", upiRef = "123456789012"), makeTx(id = 41, merchant = "Pvt Ltd", upiRef = "123456789012")))
        // distinct refs block
        assertFalse(TxDedupe.isParseArtifact(makeTx(id = 60, upiRef = "111122223333", amountPaise = 3405000, merchant = "Swiggy", bankName = "HDFC", sender = "AD-HDFCBK-S", timestampMs = BASE), makeTx(id = 61, upiRef = "444455556666", amountPaise = 34050, merchant = "Swiggy", bankName = "HDFC", sender = "com.phonepe.app", timestampMs = BASE + MINUTE)))
        // mask incompatible sameUpi
        assertFalse(TxDedupe.isParseArtifact(makeTx(id = 80, upiRef = "123456789012", accountMask = "1111", amountPaise = 3405000, merchant = "Swiggy", timestampMs = BASE), makeTx(id = 81, upiRef = "123456789012", accountMask = "2222", amountPaise = 34050, merchant = "Swiggy", timestampMs = BASE + MINUTE)))
        // null-upi 10x without needsReview
        assertFalse(TxDedupe.isParseArtifact(makeTx(id = 82, upiRef = null, amountPaise = 500000, merchant = "Swiggy", bankName = "HDFC", sender = "AD-HDFCBK-S", needsReview = false, timestampMs = BASE), makeTx(id = 83, upiRef = null, amountPaise = 50000, merchant = "Swiggy", bankName = "HDFC", sender = "AD-HDFCBK-S", needsReview = false, timestampMs = BASE + MINUTE)))
    }

    @Test fun dedupeMain() {
        val txs = listOf(
            makeTx(id = 1, upiRef = "111122223333", amountPaise = 50000, merchant = "Swiggy", sender = "AD-HDFCBK-S", timestampMs = BASE),
            makeTx(id = 2, upiRef = "111122223333", amountPaise = 50000, merchant = "SWIGGY", sender = "com.phonepe.app", accountMask = null, timestampMs = BASE + 30_000),
            makeTx(id = 3, upiRef = null, amountPaise = 25000, merchant = "Uber India", bankName = "ICICI Bank", sender = "VM-ICICIB-T", timestampMs = BASE + MINUTE),
            makeTx(id = 4, upiRef = null, amountPaise = 25000, merchant = "Uber", bankName = "ICICI", sender = "com.google.android.apps.nbu.paisa.user", timestampMs = BASE + 3 * MINUTE),
            makeTx(id = 5, upiRef = "999988887777", amountPaise = 3405000, merchant = "Zomato", sender = "AD-HDFCBK-S", timestampMs = BASE + 5 * MINUTE),
            makeTx(id = 6, upiRef = "999988887777", amountPaise = 34050, merchant = "Zomato", sender = "com.phonepe.app", timestampMs = BASE + 5 * MINUTE + 5000),
            makeTx(id = 7, upiRef = null, amountPaise = 25000, merchant = "Uber India", bankName = "ICICI Bank", sender = "VM-ICICIB-T", timestampMs = BASE + 4 * MINUTE),
        )
        val r = TxDedupe.dedupeTransactions(txs)
        assertEquals(2, r.duplicatesRemoved); assertEquals(1, r.repaired); assertEquals(4, r.unique.size)
        val repairedTx = r.unique.find { it.id == 5 }; assertNotNull(repairedTx); assertEquals(34050L, repairedTx!!.amountPaise)
    }

    @Test fun dedupeSymmetric() {
        val cleanFirst = makeTx(id = 20, upiRef = "777766665555", amountPaise = 34050, merchant = "Swiggy", sender = "com.phonepe.app", timestampMs = BASE)
        val artifactLater = makeTx(id = 21, upiRef = "777766665555", amountPaise = 3405000, merchant = "Swiggy", sender = "AD-HDFCBK-S", timestampMs = BASE + 10_000)
        val r = TxDedupe.dedupeTransactions(listOf(cleanFirst, artifactLater))
        assertEquals(1, r.unique.size); assertEquals(20, r.unique[0].id); assertEquals(34050L, r.unique[0].amountPaise); assertEquals(1, r.duplicatesRemoved)
    }

    @Test fun dedupePreservesMetadata() {
        val artifact = makeTx(id = 30, upiRef = "888877776666", amountPaise = 5000000, merchant = "Avl Limit Rs 50000", category = "Food", accountMask = "1234", bankName = "HDFC", paymentMethod = "UPI", note = "original note", sender = "AD-HDFCBK-S", timestampMs = BASE, contentHash = "orig-hash")
        val cleaner = makeTx(id = 31, upiRef = "888877776666", amountPaise = 34000, merchant = "Zomato", category = "Other", accountMask = null, bankName = null, paymentMethod = null, balancePaise = 5000000, note = null, sender = "com.phonepe.app", timestampMs = BASE + 60_000, contentHash = "new-hash")
        val r = TxDedupe.dedupeTransactions(listOf(artifact, cleaner))
        assertEquals(1, r.repaired); assertEquals(1, r.unique.size)
        val rep = r.unique[0]
        assertEquals(30, rep.id); assertEquals(34000L, rep.amountPaise); assertEquals("Zomato", rep.merchant)
        assertEquals("Food", rep.category); assertEquals("1234", rep.accountMask); assertEquals("HDFC", rep.bankName)
        assertEquals("UPI", rep.paymentMethod); assertEquals("original note", rep.note); assertEquals(BASE, rep.timestampMs); assertEquals("orig-hash", rep.contentHash)
    }

    @Test fun dedupePairingAndEdited() {
        val notif = makeTx(id = 70, upiRef = null, amountPaise = 25000, merchant = "Zomato", bankName = "HDFC", sender = "com.phonepe.app", timestampMs = BASE)
        val sms1 = makeTx(id = 71, upiRef = null, amountPaise = 25000, merchant = "Zomato", bankName = "HDFC", sender = "AD-HDFCBK-S", timestampMs = BASE + MINUTE)
        val sms2 = makeTx(id = 72, upiRef = null, amountPaise = 25000, merchant = "Zomato", bankName = "HDFC", sender = "AD-HDFCBK-S", timestampMs = BASE + 2 * MINUTE)
        val paired = TxDedupe.dedupeTransactions(listOf(notif, sms1, sms2))
        assertEquals(2, paired.unique.size); assertEquals(1, paired.duplicatesRemoved)
        val artifact = makeTx(id = 73, upiRef = "777788889999", amountPaise = 5000000, merchant = "Avl Limit Rs 50000", needsReview = true, timestampMs = BASE)
        val editedClean = makeTx(id = 74, upiRef = "777788889999", amountPaise = 50000, merchant = "Uber", needsReview = false, userEdited = true, timestampMs = BASE + MINUTE)
        val merged = TxDedupe.dedupeTransactions(listOf(artifact, editedClean))
        assertEquals(1, merged.repaired); assertEquals(true, merged.unique[0].userEdited)
    }

    @Test fun userEditedNeverRepaired() {
        val edited = makeTx(id = 90, amountPaise = 99900, userEdited = true, needsReview = false, contentHash = "orig-hash")
        val rescan = makeTx(id = 91, amountPaise = 34000, needsReview = true, contentHash = "orig-hash", timestampMs = BASE + 5 * MINUTE)
        assertFalse(TxDedupe.isParseArtifact(edited, rescan))
        val (unique) = TxDedupe.dedupeTransactions(listOf(edited, rescan))
        val kept = unique.find { it.id == 90 }; assertNotNull(kept); assertEquals(99900L, kept!!.amountPaise); assertEquals("orig-hash", kept.contentHash)
    }

    companion object { const val BASE = 1_700_000_000_000L; const val MINUTE = 60_000L; const val HOUR = 3_600_000L }
}
