package io.github.alexglezfelix.metalmind.core

/**
 * Lo que dice `.metalmind/android.yaml`, la configuración del vault para el
 * teléfono. Las claves se llaman como en el `config.yaml` y los temas del
 * escritorio. `null` es que el archivo no la dice.
 *
 * Va aparte de `.metalmind/config.yaml` porque ese lo lee y lo escribe el
 * escritorio, que avisaría de estas claves como desconocidas.
 */
data class PhoneConfig(
    /** `theme`: un tema, o `{ light: …, dark: … }`. */
    val theme: ThemeChoice? = null,
    /** `font.size`, en sp. */
    val fontSize: Float? = null,
    /** `text.editor.line_height`, en veces el tamaño de la letra. */
    val lineHeight: Float? = null,
    /** `editor.padding.horizontal`, en dp. */
    val padding: Float? = null,
) {
    /** Para la copia que guarda la app: con ella abre igual que la última vez, sin leer el vault. */
    fun encode(): String = listOf(theme?.encode(), fontSize, lineHeight, padding).joinToString("\n") { it?.toString().orEmpty() }

    /** El archivo leído. [themeAt] es dónde nombra cada tema, para decirlo si no carga. */
    class Read(val config: PhoneConfig, val problems: List<ConfigProblem>, val themeAt: Map<String, ConfigProblem>)

    companion object {
        /** Desde la raíz del vault. */
        const val FILE = ".metalmind/android.yaml"

        /** Más chica no se lee, y más grande ya no caben los títulos de las pantallas. */
        val FONT_SIZE = 10.0..24.0
        val PADDING = 0.0..64.0

        fun decode(text: String?): PhoneConfig {
            val parts = text?.split('\n')?.takeIf { it.size == 4 } ?: return PhoneConfig()
            return PhoneConfig(ThemeChoice.decode(parts[0]), parts[1].toFloatOrNull(), parts[2].toFloatOrNull(), parts[3].toFloatOrNull())
        }

        /** Un valor equivocado o una clave que no se usa avisan y se ignoran; lo demás se aplica. */
        fun read(text: String): Read {
            val reader = Reader()
            reader.attempt { YamlNode.parse(text)?.let(reader::root) }
            return Read(reader.config, reader.problems, reader.themeAt)
        }
    }

    private class Reader {
        var config = PhoneConfig()
        val problems = ArrayList<ConfigProblem>()
        val themeAt = HashMap<String, ConfigProblem>()

        fun attempt(read: () -> Unit) {
            try {
                read()
            } catch (e: ConfigException) {
                problems += e.problem.copy(file = FILE)
            }
        }

        fun root(node: YamlNode) = keys(node, "") { key, value ->
            when (key) {
                "theme" -> config = config.copy(theme = theme(value))
                "font" -> keys(value, "font.") { name, size ->
                    if (name != "size") return@keys false
                    config = config.copy(fontSize = size.number("font.size", FONT_SIZE).toFloat())
                    true
                }
                "text" -> keys(value, "text.") { name, editor ->
                    if (name != "editor") return@keys false
                    keys(editor, "text.editor.") { part, height ->
                        if (part != "line_height") return@keys false
                        config = config.copy(lineHeight = height.number("text.editor.line_height", Themes.LINE_HEIGHT).toFloat())
                        true
                    }
                    true
                }
                "editor" -> keys(value, "editor.") { name, padding ->
                    if (name != "padding") return@keys false
                    keys(padding, "editor.padding.") { side, dp ->
                        if (side != "horizontal") return@keys false
                        config = config.copy(padding = dp.number("editor.padding.horizontal", PADDING).toFloat())
                        true
                    }
                    true
                }
                else -> return@keys false
            }
            true
        }

        /** Cada clave de [node] a [use], que dice si la conoce. Un error en una no toca las demás. */
        private fun keys(node: YamlNode, path: String, use: (String, YamlNode) -> Boolean) {
            if (node.isNull) return
            for (entry in node.entries(if (path.isEmpty()) "el archivo" else "`${path.dropLast(1)}`")) {
                attempt {
                    if (!use(entry.key, entry.value)) {
                        problems += entry.problem("el teléfono no usa `$path${entry.key}`, se ignora").copy(file = FILE)
                    }
                }
            }
        }

        private fun theme(node: YamlNode): ThemeChoice {
            if (!node.isMap) return ThemeChoice.Always(name(node, "theme"))
            val sides = node.entries("`theme`").associate { side ->
                if (side.key != "light" && side.key != "dark") throw ConfigException(side.problem("`theme` lleva `light` y `dark`, no `${side.key}`"))
                side.key to name(side.value, "theme.${side.key}")
            }
            return ThemeChoice.BySystem(
                light = sides["light"] ?: node.fail("a `theme` le falta `light`"),
                dark = sides["dark"] ?: node.fail("a `theme` le falta `dark`"),
            )
        }

        private fun name(node: YamlNode, key: String): String {
            val name = node.text(key)
            if (!Themes.isName(name)) node.fail("`$name` no es un nombre de tema válido: solo letras, números, `-` y `_`")
            themeAt[name] = node.problem("").copy(file = FILE)
            return name
        }
    }
}

/** Lo elegido en Ajustes para una clave, y lo que decía el archivo en ese momento (`null`, nada). */
data class Chosen<T : Any>(val value: T, val over: T?)

/**
 * El valor de una clave que se cambia en Ajustes y en el archivo: gana lo
 * último que se cambió. Lo elegido en Ajustes vale hasta que el archivo diga
 * otra cosa de la que decía entonces. [value] en `null` es lo de fábrica.
 */
data class Setting<T : Any>(val value: T?, val origin: Origin, val file: T?) {
    enum class Origin { Factory, File, App }

    companion object {
        fun <T : Any> of(chosen: Chosen<T>?, file: T?): Setting<T> = when {
            chosen != null && (file == null || file == chosen.over) -> Setting(chosen.value, Origin.App, file)
            file != null -> Setting(file, Origin.File, file)
            else -> Setting(null, Origin.Factory, null)
        }
    }
}
