package io.kharcha.nativeapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.kharcha.data.KharchaRepositoryImpl
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.FakeKharchaRepository
import io.kharcha.nativeapp.ui.KharchaAppShell

// Debug builds may use the fake preview repository (badged on-screen);
// release builds always use the real KharchaDb-backed implementation.
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val useFakePreview = BuildConfig.DEBUG
        val repository: KharchaRepository =
            if (useFakePreview) FakeKharchaRepository() else KharchaRepositoryImpl(applicationContext)
        setContent {
            KharchaTheme {
                KharchaAppShell(repository, isPreviewData = useFakePreview)
            }
        }
    }
}
