package io.kharcha.data

import io.kharcha.engine.mergeNotificationText
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationTextMergeTest {

    @Test
    fun joinsTitleAndTextWhenNoBigText() {
        assertEquals(
            "GPay · Paid ₹250 to Swiggy",
            mergeNotificationText(
                title = "GPay",
                text = "Paid ₹250 to Swiggy",
                bigText = "",
                ticker = "",
            ),
        )
    }

    @Test
    fun replacesTextWhenBigTextContainsText() {
        assertEquals(
            "PhonePe · Paid ₹499 to Zomato · Ref 123456789012",
            mergeNotificationText(
                title = "PhonePe",
                text = "Paid ₹499 to Zomato",
                bigText = "Paid ₹499 to Zomato · Ref 123456789012",
                ticker = "",
            ),
        )
    }

    @Test
    fun keepsBothWhenBigTextAddsDisjointDetail() {
        assertEquals(
            "Paytm · Debited ₹1200 · UPI Ref 998877665544",
            mergeNotificationText(
                title = "Paytm",
                text = "Debited ₹1200",
                bigText = "UPI Ref 998877665544",
                ticker = "",
            ),
        )
    }

    @Test
    fun deduplicatesCaseInsensitiveEqualBigText() {
        assertEquals(
            "HDFC · Paid Rs 50",
            mergeNotificationText(
                title = "HDFC",
                text = "Paid Rs 50",
                bigText = "paid rs 50",
                ticker = "",
            ),
        )
    }

    @Test
    fun fallsBackToTickerOnlyWhenTextAndBigTextEmpty() {
        assertEquals(
            "BHIM · Received ₹100",
            mergeNotificationText(
                title = "BHIM",
                text = "  ",
                bigText = "",
                ticker = "Received ₹100",
            ),
        )
        assertEquals(
            "BHIM · Paid ₹100",
            mergeNotificationText(
                title = "BHIM",
                text = "Paid ₹100",
                bigText = "",
                ticker = "Ignored ticker",
            ),
        )
    }

    @Test
    fun ignoresShorterBigTextAlreadyContainedInText() {
        assertEquals(
            "PhonePe · Paid ₹499 to Zomato · Ref 123456789012",
            mergeNotificationText(
                title = "PhonePe",
                text = "Paid ₹499 to Zomato · Ref 123456789012",
                bigText = "Paid ₹499 to Zomato",
                ticker = "",
            ),
        )
    }

    @Test
    fun returnsEmptyForBlankInputs() {
        assertEquals(
            "",
            mergeNotificationText(" ", "", "\n", "\t"),
        )
    }
}
