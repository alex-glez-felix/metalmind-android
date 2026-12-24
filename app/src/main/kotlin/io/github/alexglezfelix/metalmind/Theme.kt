package io.github.alexglezfelix.metalmind

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** Los colores de toda la app: los del teléfono, o los del tema elegido en Ajustes. */
@Composable
fun MetalmindTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val appearance = remember { Appearance.of(context) }
    val state by appearance.state.collectAsState()
    // Al volver a la app, un tema editado en la laptop se ve sin hacer nada.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    LaunchedEffect(resumes) { if (resumes > 0) appearance.refresh() }

    val dark = isSystemInDarkTheme()
    val theme = if (dark) state.dark else state.light
    val configuration = LocalConfiguration.current
    val look = remember(theme, dark, configuration) { theme?.let(Look::of) ?: Look.phone(context, dark) }

    // Los iconos de la barra de estado van con el tema, no con el teléfono.
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        val bars = WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = !look.dark
        bars.isAppearanceLightNavigationBars = !look.dark
    }
    MaterialTheme(colorScheme = look.scheme) {
        val selection = look.selection?.let { TextSelectionColors(handleColor = look.scheme.primary, backgroundColor = it) }
            ?: LocalTextSelectionColors.current
        CompositionLocalProvider(LocalLook provides look, LocalTextSelectionColors provides selection, content = content)
    }
}
