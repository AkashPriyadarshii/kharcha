package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of ~/kharcha/src/utils/smsTeach.test.mjs (4 tests, 1:1) plus
 * characterization cases whose expected strings were recorded from the JS
 * oracle with node (never invented).
 */
class SmsTeachTest {
    // ---- Ported 1:1 from smsTeach.test.mjs ----

    @Test fun masks4PlusDigitAccountNumbersCardMasksUpiRefsAndOtps() {
        val raw =
            "Rs. 1,250.00 debited from A/c XX1234 via HDFC Card ending 9876 on 07-12-2026. UPI Ref No 623829102812. OTP is 482910."
        val redacted = SmsTeach.redactSensitiveSms(raw)

        assertFalse("account digits should be masked", redacted.contains("1234"))
        assertFalse("card digits should be masked", redacted.contains("9876"))
        assertFalse("UPI ref should be masked", redacted.contains("623829102812"))
        assertFalse("OTP should be masked", redacted.contains("482910"))
        assertTrue("transaction amount should remain readable", redacted.contains("1,250.00"))
        assertTrue("date should remain readable", redacted.contains("07-12-2026"))
    }

    @Test fun masksStandalone4PlusDigitAccountNumbersAndXxxxCardMasks() {
        val raw = "Spent INR 4500 on Card XXXX5512 at Zomato. Acct 9988776655. Ref: 449012349876"
        val redacted = SmsTeach.redactSensitiveSms(raw)

        assertFalse(redacted.contains("5512"))
        assertFalse(redacted.contains("9988776655"))
        assertFalse(redacted.contains("449012349876"))
        assertTrue(redacted.contains("INR 4500"))
        assertTrue(redacted.contains("Zomato"))
    }

    @Test fun handlesEmptyOrWhitespaceOnlyInputSafely() {
        assertEquals("", SmsTeach.redactSensitiveSms("   "))
        assertEquals("", SmsTeach.redactSensitiveSms(""))
    }

    @Test fun masksUpiVpasAsteriskCardMaskAvlBalCreditLimitHyphenatedRefsAndAcX123() {
        val raw =
            "Rs. 500.00 debited from Ac X123 to 9876543210@ybl via ****1234. Txn ID: TXN-9876-5432. Avl Bal Rs. 45,230.50. Credit Limit: INR 1,50,000."
        val redacted = SmsTeach.redactSensitiveSms(raw)

        assertFalse("UPI VPA should be masked", redacted.contains("9876543210@ybl"))
        assertFalse("asterisk card mask should be masked", redacted.contains("****1234"))
        assertFalse("card digits after **** should be masked", redacted.contains("1234"))
        assertFalse("hyphenated ref ID should be masked", redacted.contains("TXN-9876-5432"))
        assertFalse("Avl Bal amount should be masked", redacted.contains("45,230.50"))
        assertFalse("Credit Limit amount should be masked", redacted.contains("1,50,000"))
        assertFalse("Ac X123 should be masked", redacted.contains("X123"))
        assertTrue("transaction amount should remain readable", redacted.contains("Rs. 500.00"))
    }

    // ---- Characterization: expected values recorded from the JS oracle ----

    @Test fun exactOutputsForPortedJsFixtures() {
        assertEquals(
            "Rs. 1,250.00 debited from A/c [CARD] via HDFC Card ending [CARD] on 07-12-2026. UPI Ref No [UPI_REF]. OTP is[OTP].",
            SmsTeach.redactSensitiveSms(
                "Rs. 1,250.00 debited from A/c XX1234 via HDFC Card ending 9876 on 07-12-2026. UPI Ref No 623829102812. OTP is 482910.",
            ),
        )
        assertEquals(
            "Spent INR 4500 on Card [CARD] at Zomato. Acct [ACCOUNT]. Ref:[UPI_REF]",
            SmsTeach.redactSensitiveSms(
                "Spent INR 4500 on Card XXXX5512 at Zomato. Acct 9988776655. Ref: 449012349876",
            ),
        )
        assertEquals(
            "Rs. 500.00 debited from Ac [ACCOUNT] to [VPA] via [CARD]. Txn ID:[UPI_REF]. Avl Bal [BALANCE]. Credit Limit:[BALANCE].",
            SmsTeach.redactSensitiveSms(
                "Rs. 500.00 debited from Ac X123 to 9876543210@ybl via ****1234. Txn ID: TXN-9876-5432. Avl Bal Rs. 45,230.50. Credit Limit: INR 1,50,000.",
            ),
        )
    }

