package io.github.alexglezfelix.metalmind.core

/** El color de un tag: un nombre de la paleta (`naranja`) o un hex. */
sealed interface TagColor {
    data class Named(val name: String) : TagColor

    /** `0xrrggbb`. */
    data class Hex(val rgb: Int) : TagColor

    companion object {
        /** Como `page.rs` de Metalmind; `null` si no es ninguno. Si el nombre está en la paleta lo dice quien pinta. */
        fun parse(text: String): TagColor? {
            if (text.startsWith('#')) {
                val digits = text.drop(1)
                if (digits.length != 3 && digits.length != 6 || digits.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
                return Hex((if (digits.length == 3) digits.map { "$it$it" }.joinToString("") else digits).toInt(16))
            }
            val named = text.firstOrNull()?.isLetter() == true && text.all { it.isLetterOrDigit() || it == '-' || it == '_' }
            return if (named) Named(text) else null
        }
    }
}

/** El ícono de un tag: un emoji o uno de un set (`tabler:book`). */
sealed interface TagIcon {
    data class Emoji(val text: String) : TagIcon

    data class FromSet(val set: String, val name: String) : TagIcon

    companion object {
        /** Como `page.rs` de Metalmind; `null` si no es ninguno. */
        fun parse(text: String): TagIcon? {
            if (':' !in text) return if (isEmoji(text)) Emoji(text) else null
            val (set, name) = text.split(':', limit = 2)
            fun valid(part: String) = part.isNotEmpty() && part.all { it.isLetterOrDigit() || it == '-' || it == '_' }
            return if (valid(set) && valid(name)) FromSet(set, name) else null
        }

        /**
         * Símbolos con sus modificadores: variaciones, ZWJ, etiquetas de banderas
         * y los dígitos de un keycap. Alcanza para decir que no es texto cualquiera.
         */
        private fun isEmoji(text: String): Boolean {
            val points = text.codePoints().toArray()
            return points.any { isSymbol(it) || it == KEYCAP } && points.all {
                isSymbol(it) || it in '0'.code..'9'.code || it == '#'.code || it == '*'.code ||
                    it == ZWJ || it == KEYCAP || it == VARIATION || it in 0xE0020..0xE007F
            }
        }

        private fun isSymbol(cp: Int): Boolean = cp >= 0x80 && when (Character.getType(cp).toByte()) {
            Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true
            // Un emoji más nuevo que el Unicode del teléfono.
            Character.UNASSIGNED -> cp in 0x1F000..0x1FAFF
            else -> false
        }

        private const val ZWJ = 0x200D
        private const val KEYCAP = 0x20E3
        private const val VARIATION = 0xFE0F
    }
}

/**
 * La página de un tag, `tags/<nombre>.md` (05-tags §7). Lo que no se entiende
 * se ignora y el resto vale; con el YAML roto, la página solo dice que el tag
 * existe.
 */
data class TagPage(
    /** El nombre del archivo sin `.md`, en NFC. */
    val name: String,
    val color: TagColor? = null,
    val icon: TagIcon? = null,
    /** Tal como los declara; cuáles aplican lo dice [TagGraph]. */
    val aliases: List<String> = emptyList(),
    val parents: List<String> = emptyList(),
    /** La plantilla de una nota nueva con este tag, por su nombre ([NoteTemplate.name]). */
    val template: String? = null,
) {
    val key: String = TagName.key(name)

    companion object {
        fun of(name: String, text: String): TagPage {
            val yaml = Frontmatter.split(text)?.yaml ?: return TagPage(name)
            val fields = try {
                YamlNode.parse(yaml)?.takeIf { it.isMap }?.entries("la página")
            } catch (_: ConfigException) {
                null
            }.orEmpty().associate { it.key to it.value }
            fun tags(field: String) = fields[field]?.texts().orEmpty()
                .map { it.trim().removePrefix("#") }.filter(TagName::isValid).map(TagName::nfc)
            fun single(field: String) = fields[field]?.takeUnless { it.isList }?.texts()?.singleOrNull()?.trim()
            return TagPage(
                name = name,
                color = single("color")?.let(TagColor::parse),
                icon = single("icon")?.let(TagIcon::parse),
                aliases = tags("aliases"),
                parents = tags("parents"),
                template = single("template")?.let(NoteTemplate::name),
            )
        }
    }
}

/**
 * Lo que significan los tags según sus páginas: de cuál es otro nombre cada
 * alias y de cuáles es hijo cada uno, como `graph.rs` de Metalmind. Todo va por
 * [TagName.key]. Los padres pueden dar vueltas: ninguna función se queda en ellas.
 */
class TagGraph(pages: Collection<TagPage>) {
    /** Con dos páginas de la misma clave, vale la primera. */
    val pages: Map<String, TagPage> = LinkedHashMap<String, TagPage>().apply { for (page in pages) putIfAbsent(page.key, page) }

