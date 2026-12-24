package io.github.alexglezfelix.metalmind

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/** El color y el icono de un callout según su tipo, en las familias de Obsidian. Uno desconocido es una nota. */
enum class CalloutLook(
    val icon: ImageVector?,
    private val light: Color,
    private val dark: Color,
    /** Su color en un tema: el formato no tiene uno para callouts, y estos son los que más se les parecen. */
    val key: String,
) {
    Note(Icons.Filled.Edit, Color(0xFF1565C0), Color(0xFF82B1FF), "roles.accent"),
    Info(Icons.Filled.Info, Color(0xFF1565C0), Color(0xFF82B1FF), "roles.accent"),
    Tip(Icons.Filled.Star, Color(0xFF00796B), Color(0xFF64D8CB), "ui.board_color_5"),
    Abstract(Icons.AutoMirrored.Filled.List, Color(0xFF00796B), Color(0xFF64D8CB), "ui.board_color_5"),
    Success(Icons.Filled.CheckCircle, Color(0xFF2E7D32), Color(0xFF81C784), "ui.board_color_4"),
    Warning(Icons.Filled.Warning, Color(0xFFB25500), Color(0xFFFFB74D), "roles.warning"),
    Danger(Icons.Filled.Close, Color(0xFFC62828), Color(0xFFFF8A80), "roles.danger"),
    Example(Icons.AutoMirrored.Filled.List, Color(0xFF6A1B9A), Color(0xFFCE93D8), "ui.board_color_6"),
    Quote(null, Color(0xFF616161), Color(0xFFBDBDBD), "roles.text_muted"),
    ;

    fun color(onDark: Boolean) = if (onDark) dark else light

    companion object {
        /** [kind] en minúsculas, como lo da el parser. */
        fun of(kind: String): CalloutLook = when (kind) {
            "info", "todo", "question", "help", "faq" -> Info
            "tip", "hint", "important" -> Tip
            "abstract", "summary", "tldr" -> Abstract
            "success", "check", "done" -> Success
            "warning", "caution", "attention" -> Warning
            "danger", "error", "bug", "failure", "fail", "missing" -> Danger
            "example" -> Example
            "quote", "cite" -> Quote
            else -> Note
        }
    }
}

/** Cuánto se tiñe el fondo de un callout con su color. */
const val CALLOUT_TINT = 0.10f