    @Test fun otpKeywordVariants() {
        assertEquals("OTP [OTP]", SmsTeach.redactSensitiveSms("OTP 482910"))
        assertEquals("OTP:[OTP]", SmsTeach.redactSensitiveSms("OTP: 482910"))
        assertEquals("OTP-[OTP]", SmsTeach.redactSensitiveSms("OTP-482910"))
        assertEquals("otp is[OTP]", SmsTeach.redactSensitiveSms("otp is 482910"))
        assertEquals("One-Time Password is[OTP]", SmsTeach.redactSensitiveSms("One-Time Password is 1234"))
        assertEquals("Verification code:[OTP]", SmsTeach.redactSensitiveSms("Verification code: 12345678"))
        assertEquals("Passcode [OTP]", SmsTeach.redactSensitiveSms("Passcode 1234"))
        // 3 digits: no OTP match and too short for the final pass.
        assertEquals("OTP is 123", SmsTeach.redactSensitiveSms("OTP is 123"))
        // 9 digits: \d{4,8}\b cannot match, so the final pass redacts it.
        assertEquals("OTP is [REDACTED]", SmsTeach.redactSensitiveSms("OTP is 123456789"))
        // No word boundary before "otp" inside "myotp".
        assertEquals("myotp is [REDACTED]", SmsTeach.redactSensitiveSms("myotp is 1234"))
        assertEquals("OTP is[OTP] and [REDACTED]", SmsTeach.redactSensitiveSms("OTP is 1234 and 5678"))
    }

    @Test fun upiVpaMasking() {
        assertEquals("paid to [VPA]", SmsTeach.redactSensitiveSms("paid to zomato@okaxis"))
        assertEquals("paid to [VPA]", SmsTeach.redactSensitiveSms("paid to User.Name+tag@OKAXIS"))
        assertEquals("mail [VPA] here", SmsTeach.redactSensitiveSms("mail a@b here"))
        assertEquals("[VPA]", SmsTeach.redactSensitiveSms("9876543210@ybl"))
        // VPA runs before the UPI-ref rule, so the ref token is gone by then.
        assertEquals("UPI Ref No [VPA]", SmsTeach.redactSensitiveSms("UPI Ref No user@okaxis"))
    }

    @Test fun upiRefMasking() {
        assertEquals("UTR:[UPI_REF]", SmsTeach.redactSensitiveSms("UTR: 1234567890"))
        assertEquals("RRN [UPI_REF]", SmsTeach.redactSensitiveSms("RRN 123456789012"))
        assertEquals("Ref No.[UPI_REF]", SmsTeach.redactSensitiveSms("Ref No. ABC-123-XYZ"))
        // 4-char token is below the 6-char minimum for a ref: final pass wins.
        assertEquals("Ref [REDACTED]", SmsTeach.redactSensitiveSms("Ref 1234"))
        // Trailing hyphen cannot be the token's last char: it is left behind.
        assertEquals("Ref: ABCD-", SmsTeach.redactSensitiveSms("Ref: ABCD-"))
        assertEquals("Txn ID [UPI_REF]", SmsTeach.redactSensitiveSms("Txn ID TXN-9876-5432"))
        assertEquals("UPI/[UPI_REF]", SmsTeach.redactSensitiveSms("UPI/ABC123456"))
    }

    @Test fun cardMasking() {
        assertEquals("Card ending [CARD]", SmsTeach.redactSensitiveSms("Card ending 9876"))
        assertEquals("Card No. [CARD]", SmsTeach.redactSensitiveSms("Card No. 1234"))
        // 6 digits: \d{3,4}\b cannot end on a boundary, so the final pass wins.
        assertEquals("Card number [REDACTED]", SmsTeach.redactSensitiveSms("Card number 123456"))
        assertEquals("Card [CARD]", SmsTeach.redactSensitiveSms("Card XXXX5512"))
        assertEquals("[CARD]", SmsTeach.redactSensitiveSms("****1234"))
        assertEquals("[CARD]", SmsTeach.redactSensitiveSms("** - 1234"))
        // The XXXX rule requires exactly 4 trailing digits.
        assertEquals("****123", SmsTeach.redactSensitiveSms("****123"))
    }

