package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import io.github.alexglezfelix.metalmind.core.Chosen
import io.github.alexglezfelix.metalmind.core.ConfigProblem
import io.github.alexglezfelix.metalmind.core.PhoneConfig
import io.github.alexglezfelix.metalmind.core.Setting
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
 * el vault solo se lee. Lo último que se leyó de él también se guarda, para
 * abrir igual sin esperarlo.
 */
class Appearance private constructor(context: Context) {
    /** [light] y [dark] son el tema con el teléfono en claro y en oscuro; `null`, los colores del teléfono. */
    @Immutable
    data class State(
        val theme: Setting<ThemeChoice>,
        val light: Theme?,
        val dark: Theme?,
        /** En sp; de fábrica, [FONT_SIZE]. */
        val fontSize: Setting<Float>,
        /** En veces la letra; de fábrica, el del tema. */
        val lineHeight: Setting<Float>,
        /** En dp; de fábrica, [PADDING]. */
        val padding: Setting<Float>,
        val problems: List<ConfigProblem> = emptyList(),
    ) {
        val choice: ThemeChoice get() = theme.value ?: ThemeChoice.DEFAULT
    }

    /** Una clave que se cambia en Ajustes: [name] es como se guarda. */
    private inner class Key<T : Any>(val name: String, val decode: (String) -> T?, val encode: (T) -> String, val inFile: (PhoneConfig) -> T?) {
        fun setting(): Setting<T> {
            val value = prefs.getString(name, null)?.let(decode)
            return Setting.of(value?.let { Chosen(it, prefs.getString("${name}_sobre", null)?.let(decode)) }, inFile(config))
        }

        /** Con `null`, o lo mismo que dice el archivo, deja de haber algo elegido. */
        fun save(value: T?) {
            val file = inFile(config)
            val chosen = value.takeIf { it != file }
            prefs.edit().putString(name, chosen?.let(encode)).putString("${name}_sobre", file?.takeIf { chosen != null }?.let(encode)).apply()
        }
    }

    private val resolver = context.contentResolver
    private val settings = VaultSettings(context)
    private val prefs = context.getSharedPreferences("apariencia", Context.MODE_PRIVATE)
    private val reading = Mutex()

    /** Lo último leído del vault, y de cuál. */
    private var files: AppearanceFiles? = null
    private var tree: Uri? = null
    private var themes = Themes()
    private var config = PhoneConfig.decode(prefs.getString(KEY_CONFIG, null))
    private var configProblems = emptyList<ConfigProblem>()
    private var themeAt = emptyMap<String, ConfigProblem>()

    private val theme = Key("tema", ThemeChoice::decode, ThemeChoice::encode) { it.theme }
    private val fontSize = Key("letra", String::toFloatOrNull, { it.toString() }) { it.fontSize }
    private val lineHeight = Key("interlineado", String::toFloatOrNull, { it.toString() }) { it.lineHeight }
    private val padding = Key("margen", String::toFloatOrNull, { it.toString() }) { it.padding }

    private val current = MutableStateFlow(state(kept(KEY_LIGHT), kept(KEY_DARK), emptyList()))
    val state: StateFlow<State> = current.asStateFlow()

    /** Lo elegido en Ajustes; `null` vuelve a lo del archivo o, sin él, a lo de fábrica. */
    suspend fun chooseTheme(choice: ThemeChoice?) = change { theme.save(choice) }

    suspend fun chooseFontSize(sp: Float?) = change { fontSize.save(sp) }

    suspend fun chooseLineHeight(times: Float?) = change { lineHeight.save(times) }

    suspend fun choosePadding(dp: Float?) = change { padding.save(dp) }

    private suspend fun change(save: () -> Unit) = withContext(Dispatchers.IO) {
        reading.withLock {
            save()
            update()
        }
    }

    /** Relee lo del vault si cambió. Si no se puede leer, todo queda como estaba. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        reading.withLock {
            if (readVault()) update()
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

    /** Si lo del vault está al día. */
    private fun readVault(): Boolean {
        val vault = settings.folder ?: return false
        val now = try {
            AppearanceFiles.read(resolver, vault, files.takeIf { tree == vault })
        } catch (_: IOException) {
            return false
        } catch (_: RuntimeException) {
            // SecurityException, o lo que relance el proveedor.
            return false
        }
        if (now !== files) {
            themes = Themes(now.themes)
            val read = PhoneConfig.read(now.config)
            config = read.config
            configProblems = read.problems
            themeAt = read.themeAt
        }
        files = now
        tree = vault
        return true
    }

    private fun state(light: Theme?, dark: Theme?, problems: List<ConfigProblem>) = State(
        theme = theme.setting(),
        light = light,
        dark = dark,
        fontSize = fontSize.setting(),
        lineHeight = lineHeight.setting(),
        padding = padding.setting(),
        problems = problems,
    )

    private fun update() {
        val problems = LinkedHashSet(configProblems)
        val setting = theme.setting()
        val choice = setting.value ?: ThemeChoice.DEFAULT
        fun theme(dark: Boolean): Theme? {
            val name = choice.name(dark)
            if (name == ThemeChoice.PHONE) return null
            // Uno que siempre se ve igual cae en el del escritorio, el oscuro.
            // Sin haber podido leer el vault, sus temas no se conocen: vale el que se guardó.
            if (files == null) (if (dark) current.value.dark else current.value.light)?.takeIf { it.name == name }?.let { return it }
            val factory = if (choice is ThemeChoice.BySystem && !dark) Themes.LIGHT else Themes.DARK
            val loaded = themes.loadOr(name, factory)
            // El que no existe no tiene archivo propio: el sitio es donde se le nombra.
            val named = themeAt[name].takeIf { setting.origin == Setting.Origin.File }
            problems += loaded.problems.map { if (it.file.isEmpty() && named != null) named.copy(message = it.message) else it }
            return loaded.theme
        }
        val next = state(light = theme(dark = false), dark = theme(dark = true), problems.toList())
        if (next == current.value) return
        current.value = next
        prefs.edit()
            .putString(KEY_CONFIG, config.encode())
            .putString(KEY_LIGHT, next.light?.encode())
            .putString(KEY_DARK, next.dark?.encode())
            .apply()
    }

    /** El tema guardado. Uno de otra versión de la app, al que le falte algo, se vuelve a leer del vault. */
    private fun kept(key: String): Theme? =
        prefs.getString(key, null)?.let(Theme::decode)?.takeIf { runCatching { Look.of(it) }.isSuccess }

    companion object {
        const val FONT_SIZE = 16f
        const val PADDING = 16f
        private const val KEY_CONFIG = "archivo"
        private const val KEY_LIGHT = "en_claro"
        private const val KEY_DARK = "en_oscuro"

        @Volatile
        private var shared: Appearance? = null

        fun of(context: Context): Appearance = shared ?: synchronized(this) {
            shared ?: Appearance(context.applicationContext).also { shared = it }
        }
    }
}
