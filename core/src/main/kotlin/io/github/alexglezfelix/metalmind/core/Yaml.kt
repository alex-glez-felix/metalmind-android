package io.github.alexglezfelix.metalmind.core

import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.common.FlowStyle
import org.snakeyaml.engine.v2.common.ScalarStyle
import org.snakeyaml.engine.v2.exceptions.Mark
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.exceptions.YamlEngineException
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.nodes.Tag
import org.snakeyaml.engine.v2.schema.CoreSchema
import java.util.Optional

/** Algo mal en un archivo de configuración; [line] y [column] desde 1, o 0 si no es de un sitio. */
data class ConfigProblem(val message: String, val file: String = "", val line: Int = 0, val column: Int = 0) {
    /** `mio.yaml:3:9: mensaje`, como en el escritorio. */
    override fun toString(): String = buildString {
        if (file.isNotEmpty()) append(file).append(':')
        if (line > 0) append(line).append(':').append(column).append(':')
        if (isNotEmpty()) append(' ')
        append(message)
    }
}

/** Un archivo que no se puede usar. */
internal class ConfigException(val problem: ConfigProblem) : Exception(problem.message)

/** Un valor de un YAML 1.2, con dónde se escribió. */
internal class YamlNode private constructor(private val node: Node) {
    class Entry(val key: String, private val keyNode: YamlNode, val value: YamlNode) {
        fun problem(message: String) = keyNode.problem(message)

        /** Dónde empieza la clave en el texto, en caracteres Unicode completos, y en qué columna. */
        val start: Int? get() = keyNode.node.startMark.map { it.index }.orElse(null)
        val column: Int? get() = keyNode.node.startMark.map { it.column }.orElse(null)
    }

    val isNull: Boolean get() = node.tag == Tag.NULL
    val isMap: Boolean get() = node is MappingNode

    val isList: Boolean get() = node is SequenceNode

    /** Lo que hay en una lista, o el valor solo si no es una. */
    val items: List<YamlNode> get() = (node as? SequenceNode)?.value?.map(::YamlNode) ?: listOf(this)

    /** El texto de un valor simple; `null` si no lo es o está vacío. */
    val plain: String? get() = (node as? ScalarNode)?.takeIf { !isNull }?.value

    /** Dónde termina en el texto, en caracteres Unicode completos. */
    val end: Int? get() = node.endMark.map { it.index }.orElse(null)

    /** Un mapa con una clave por renglón, y no `{a: 1}`. */
    val isBlockMap: Boolean get() = node is MappingNode && node.flowStyle == FlowStyle.BLOCK

    /** Un texto con `|` o `>`, donde un `#` no es un comentario. */
    val isBlockText: Boolean get() = node is ScalarNode && (node.scalarStyle == ScalarStyle.LITERAL || node.scalarStyle == ScalarStyle.FOLDED)

    /** Lo que vale, para comparar: iguales si dicen lo mismo, escrito como sea. */
    val content: Any get() = content(node, 0)

    private fun content(node: Node, depth: Int): Any = when {
        // Un ancla que se contiene a sí misma.
        depth > 50 -> "…"
        node is SequenceNode -> node.value.map { content(it, depth + 1) }
        node is MappingNode -> node.value.map { content(it.keyNode, depth + 1) to content(it.valueNode, depth + 1) }
        else -> node.tag.value to (node as? ScalarNode)?.value
    }

    /** Los textos de una lista, o el único si no es una lista; lo vacío y lo que no es un texto no sale. */
    fun texts(): List<String> = when (node) {
        is SequenceNode -> node.value.map(::YamlNode)
        else -> listOf(this)
    }.mapNotNull { (it.node as? ScalarNode)?.takeIf { _ -> !it.isNull }?.value }

    /** Si es texto y no un número, un booleano u otra cosa. */
    val isText: Boolean get() = node is ScalarNode && node.tag == Tag.STR

    fun problem(message: String): ConfigProblem = problem(message, node.startMark)

    fun fail(message: String): Nothing = throw ConfigException(problem(message))

    /** El texto tal como se escribió: `1.10` no se vuelve `1.1`, ni `no` un booleano. */
    fun text(what: String): String =
        if (node is ScalarNode && !isNull) node.value else fail("$what debe ser un texto")

    /** Con comillas o sin ellas, como en el escritorio. [whole], sin decimales ni ceros delante. */
    fun number(what: String, range: ClosedFloatingPointRange<Double>, whole: Boolean = false): Double {
        // Kotlin también leería `2.5f`.
        val number = (node as? ScalarNode)?.value?.trim()?.takeIf((if (whole) WHOLE else NUMBER)::matches)?.toDoubleOrNull()
            ?: fail(if (whole) "$what debe ser un número entero" else "$what debe ser un número")
        if (number !in range) fail("$what va de ${short(range.start)} a ${short(range.endInclusive)}, no ${node.value}")
        return number
    }

