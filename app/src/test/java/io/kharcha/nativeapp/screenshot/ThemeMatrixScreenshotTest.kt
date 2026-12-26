package io.kharcha.nativeapp.screenshot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.kharcha.logic.CornerBadgeKind
import io.kharcha.nativeapp.theme.KharchaAccent
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.icons.AccountBadge
import io.kharcha.nativeapp.ui.icons.AccountKind
import io.kharcha.nativeapp.ui.icons.CornerBadge
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Full appearance matrix: every accent x dark/light x AMOLED (AMOLED is a dark-only
 * variant), so a color-role regression in any combination is visible as a diff.
 * Dynamic color is platform-owned (wallpaper-derived) and cannot be golden-tested.
 * Record: gradlew.bat recordRoborazziDebug --tests "*ThemeMatrixScreenshotTest*"
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ThemeMatrixScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test fun emerald_dark() = matrix("emerald-dark", KharchaAccent.Emerald, dark = true, amoled = false)
    @Test fun emerald_dark_amoled() = matrix("emerald-dark-amoled", KharchaAccent.Emerald, dark = true, amoled = true)
    @Test fun emerald_light() = matrix("emerald-light", KharchaAccent.Emerald, dark = false, amoled = false)

    @Test fun indigo_dark() = matrix("indigo-dark", KharchaAccent.Indigo, dark = true, amoled = false)
    @Test fun indigo_dark_amoled() = matrix("indigo-dark-amoled", KharchaAccent.Indigo, dark = true, amoled = true)
    @Test fun indigo_light() = matrix("indigo-light", KharchaAccent.Indigo, dark = false, amoled = false)

    @Test fun amber_dark() = matrix("amber-dark", KharchaAccent.Amber, dark = true, amoled = false)
    @Test fun amber_dark_amoled() = matrix("amber-dark-amoled", KharchaAccent.Amber, dark = true, amoled = true)
    @Test fun amber_light() = matrix("amber-light", KharchaAccent.Amber, dark = false, amoled = false)

    @Test fun rose_dark() = matrix("rose-dark", KharchaAccent.Rose, dark = true, amoled = false)
    @Test fun rose_dark_amoled() = matrix("rose-dark-amoled", KharchaAccent.Rose, dark = true, amoled = true)
    @Test fun rose_light() = matrix("rose-light", KharchaAccent.Rose, dark = false, amoled = false)

    private fun matrix(name: String, accent: KharchaAccent, dark: Boolean, amoled: Boolean) {
        composeRule.setContent {
            KharchaTheme(darkTheme = dark, accent = accent, amoled = amoled) {
                val extra = LocalKharchaExtraColors.current
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KharchaSectionHeader(title = "Today", count = 3)
                        KharchaCard {
                            MoneyText(paise = 129_900L)
                            Spacer(Modifier.height(12.dp))
                            MoneyText(paise = 5_000_000L, isIncome = true)
                            Spacer(Modifier.height(12.dp))
                            KharchaProgressBar(fraction = 0.62f)
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KharchaPill(
                                text = "Month",
                                selected = true,
                                selectable = true,
                                onClick = {},
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(percent = 50),
                            ) {
                                Text(
                                    text = "Primary",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                color = extra.accentTint,
                                shape = RoundedCornerShape(percent = 50),
                            ) {
                                Text(
                                    text = "Pulse",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CornerBadge(kind = CornerBadgeKind.CARD)
                            AccountBadge(kind = AccountKind.CARD, label = "Card", size = 32.dp)
                            AccountBadge(kind = AccountKind.LOAN, label = "Loan", size = 32.dp)
                        }
                    }
                }
            }
        }
        composeRule.onRoot().captureRoboImage("src/test/screenshots/matrix-$name.png")
    }
}
