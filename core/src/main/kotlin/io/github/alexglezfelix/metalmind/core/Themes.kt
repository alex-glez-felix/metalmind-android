package io.github.alexglezfelix.metalmind.core

/**
 * Los temas que se pueden elegir: los de fábrica y los de [user] (nombre y
 * texto de cada `<vault>/.metalmind/themes/<nombre>.yaml`).
 *
 * El formato y las reglas son los del escritorio (`metalmind-config`): paleta,
 * roles y colores por su papel, `extends`, y las mismas causas para rechazar
 * un tema. Las claves que existen salen de `metalmind-oscuro.yaml`, copiado
 * de ahí tal cual, y no de una lista aparte. Lo único que aquí no se revisa es
 * el valor de las medidas que el teléfono no usa.
 */
class Themes(private val user: Map<String, String> = emptyMap()) {
    /** El tema, o `null` si no se puede usar, y lo que hay que avisar de él. */
    class Loaded(val theme: Theme?, val problems: List<ConfigProblem>)

    /** Los que hay, aunque no carguen: primero los de fábrica. */
    val names: List<String> = BUILTIN + user.keys.filter { it !in BUILTIN }.sorted()

    fun isUser(name: String) = name in user

    /** El tema [name], con lo que hereda. Una clave desconocida avisa y no impide usarlo. */
    fun load(name: String): Loaded {
        val problems = ArrayList<ConfigProblem>()
        return try {
            Loaded(resolve(name, problems), problems)
        } catch (e: ConfigException) {
            // El error primero: los avisos suelen ser su causa.
            Loaded(null, listOf(e.problem) + problems)
        }
    }

    /** El tema [name] o, si no se puede usar, el de fábrica [fallback]. */
    fun loadOr(name: String, fallback: String): Loaded {
        val loaded = load(name)
        return if (loaded.theme != null) loaded else Loaded(Themes().load(fallback).theme, loaded.problems)
    }

    /** Un color como se escribe, antes de mirar la paleta. */
    private class ColorRef(val key: String, val base: String, val alpha: Float, val at: YamlNode)

    /** Un archivo de la cadena de `extends`. */
    private class Layer(val name: String, val builtin: Boolean, val file: String) {
        var extends: YamlNode? = null
        val palette = LinkedHashMap<String, ThemeColor>()
        val paletteAt = HashMap<String, YamlNode.Entry>()
        val roles = ArrayList<ColorRef>()
        val colors = ArrayList<ColorRef>()
        val headings = HashMap<String, ThemeHeading>()
        var textSize: Float? = null
        var lineHeight: Float? = null
        var mathSize: Float? = null

        /** Todo lo que define, por su clave. */
        val defined = HashSet<String>()

        fun fail(problem: ConfigProblem): Nothing = throw ConfigException(problem.copy(file = file))
    }

    private fun resolve(name: String, problems: MutableList<ConfigProblem>): Theme {
        val chain = chain(name, problems)
        val layers = chain.asReversed()
        val palette = LinkedHashMap<String, ThemeColor>()
        for (layer in layers) palette += layer.palette

        // Los roles nombran la paleta; lo demás, la paleta y los roles. Con los
        // valores finales: cambiar `blue` cambia todo lo heredado que era azul.
        val colors = LinkedHashMap<String, ThemeColor>()
        for (layer in layers) {
            for (ref in layer.roles) {
                colors[ref.key] = color(ref, palette)
                    ?: layer.fail(ref.at.problem("`${ref.base}` no está en la paleta (en ${ref.key}): un rol nombra la paleta o un hex"))
            }
        }
        val named = LinkedHashMap(palette)
        for ((key, color) in colors) {
            val role = key.removePrefix("roles.")
            if (named.put(role, color) != null) {
                val layer = chain.first { role in it.palette }
                layer.fail(layer.paletteAt.getValue(role).problem("`$role` es un rol: la paleta no puede usar ese nombre"))
            }
        }
        for (layer in layers) {
            for (ref in layer.colors) {
                colors[ref.key] = color(ref, named) ?: layer.fail(
                    ref.at.problem(
                        if ("roles.${ref.base}" in SCHEMA) {
                            "el rol `${ref.base}` no está definido (lo usa ${ref.key}): falta `roles.${ref.base}`"
                        } else {
                            "`${ref.base}` no está en la paleta ni es un rol (en ${ref.key})"
                        },
                    ),
                )
            }
        }

        val missing = SCHEMA.filter { key -> chain.none { key in it.defined } }
        if (missing.isNotEmpty()) {
            val some = missing.take(MISSING_SHOWN).joinToString(", ")
            val more = if (missing.size > MISSING_SHOWN) " y ${missing.size - MISSING_SHOWN} más" else ""
            chain.first().fail(ConfigProblem("al tema `$name` le faltan claves: $some$more. Con `extends: metalmind-oscuro` las hereda"))
        }
        fun <T : Any> last(value: (Layer) -> T?): T = chain.firstNotNullOf(value)
        return Theme(
            name = name,
            colors = colors,
            headings = HEADINGS.map { level -> last { it.headings[level] } },
            textSize = last { it.textSize },
            lineHeight = last { it.lineHeight },
            mathSize = last { it.mathSize },
        )
    }