    @Test fun accountMasking() {
        assertEquals("A/c [ACCOUNT]", SmsTeach.redactSensitiveSms("A/c 123456789012"))
        assertEquals("Ac [ACCOUNT]", SmsTeach.redactSensitiveSms("Ac X123"))
        assertEquals("Acct [ACCOUNT]", SmsTeach.redactSensitiveSms("Acct 9988776655"))
        assertEquals("Account No. [ACCOUNT]", SmsTeach.redactSensitiveSms("Account No. 1234"))
        assertEquals("ac is[ACCOUNT]", SmsTeach.redactSensitiveSms("ac is 1234"))
        // 3 digits is below the 4-digit minimum.
        assertEquals("Ac 123", SmsTeach.redactSensitiveSms("Ac 123"))
    }

    @Test fun balanceMasking() {
        assertEquals("Avl Bal [BALANCE]", SmsTeach.redactSensitiveSms("Avl Bal Rs. 45,230.50"))
        assertEquals("Available Balance:[BALANCE]", SmsTeach.redactSensitiveSms("Available Balance: 1000"))
        assertEquals("Avl Limit [BALANCE]", SmsTeach.redactSensitiveSms("Avl Limit 5000.00"))
        assertEquals("Credit Limit:[BALANCE]", SmsTeach.redactSensitiveSms("Credit Limit: INR 1,50,000"))
        assertEquals("Available limit is[BALANCE]", SmsTeach.redactSensitiveSms("Available limit is 12,345.67"))
    }

    @Test fun finalPassPreservesAmountsAndDates() {
        assertEquals("Rs. 1,250.00 spent", SmsTeach.redactSensitiveSms("Rs. 1,250.00 spent"))
        assertEquals("INR 4500 spent", SmsTeach.redactSensitiveSms("INR 4500 spent"))
        assertEquals("₹1,23,456.78 spent", SmsTeach.redactSensitiveSms("₹1,23,456.78 spent"))
        assertEquals("on 07-12-2026", SmsTeach.redactSensitiveSms("on 07-12-2026"))
        assertEquals("on 2026-12-07", SmsTeach.redactSensitiveSms("on 2026-12-07"))
        assertEquals("on 7/12/26", SmsTeach.redactSensitiveSms("on 7/12/26"))
        assertEquals("on 1/2/3", SmsTeach.redactSensitiveSms("on 1/2/3"))
        assertEquals("number [REDACTED]", SmsTeach.redactSensitiveSms("number 1234"))
        assertEquals("number [REDACTED]", SmsTeach.redactSensitiveSms("number 12345"))
        assertEquals("number 123", SmsTeach.redactSensitiveSms("number 123"))
        assertEquals("Rs. 500 paid ref [UPI_REF]", SmsTeach.redactSensitiveSms("Rs. 500 paid ref 987654"))
    }

    @Test fun ruleOrderingAcrossPasses() {
        // The XXXX card rule (step 4) runs before the A/c rule (step 5).
        assertEquals("A/c [CARD]", SmsTeach.redactSensitiveSms("A/c XX1234"))
        assertEquals("OTP is[OTP] Ref:[UPI_REF]", SmsTeach.redactSensitiveSms("OTP is 123456 Ref: 123456789012"))
    }

    @Test fun jsWhitespaceSemantics() {
        // trim() removes NBSP / FEFF / U+2028 / U+2029 like JS, not just ASCII.
        assertEquals("OTP [OTP]", SmsTeach.redactSensitiveSms("\u00A0  OTP 1234 \u00A0"))
        assertEquals("hello", SmsTeach.redactSensitiveSms("\uFEFF hello \uFEFF"))
        assertEquals("hi", SmsTeach.redactSensitiveSms("\u2028 hi \u2029"))
        // Regex \s also matches NBSP between keyword and digits.
        assertEquals("OTP\u00A0is[OTP]", SmsTeach.redactSensitiveSms("OTP\u00A0is\u00A0482910"))
        assertEquals("Ref\u00A0No [UPI_REF]", SmsTeach.redactSensitiveSms("Ref\u00A0No\u00A0623829102812"))
    }
}
