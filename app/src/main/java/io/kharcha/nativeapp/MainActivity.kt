package io.kharcha.nativeapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.KharchaRepositoryImpl
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.FakeKharchaRepository
import io.kharcha.nativeapp.ui.KharchaAppShell
import io.kharcha.nativeapp.ui.THEME_MODE_KEY

// Debug builds may use the fake preview repository (badged on-screen);
// release builds always use the real KharchaDb-backed implementation.
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val useFakePreview = BuildConfig.DEBUG
        val repository: KharchaRepository =
            if (useFakePreview) FakeKharchaRepository() else KharchaRepositoryImpl(applicationContext)
        val settingsStore = SettingsStore(applicationContext)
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
            KharchaTheme(darkTheme = darkTheme) {
                KharchaAppShell(repository, settingsStore = settingsStore, isPreviewData = repository is FakeKharchaRepository)
            }
        }
    }
}
