package com.yogeshpaliyal.halo.ui

import android.content.Context
import android.os.Build
import com.yogeshpaliyal.halo.data.Languages
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Languages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // English on first start, even on a phone in another language (switchable in settings).
        Languages.applyDefault(this)
        enableEdgeToEdge()
        setContent { HaloTheme { HomeScreen() } }
    }
}

private val HaloLavender = Color(0xFFB9A8FF)
private val HaloInk = Color(0xFF14121F)

@Composable
fun HaloTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = HaloLavender, onPrimary = HaloInk)
        else -> lightColorScheme(primary = Color(0xFF5B4BB7))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
