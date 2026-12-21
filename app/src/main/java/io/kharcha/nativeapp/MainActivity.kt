package io.kharcha.nativeapp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.KharchaRepositoryImpl
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.KharchaAccent
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.AppLockGate
import io.kharcha.nativeapp.ui.FakeKharchaRepository
import io.kharcha.nativeapp.ui.KharchaAppShell
import io.kharcha.nativeapp.ui.OnboardingGate
import io.kharcha.nativeapp.ui.SharedTextDelivery
import io.kharcha.nativeapp.ui.THEME_MODE_KEY
import io.kharcha.nativeapp.ui.ThemeVariantStore

private const val KEY_SHARE_TEXT = "share_intake_text"

// Debug builds may use the fake preview repository (badged on-screen);
// release builds always use the real KharchaDb-backed implementation.
class MainActivity : ComponentActivity() {
    // ACTION_SEND delivery for Compose; consumed (null) once the share-intake
    // screen is done. `sequence` makes an identical re-share a distinct event.
    private val shareDelivery = mutableStateOf<SharedTextDelivery?>(null)
    private var shareSequence = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            deliverShareIntent(intent)
        } else {
            // Activity recreation: the system replays the original intent, so
            // restore the pending delivery instead of replaying the share.
            savedInstanceState.getString(KEY_SHARE_TEXT)?.let {
                shareDelivery.value = SharedTextDelivery(it, ++shareSequence)
            }
        }
        val useFakePreview = BuildConfig.DEBUG
        val repository: KharchaRepository =
            if (useFakePreview) FakeKharchaRepository() else KharchaRepositoryImpl(applicationContext)
        val settingsStore = SettingsStore(applicationContext)
        val themeVariantStore = ThemeVariantStore(settingsStore)
        setContent {
            // Persisted theme choice (Profile toggle) via SettingsStore;
            // absent key follows the system. Initial null = system until first emission.
            val themeMode by settingsStore.stringFlow(THEME_MODE_KEY).collectAsStateWithLifecycle(initialValue = null)
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> systemDark
            }
            // Accent and AMOLED defaults match the no-preference look until
            // the first DataStore emission arrives.
            val accent by themeVariantStore.accentFlow()
                .collectAsStateWithLifecycle(initialValue = KharchaAccent.Emerald)
            val amoled by themeVariantStore.amoledFlow()
                .collectAsStateWithLifecycle(initialValue = false)
            KharchaTheme(darkTheme = darkTheme, accent = accent, amoled = amoled) {
                // App-lock gate sits above the shell (chrome included) and
                // owns the device-credential activity result. It no-ops while
                // the lock preference is off.
                AppLockGate(settingsStore = settingsStore) {
                    OnboardingGate(settingsStore = settingsStore) {
                        KharchaAppShell(
                            repository,
                            settingsStore = settingsStore,
                            isPreviewData = repository is FakeKharchaRepository,
                            shareDelivery = shareDelivery.value,
                            onShareConsumed = {
                                shareDelivery.value = null
                                // Drop the share intent so a task relaunch cannot
                                // replay an already-finished share.
                                setIntent(Intent(Intent.ACTION_MAIN))
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shareDelivery.value?.let { outState.putString(KEY_SHARE_TEXT, it.text) }
    }

    // The manifest's singleTask launch mode routes a share while the app is
    // open here instead of stacking a second MainActivity.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliverShareIntent(intent)
    }

    private fun deliverShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return
        shareDelivery.value = SharedTextDelivery(text, ++shareSequence)
    }
}