    /** Las claves en orden. Una repetida es un error, no se queda la última. */
    fun entries(what: String): List<Entry> {
        if (node !is MappingNode) fail("$what debe tener claves con su valor")
        val seen = HashSet<String>()
        return node.value.map { tuple ->
            val key = YamlNode(tuple.keyNode)
            val name = (tuple.keyNode as? ScalarNode)?.value ?: "?"
            if (!seen.add(name)) key.fail("la clave `$name` está repetida")
            Entry(name, key, YamlNode(tuple.valueNode))
        }
    }

    companion object {
        /** Un archivo de configuración no mide más; el resto sería leer por leer. */
        const val MAX_CHARS = 256 * 1024

        /** El archivo entero, o `null` si está vacío o solo tiene comentarios. */
        fun parse(text: String): YamlNode? {
            if (text.length > MAX_CHARS) throw ConfigException(ConfigProblem("el archivo es demasiado grande"))
            return try {
                compose(text)
            } catch (e: ConfigException) {
                // El lector no admite un tabulador donde YAML, y el escritorio, sí.
                val spaced = withoutTabs(text)
                if (spaced == text) throw e
                try {
                    compose(spaced)
                } catch (_: ConfigException) {
                    throw e
                }
            }
        }

        private fun compose(text: String): YamlNode? {
            val settings = LoadSettings.builder().setSchema(CoreSchema()).build()
            return try {
                Compose(settings).composeString(text.removePrefix("\uFEFF")).orElse(null)?.let(::YamlNode)
            } catch (e: MarkedYamlEngineException) {
                val detail = e.problem ?: e.context
                throw ConfigException(problem("YAML mal escrito aquí o justo antes: revisa la sangría, las comillas y los corchetes ($detail)", if (e.problemMark.isPresent) e.problemMark else e.contextMark))
            } catch (e: YamlEngineException) {
                throw ConfigException(ConfigProblem("YAML mal escrito: ${e.message}"))
            } catch (_: RuntimeException) {
                // El lector no revisa todo lo que lee: con `"\UFFFFFFFF"` lanza una de Java, sin decir dónde.
                throw ConfigException(ConfigProblem("YAML mal escrito: revisa los caracteres escritos con `\\`"))
            } catch (_: StackOverflowError) {
                throw ConfigException(ConfigProblem("YAML con demasiados niveles"))
            }
        }

        /**
         * [text] con un espacio por cada tabulador que solo separa: tras `clave:`
         * o `-`, antes de un comentario o al final del renglón. Los de la sangría,
         * que YAML no admite, y los de un texto se quedan. Mide lo mismo: las
         * posiciones siguen valiendo.
         */
        internal fun withoutTabs(text: String): String {
            if ('\t' !in text) return text
            val out = StringBuilder(text)
            var quote: Char? = null
            // La sangría de la clave de un texto con `|` o `>`: lo que vaya más adentro es suyo.
            var literal = -1
            var start = 0
            while (start < text.length) {
                val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
                val indent = (start until end).firstOrNull { text[it] != ' ' && text[it] != '\r' } ?: end
                if (quote == null && literal >= 0 && indent < end && indent - start <= literal) literal = -1
                if (literal < 0) {
                    var at = start
                    while (at < end) {
                        val c = text[at]
                        when {
                            quote == '"' && c == '\\' -> at++
                            quote != null -> if (c == quote) quote = null
                            c == '#' && (at == start || text[at - 1].isWhitespace()) -> break
                            (c == '"' || c == '\'') && opens(text, start, at) -> quote = c
                            c == '\t' -> {
                                var after = at
                                while (after < end && text[after].isWhitespace()) after++
                                val closes = after == end || text[after] == '#'
                                val first = (start until at).all { text[it].isWhitespace() }
                                if (closes || !first && opens(text, start, at)) for (i in at until after) if (out[i] == '\t') out[i] = ' '
                                at = after - 1
                            }
                        }
                        at++
                    }
                    if (quote == null && BLOCK_TEXT.containsMatchIn(out.substring(start, end))) literal = indent - start
                }
                start = end + 1
            }
            return out.toString()
        }

        /** Si en [at] empieza un valor: antes solo hay espacios desde un `:`, una `,`, un corchete o la raya de una lista. */
        private fun opens(text: String, line: Int, at: Int): Boolean {
            val before = text.substring(line, at).trimEnd()
            return before.isEmpty() || before.last() in ":,[{" || before.trimStart().all { it == '-' || it.isWhitespace() }
        }

        private val BLOCK_TEXT = Regex("(^|[:\\-]\\s+)[|>][0-9+-]*\\s*(#.*)?$")
        private val NUMBER = Regex("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?")
        private val WHOLE = Regex("\\+?(0|[1-9]\\d*)")

        private fun problem(message: String, at: Optional<Mark>): ConfigProblem =
            if (at.isPresent) ConfigProblem(message, line = at.get().line + 1, column = at.get().column + 1) else ConfigProblem(message)

        private fun short(n: Double) = if (n % 1 == 0.0) n.toInt().toString() else n.toString()
    }
}
