package io.kharcha.nativeapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

// Scaffold placeholder (M1 seam spike): replaced by the Compose shell in M4 (PORT_PLAN.md).
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                KharchaNativeRoot()
            }
        }
    }
}

@Composable
fun KharchaNativeRoot() {
    Text(text = "kharcha-native scaffold")
}
