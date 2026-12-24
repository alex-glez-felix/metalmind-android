package io.github.alexglezfelix.metalmind.core

/** Un color de un tema: `0xrrggbb` y su opacidad, de 0 a 1. */
data class ThemeColor(val rgb: Int, val alpha: Float = 1f)

/** Un nivel de encabezado: cuántas veces el tamaño del texto, y su grosor (400 normal, 700 negrita). */
data class ThemeHeading(val size: Float, val weight: Int)

/**
 * Un tema de Metalmind con todo resuelto. Los colores van por su clave del
 * archivo (`ui.background`, `syntax.tag`). De las medidas solo están las que
 * dicen algo en un teléfono: las demás son de la ventana del escritorio.
 */
data class Theme(
    val name: String,
    val colors: Map<String, ThemeColor>,
    /** De `h1` a `h6`. */
    val headings: List<ThemeHeading>,
    /** `text.editor`: el tamaño del texto de las notas, en veces la fuente, y su interlineado, en veces ese tamaño. */
    val textSize: Float,
    val lineHeight: Float,
    /** `text.math`: las fórmulas, en veces el texto que las rodea. */
    val mathSize: Float,
) {
    operator fun get(key: String): ThemeColor = colors.getValue(key)

    /** El tema en texto, para la copia que guarda la app: con ella abre sin leer el vault ni YAML. */
    fun encode(): String = buildString {
        append(FORMAT).append('\n').append(name).append('\n')
        append(textSize).append(' ').append(lineHeight).append(' ').append(mathSize).append('\n')
        headings.joinTo(this, " ") { "${it.size}/${it.weight}" }
        for ((key, color) in colors) append('\n').append(key).append(' ').append(color.rgb).append(' ').append(color.alpha)
    }

    companion object {
        private const val FORMAT = "tema 1"

        /** Lo de [encode]; `null` si es de otro formato o está roto. */
        fun decode(text: String): Theme? = try {
            val lines = text.split('\n')
            val (size, line, math) = lines[2].split(' ').map(String::toFloat)
            Theme(
                name = lines[1],
                colors = lines.drop(4).associate { row ->
                    val (key, rgb, alpha) = row.split(' ')
                    key to ThemeColor(rgb.toInt(), alpha.toFloat())
                },
                headings = lines[3].split(' ').map { h -> h.split('/').let { (s, w) -> ThemeHeading(s.toFloat(), w.toInt()) } },
                textSize = size,
                lineHeight = line,
                mathSize = math,
            ).takeIf { lines[0] == FORMAT && it.headings.size == 6 }
        } catch (_: RuntimeException) {
            null
        }
    }
}

/** Qué tema se usa: uno siempre, o uno con el teléfono en claro y otro en oscuro. */
sealed interface ThemeChoice {
    /** El nombre del tema que toca, según cómo esté el teléfono; [PHONE] si son sus propios colores. */
    fun name(dark: Boolean): String

    fun encode(): String

    data class Always(val theme: String) : ThemeChoice {
        override fun name(dark: Boolean) = theme

        override fun encode() = theme
    }

    data class BySystem(val light: String, val dark: String) : ThemeChoice {
        override fun name(dark: Boolean) = if (dark) this.dark else light

        override fun encode() = "$light $dark"
    }

    companion object {
        /** Los colores del teléfono: no es un tema, y ninguno puede llamarse así. */
        const val PHONE = "telefono"

        /** Lo que trae la app. */
        val DEFAULT: ThemeChoice = Always(PHONE)

        /** Lo de [encode]. El nombre de un tema no lleva espacios. */
        fun decode(text: String?): ThemeChoice? {
            val names = text?.split(' ').orEmpty()
            if (names.any { it != PHONE && !Themes.isName(it) }) return null
            return when (names.size) {
                1 -> Always(names[0])
                2 -> BySystem(light = names[0], dark = names[1])
                else -> null
            }
        }
    }
}
