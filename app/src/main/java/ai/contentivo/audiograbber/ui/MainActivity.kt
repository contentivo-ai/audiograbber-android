package ai.contentivo.audiograbber.ui

import ai.contentivo.audiograbber.App
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The app's one visible screen host. It shows either the home screen or one recording. */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val app = application as App
        setContent {
            AudioGrabberTheme {
                AppRoot(app)
            }
        }
    }
}

@Composable
private fun AppRoot(app: App) {
    val recordings by app.store.recordings.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val open = recordings.firstOrNull { it.id == openId }
    if (open != null) {
        BackHandler { openId = null }
        TranscriptScreen(app = app, recording = open, onBack = { openId = null })
    } else {
        HomeScreen(
            app = app,
            recordings = recordings,
            onOpen = { openId = it },
            onSettings = { showSettings = true },
        )
    }
    if (showSettings) SettingsDialog(app = app, onDismiss = { showSettings = false })
}

val Orange = Color(0xFFFF7A1A)

private val Scheme = darkColorScheme(
    primary = Orange,
    onPrimary = Color(0xFF1B0D00),
    secondary = Orange,
    onSecondary = Color(0xFF1B0D00),
    background = Color(0xFF0F1115),
    onBackground = Color(0xFFE9EBEF),
    surface = Color(0xFF0F1115),
    onSurface = Color(0xFFE9EBEF),
    surfaceVariant = Color(0xFF232733),
    onSurfaceVariant = Color(0xFF9CA4B3),
    surfaceContainerLowest = Color(0xFF0B0D10),
    surfaceContainerLow = Color(0xFF14171D),
    surfaceContainer = Color(0xFF181B22),
    surfaceContainerHigh = Color(0xFF1E222B),
    surfaceContainerHighest = Color(0xFF262B36),
    outline = Color(0xFF3A4150),
    outlineVariant = Color(0xFF2A2F3B),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF2B0000),
)

/** Always dark, with the orange accent the Windows AudioGrabber uses. */
@Composable
fun AudioGrabberTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
