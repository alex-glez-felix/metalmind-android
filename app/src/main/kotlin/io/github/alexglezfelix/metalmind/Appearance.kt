package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import io.github.alexglezfelix.metalmind.core.ConfigProblem
import io.github.alexglezfelix.metalmind.core.Theme
import io.github.alexglezfelix.metalmind.core.ThemeChoice
import io.github.alexglezfelix.metalmind.core.Themes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Un tema de los que se pueden elegir. Sin [theme], no carga, y [problems] dice por qué. */
class ThemeOption(val name: String, val fromVault: Boolean, val theme: Theme?, val problems: List<ConfigProblem>)

/**
 * Cómo se ve la app, para todas sus pantallas. Lo elegido se guarda en la app;
 * el vault solo se lee. El tema resuelto también se guarda, para abrir con él
 * sin esperar al vault.
 */
class Appearance private constructor(context: Context) {
    /** [light] y [dark] son el tema con el teléfono en claro y en oscuro; `null`, los colores del teléfono. */
    @Immutable
    data class State(
        val choice: ThemeChoice,
        val light: Theme?,
        val dark: Theme?,
        val problems: List<ConfigProblem> = emptyList(),
    )

    private val resolver = context.contentResolver
    private val settings = VaultSettings(context)
    private val prefs = context.getSharedPreferences("apariencia", Context.MODE_PRIVATE)
    private val reading = Mutex()

    /** Lo último leído del vault, y de cuál. */
    private var files: ThemeFiles? = null
    private var tree: Uri? = null
    private var themes = Themes()

    private val current = MutableStateFlow(
        State(
            choice = ThemeChoice.decode(prefs.getString(KEY_CHOICE, null)) ?: ThemeChoice.DEFAULT,
            light = kept(KEY_LIGHT),
            dark = kept(KEY_DARK),
        ),
    )
    val state: StateFlow<State> = current.asStateFlow()

    suspend fun choose(choice: ThemeChoice) = withContext(Dispatchers.IO) {
        reading.withLock { apply(choice) }
    }

    /** Relee los temas del vault si cambiaron. Si no se puede leer, todo queda como estaba. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        reading.withLock {
            if (readVault()) apply(current.value.choice)
        }
    }

    /** Todos los temas, cargados para enseñarlos, y los archivos que no lo son. */
    suspend fun options(): Pair<List<ThemeOption>, List<ConfigProblem>> = withContext(Dispatchers.IO) {
        reading.withLock {
            readVault()
            val options = themes.names.map { name ->
                val loaded = themes.load(name)
                ThemeOption(name, themes.isUser(name), loaded.theme, loaded.problems)
            }
            options to files?.problems.orEmpty()
        }
    }

    private var announced: ConfigProblem? = null

    /** Si [problem] todavía no se ha avisado desde que se abrió la app. */
    fun announce(problem: ConfigProblem): Boolean = (problem != announced).also { announced = problem }

    /** Si [themes] está al día. */
    private fun readVault(): Boolean {
        val vault = settings.folder ?: return false
        val now = try {
            ThemeFiles.read(resolver, vault, files.takeIf { tree == vault })
        } catch (_: IOException) {
            return false
        } catch (_: RuntimeException) {
            // SecurityException, o lo que relance el proveedor.
            return false
        }
        if (now !== files) themes = Themes(now.themes)
        files = now
        tree = vault
        return true
    }

    private fun apply(choice: ThemeChoice) {
        val problems = LinkedHashSet<ConfigProblem>()
        fun theme(dark: Boolean): Theme? {
            val name = choice.name(dark)
            if (name == ThemeChoice.PHONE) return null
            // Uno que siempre se ve igual cae en el del escritorio, el oscuro.
            val factory = if (choice is ThemeChoice.BySystem && !dark) Themes.LIGHT else Themes.DARK
            return themes.loadOr(name, factory).also { problems += it.problems }.theme
        }
        val next = State(choice, light = theme(dark = false), dark = theme(dark = true), problems.toList())
        if (next == current.value) return
        current.value = next
        prefs.edit()
            .putString(KEY_CHOICE, choice.encode())
            .putString(KEY_LIGHT, next.light?.encode())
            .putString(KEY_DARK, next.dark?.encode())
            .apply()
    }

    /** El tema guardado. Uno de otra versión de la app, al que le falte algo, se vuelve a leer del vault. */
    private fun kept(key: String): Theme? =
        prefs.getString(key, null)?.let(Theme::decode)?.takeIf { runCatching { Look.of(it) }.isSuccess }

    companion object {
        private const val KEY_CHOICE = "tema"
        private const val KEY_LIGHT = "en_claro"
        private const val KEY_DARK = "en_oscuro"

        @Volatile
        private var shared: Appearance? = null

        fun of(context: Context): Appearance = shared ?: synchronized(this) {
            shared ?: Appearance(context.applicationContext).also { shared = it }
        }
    }
}