    private fun color(ref: ColorRef, names: Map<String, ThemeColor>): ThemeColor? {
        val base = if (ref.base.startsWith("#")) hex(ref.base) else names[ref.base]
        return base?.let { it.copy(alpha = it.alpha * ref.alpha) }
    }

    /** Desde [name] hasta el tema sin `extends`. */
    private fun chain(name: String, problems: MutableList<ConfigProblem>): List<Layer> {
        val chain = ArrayList<Layer>()
        var next = name
        while (true) {
            val from = chain.lastOrNull()
            fun refuse(message: String): Nothing {
                if (from == null) throw ConfigException(ConfigProblem(message))
                from.fail(from.extends!!.problem(message))
            }
            if (!isName(next)) refuse("`$next` no es un nombre de tema válido: solo letras, números, `-` y `_`")
            // El del vault que extiende su mismo nombre parte del de fábrica;
            // cualquier otra repetición es un ciclo.
            val factory = next in BUILTIN && from != null && from.name == next && !from.builtin
            if (!factory && chain.any { it.name == next }) {
                refuse("`extends` circular: ${chain.joinToString(" → ") { it.name }} → $next")
            }
            val own = if (factory) null else user[next]
            val text = own ?: builtin(next) ?: refuse("no existe el tema `$next`")
            val layer = Layer(next, builtin = own == null, file = if (own != null) "$FOLDER/$next.yaml" else "<de fábrica>/$next.yaml")
            chain += layer
            try {
                read(text, layer, problems)
            } catch (e: ConfigException) {
                layer.fail(e.problem)
            }
            next = layer.extends?.text("extends") ?: return chain
        }
    }

    private fun read(text: String, layer: Layer, problems: MutableList<ConfigProblem>) {
        fun ignored(entry: YamlNode.Entry, key: String) {
            problems += entry.problem("clave desconocida `$key`, se ignora").copy(file = layer.file)
        }
        val root = YamlNode.parse(text)?.takeIf { !it.isNull } ?: return
        for (section in root.entries("un tema")) {
            val value = section.value
            when (section.key) {
                "extends" -> if (!value.isNull) layer.extends = value
                "palette" -> for (entry in entriesOf(section)) {
                    val written = entry.value.text("palette.${entry.key}")
                    layer.palette[entry.key] = hex(written) ?: entry.value.fail("`$written` no es un color `#rrggbb`")
                    layer.paletteAt[entry.key] = entry
                }
                in COLOR_SECTIONS -> for (entry in entriesOf(section)) {
                    val key = "${section.key}.${entry.key}"
                    if (key !in SCHEMA) {
                        ignored(entry, key)
                        continue
                    }
                    val ref = colorRef(key, entry.value) { ignored(it, "$key.${it.key}") }
                    (if (section.key == "roles") layer.roles else layer.colors) += ref
                    layer.defined += key
                }
                "headings" -> for (entry in entriesOf(section)) {
                    val key = "headings.${entry.key}"
                    if (key !in SCHEMA) throw ConfigException(entry.problem("clave desconocida `$key`"))
                    // Vacío, se hereda.
                    if (entry.value.isNull) continue
                    layer.headings[entry.key] = heading(key, entry.value)
                    layer.defined += key
                }
                in MEASURE_SECTIONS -> for (entry in entriesOf(section)) {
                    val key = "${section.key}.${entry.key}"
                    if (key !in SCHEMA) {
                        ignored(entry, key)
                        continue
                    }
                    if (entry.value.isNull) entry.value.fail("`$key` está vacía: para heredarla, quita la clave")
                    when (key) {
                        "text.editor" -> {
                            val style = pair(key, entry.value, "size", "line_height")
                            layer.textSize = style.first.number("$key.size", 0.5..4.0).toFloat()
                            layer.lineHeight = style.second.number("$key.line_height", LINE_HEIGHT).toFloat()
                        }
                        "text.math" -> layer.mathSize = entry.value.number(key, 0.5..4.0).toFloat()
                    }
                    layer.defined += key
                }
                else -> ignored(section, section.key)
            }
        }
    }