    /** No aplica el que tiene página propia ni el que declaran varias. */
    private val aliasOf: Map<String, String> = run {
        val owners = HashMap<String, MutableSet<String>>()
        for (page in this.pages.values) {
            for (alias in page.aliases) {
                val key = TagName.key(alias)
                if (key !in this.pages) owners.getOrPut(key, ::HashSet) += page.key
            }
        }
        owners.filterValues { it.size == 1 }.mapValues { it.value.single() }
    }

    private val parents: Map<String, List<String>> = this.pages.values.associate { page ->
        page.key to page.parents.map { resolve(TagName.key(it)) }.distinct().filter { it != page.key }
    }

    private val children: Map<String, List<String>> = HashMap<String, MutableList<String>>().apply {
        for ((child, of) in parents) for (parent in of) getOrPut(parent, ::ArrayList) += child
    }

    /** El tag que nombra [key]: el dueño si es un alias que aplica, si no él mismo. */
    fun resolve(key: String): String = aliasOf[key] ?: key

    fun isAlias(key: String): Boolean = key in aliasOf

    /** Los alias que aplican de [key], como los escribe su página. */
    fun aliases(key: String): List<String> = pages[key]?.aliases.orEmpty().filter { aliasOf[TagName.key(it)] == key }.distinctBy(TagName::key)

    fun parents(key: String): List<String> = parents[key].orEmpty()

    fun children(key: String): List<String> = children[key].orEmpty()

    /** Los tags cuya página pide [template]. No se hereda: los que cuelgan de ellos no la piden. */
    fun askingFor(template: String): List<String> {
        val name = TagName.nfc(template)
        return pages.values.filter { page -> page.template?.let(TagName::nfc) == name }.map { it.name }
    }

    /** Los tags que nombra algún `parents`, existan o no por su cuenta. */
    val parentKeys: Set<String> get() = children.keys

    /** Cómo escribe su nombre el primer `parents` que lo nombra. */
    fun parentSpelling(key: String): String? =
        pages.values.firstNotNullOfOrNull { page -> page.parents.firstOrNull { resolve(TagName.key(it)) == key } }

    /** [key] y todos los que cuelgan de él. */
    fun descendants(key: String): Set<String> = reach(key, ::children)

    /** [key] y todos de los que cuelga. */
    fun ancestors(key: String): Set<String> = reach(key, ::parents)

    /** Todas las formas de escribir [key] o algo que cuelgue de él: lo que trae `#key` al buscar. */
    fun expansion(key: String): Set<String> =
        descendants(resolve(key)).flatMapTo(HashSet()) { tag -> aliases(tag).map(TagName::key) + tag }

    /**
     * La vuelta que se cerraría si [key] tuviera estos [parents]: del tag hasta
     * él mismo, o vacía si no hay ninguna. Las que ya hay por otro lado no cuentan.
     */
    fun loopWith(key: String, parents: List<String>): List<String> {
        val cameFrom = HashMap<String, String>()
        val pending = ArrayDeque<String>()
        for (parent in parents.map(::resolve)) {
            if (parent == key) return listOf(key, key)
            if (cameFrom.put(parent, key) == null) pending += parent
        }
        while (pending.isNotEmpty()) {
            val at = pending.removeFirst()
            for (next in parents(at)) {
                if (next == key) {
                    val path = generateSequence(at) { cameFrom[it].takeIf { from -> from != key } }.toList().reversed()
                    return listOf(key) + path + key
                }
                if (next !in cameFrom) {
                    cameFrom[next] = at
                    pending += next
                }
            }
        }
        return emptyList()
    }

    /** El tag de quien ya es [alias], si no puede serlo de [key]: tiene página propia o lo declara otro. */
    fun aliasTakenBy(alias: String, key: String): String? {
        if (alias in pages && alias != key) return alias
        return pages.values.firstOrNull { page -> page.key != key && page.aliases.any { TagName.key(it) == alias } }?.key
    }

    /** Si [key] está en una vuelta de padres sin salida: ninguno de sus ancestros es raíz. */
    fun inClosedCycle(key: String): Boolean {
        val above = parents(key).flatMapTo(HashSet(), ::ancestors)
        return key in above && above.none { parents(it).isEmpty() }
    }

    private fun reach(from: String, next: (String) -> List<String>): Set<String> {
        val seen = linkedSetOf(from)
        val pending = ArrayDeque(listOf(from))
        while (pending.isNotEmpty()) for (key in next(pending.removeFirst())) if (seen.add(key)) pending += key
        return seen
    }
}

/**
 * Un tag en el panel lateral. Con varios padres sale bajo cada uno, así que la
 * fila es de su [path] y no del tag. [open] es `null` si no tiene hijos que
 * abrir; uno que ya está en el camino ([cycle]) no se abre otra vez.
 */
data class TagRow(val path: String, val tag: TagSuggestion, val depth: Int, val open: Boolean?, val cycle: Boolean)
