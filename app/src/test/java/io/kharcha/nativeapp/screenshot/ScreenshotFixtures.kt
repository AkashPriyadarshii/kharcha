package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.engine.StoredTransaction
import io.kharcha.nativeapp.theme.KharchaTheme
import java.util.Locale
import java.util.TimeZone

/**
 * Shared fixtures for JVM screenshot tests. Goldens live in
 * app/src/test/screenshots/ and are committed - a changed baseline needs a
 * written justification in the wave report.
 */
fun sampleTx(
    id: Long,
    paise: Long,
    merchant: String,
    category: String,
    income: Boolean = false,
    review: Boolean = false,
    bank: String = "HDFC",
    ts: Long = 1_766_000_000_000L,
) = StoredTransaction(
    id = id,
    amountPaise = paise,
    merchant = merchant,
    category = category,
    isIncome = income,
    upiRef = null,
    balancePaise = null,
    accountMask = "1234",
    bankName = bank,
    needsReview = review,
    paymentMethod = "UPI",
    note = null,
    sender = "HDFCBK",
    timestampMs = ts,
    contentHash = "hash-$id",
    isDeleted = false,
)

/** Renders [content] inside the Kharcha theme and records it as a golden PNG. */
fun ComposeContentTestRule.captureGolden(
    name: String,
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val previousTimeZone = TimeZone.getDefault()
    val previousLocale = Locale.getDefault()
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
    Locale.setDefault(Locale.forLanguageTag("en-IN"))
    try {
        setContent {
            KharchaTheme(darkTheme = dark) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    content()
                }
            }
        }
        onRoot().assertExists()
        onRoot().captureRoboImage("src/test/screenshots/$name.png")
    } finally {
        TimeZone.setDefault(previousTimeZone)
        Locale.setDefault(previousLocale)
    }
}
