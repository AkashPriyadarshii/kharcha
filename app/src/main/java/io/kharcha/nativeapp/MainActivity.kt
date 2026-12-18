package io.kharcha.nativeapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.kharcha.nativeapp.theme.KharchaTheme
import io.kharcha.nativeapp.ui.FakeKharchaRepository
import io.kharcha.nativeapp.ui.KharchaAppShell

// M4 UI shell slice: theme + tab shell fed by the fake preview repository.
// Integration replaces FakeKharchaRepository with the data-module impl.
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            KharchaTheme {
                KharchaAppShell(FakeKharchaRepository())
            }
        }
    }
}