    private fun entriesOf(section: YamlNode.Entry): List<YamlNode.Entry> =
        if (section.value.isNull) emptyList() else section.value.entries("`${section.key}`")

    /** `"#7aa2f7"`, `blue` o `{ color: blue, alpha: 0.5 }`. */
    private fun colorRef(key: String, value: YamlNode, ignored: (YamlNode.Entry) -> Unit): ColorRef {
        fun base(node: YamlNode): String {
            if (!node.isText) node.fail("`$key` debe ser un color `\"#rrggbb\"` (con comillas), un nombre de la paleta o `{ color: …, alpha: … }`")
            val text = node.text(key)
            if (text.startsWith("#") && hex(text) == null) node.fail("`$text` no es un color `#rrggbb`")
            return text
        }
        if (!value.isMap) return ColorRef(key, base(value), 1f, value)
        var color: String? = null
        var alpha = 1f
        for (entry in value.entries("`$key`")) {
            when (entry.key) {
                "color" -> color = base(entry.value)
                "alpha" -> alpha = entry.value.number("alpha", 0.0..1.0).toFloat()
                else -> ignored(entry)
            }
        }
        return ColorRef(key, color ?: value.fail("a `$key` le falta `color`"), alpha, value)
    }

    private fun heading(key: String, value: YamlNode): ThemeHeading {
        val (size, weight) = pair(key, value, "size", "weight")
        val grade = weight.number("$key.weight", 100.0..900.0, whole = true)
        if (grade % 100 != 0.0) weight.fail("$key.weight va de cien en cien, no ${weight.text(key)}")
        return ThemeHeading(size.number("$key.size", 0.5..4.0).toFloat(), grade.toInt())
    }

    /** Un mapa con [a] y [b], los dos y nada más. */
    private fun pair(key: String, value: YamlNode, a: String, b: String): Pair<YamlNode, YamlNode> {
        val entries = value.entries("`$key`")
        entries.firstOrNull { it.key != a && it.key != b }?.let { throw ConfigException(it.problem("clave desconocida `$key.${it.key}`")) }
        fun part(name: String) = entries.firstOrNull { it.key == name }?.value ?: value.fail("a `$key` le falta `$name`")
        return part(a) to part(b)
    }

    companion object {
        const val DARK = "metalmind-oscuro"
        const val LIGHT = "metalmind-claro"
        val BUILTIN = listOf(DARK, LIGHT)

        /** Dónde van los del usuario, desde la raíz del vault. */
        const val FOLDER = ".metalmind/themes"

        /** El interlineado que acepta un tema, en veces el tamaño de la letra. */
        val LINE_HEIGHT = 1.0..3.0

        private const val MISSING_SHOWN = 4
        private val COLOR_SECTIONS = setOf("roles", "ui", "cursor", "syntax")
        private val MEASURE_SECTIONS = setOf("spacing", "radius", "stroke", "text", "rows", "layout")
        private val HEADINGS = (1..6).map { "h$it" }

        fun isName(name: String) = name.isNotEmpty() && name.all { it.isLetterOrDigit() || it == '-' || it == '_' }

        /** Las claves que un tema completo define (`ui.background`), en el orden del de fábrica. */
        private val SCHEMA: Set<String> by lazy {
            YamlNode.parse(builtin(DARK)!!)!!.entries(DARK)
                .filter { it.key != "palette" }
                .flatMapTo(LinkedHashSet()) { section -> section.value.entries(section.key).map { "${section.key}.${it.key}" } }
        }

        private fun builtin(name: String): String? {
            if (name !in BUILTIN) return null
            val file = checkNotNull(Themes::class.java.getResourceAsStream("/themes/$name.yaml")) { "falta el tema $name en la app" }
            return file.use { it.readBytes().toString(Charsets.UTF_8) }
        }

        private fun hex(text: String): ThemeColor? =
            if (HEX.matches(text)) ThemeColor(text.substring(1).toInt(16)) else null

        private val HEX = Regex("#[0-9a-fA-F]{6}")
    }
}
