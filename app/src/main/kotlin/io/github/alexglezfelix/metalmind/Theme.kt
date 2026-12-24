package io.github.alexglezfelix.metalmind

import android.app.Activity
import android.view.View
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

private fun barIcons(window: Window, view: View, dark: Boolean) {
    val bars = WindowCompat.getInsetsController(window, view)
    bars.isAppearanceLightStatusBars = !dark
    bars.isAppearanceLightNavigationBars = !dark
}

/**
 * Dentro de una hoja (`ModalBottomSheet`), que tiene su propia ventana: Material
 * pone los iconos de las barras según el teléfono, y con un tema oscuro y el
 * teléfono en claro la hora no se vería.
 */
@Composable
fun SheetBars() {
    val view = LocalView.current
    val dark = LocalLook.current.dark
    SideEffect { (view.parent as? DialogWindowProvider)?.let { barIcons(it.window, view, dark) } }
}

/** Los colores y las letras de toda la app, según Ajustes y el archivo del vault (ver [Appearance]). */
@Composable
fun MetalmindTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val appearance = remember { Appearance.of(context) }
    val state by appearance.state.collectAsState()
    // Al volver a la app, lo editado en la laptop se ve sin hacer nada.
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
        barIcons(window, view, look.dark)
    }
    val letters = (state.fontSize.value ?: Appearance.FONT_SIZE) / Appearance.FONT_SIZE
    val typography = remember(letters) { Typography().times(letters) }
    val reading = Reading(
        size = look.textSize,
        lineHeight = state.lineHeight.value ?: look.lineHeight,
        padding = (state.padding.value ?: Appearance.PADDING).dp,
    )
    MaterialTheme(colorScheme = look.scheme, typography = typography) {
        val selection = look.selection?.let { TextSelectionColors(handleColor = look.scheme.primary, backgroundColor = it) }
            ?: LocalTextSelectionColors.current
        CompositionLocalProvider(
            LocalLook provides look,
            LocalReading provides reading,
            LocalTextSelectionColors provides selection,
            content = content,
        )
    }
}
