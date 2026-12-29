package io.github.alexglezfelix.metalmind.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Un `.md` del vault tal como lo lista la carpeta, sin leerlo. [path] es la
 * ruta dentro de la carpeta elegida (`proyectos/rust.md`): de ahí salen el
 * título y los `[[links]]`.
 */
data class NoteFile(val id: String, val modified: Long, val size: Long, val path: String = id)

/**
 * Un tag: su forma más usada, en cuántas notas está (él, sus alias o los que
 * cuelgan de él) y lo que dice su página. [alias] es el nombre por el que se
 * encontró, si no es el suyo.
 */
data class TagSuggestion(
    val name: String,
    val notes: Int,
    val color: TagColor? = null,
    val icon: TagIcon? = null,
    val alias: String? = null,
)

/**
 * Una nota para sugerir al escribir `[[`: su [title], la carpeta donde está
 * ([folder], vacía en la raíz) y [target], lo que va entre `[[` y `]]`.
 */
data class LinkSuggestion(val title: String, val folder: String, val target: String)

/** Una nota del índice, para mostrarla. [text] es el archivo entero, en NFC. */
data class IndexedNote(val id: String, val path: String, val modified: Long, val text: String) {
    /** El nombre del archivo sin `.md` ni carpetas, como Metalmind. */
    val title: String get() = NoteSearch.title(path)
}

/** Una nota como fila de una lista. El fragmento se calcula al pedirlo y una sola vez. */
class NoteRow internal constructor(val id: String, val path: String, val modified: Long, excerpt: Lazy<String>) {
    val title: String get() = NoteSearch.title(path)

    /** La carpeta donde está, vacía en la raíz. */
    val folder: String get() = path.substringBeforeLast('/', "")

    /** El principio del texto (ver [NoteExcerpt]). */
    val excerpt: String by excerpt
}

/** Inicio: las fijadas que siguen en el vault y las demás recientes. */
class HomeNotes(val pinned: List<NoteRow>, val recent: List<NoteRow>)

/**
 * Lo leído de cada nota del vault: su texto, para buscar y mostrarla, y sus
 * tags, para sugerirlos al escribir `#` y filtrar la búsqueda. Es inmutable:
 * [refresh] devuelve otro índice y solo lee las notas que cambiaron (otra
 * fecha, tamaño o ruta) desde la última vez, así con miles de notas solo la
 * primera pasada las lee todas. Se guarda con [write] en la caché de la app,
 * nunca en el vault.
 */
class VaultIndex private constructor(
    private val files: Map<String, Entry>,
    /** La carpeta de las páginas de tag (05-tags §7). */
    val tagsFolder: String = TAG_PAGES,
) {
    /** Lo de una nota: su texto y cuántas veces aparece cada forma escrita de tag (en NFC). */
    private class Entry(
        val modified: Long,
        val size: Long,
        val path: String,
        val text: String,
        val forms: Map<String, Int>,
    ) {
        /** Lo que hace falta para buscar; se calcula una vez por nota, no en cada búsqueda. */
        val searchable: NoteSearch.Searchable by lazy { NoteSearch.Searchable(path, text, tagKeys) }

        val tagKeys: Set<String> by lazy { forms.keys.mapTo(HashSet(), TagName::key) }

        val excerpt: Lazy<String> = lazy { NoteExcerpt.of(text, NoteSearch.title(path)) }
    }

    /** El tag del que es página la nota de [path] (`tags/<nombre>.md`, sin subcarpetas), o `null`. */
    private fun pageOf(path: String): String? {
        if (path.substringBeforeLast('/', "") != tagsFolder) return null
        return TagName.nfc(NoteSearch.title(path)).takeIf(TagName::isValid)
    }

    /** Sin tags, y sin ser la página de un tag: esas no son del buzón. */
    private fun inInbox(entry: Entry) = entry.forms.isEmpty() && pageOf(entry.path) == null

    /** Lo que dicen las páginas. Con dos del mismo tag, vale la primera en orden de bytes. */
    private val graph: TagGraph by lazy {
        TagGraph(
            files.values.sortedWith(compareBy(TagName.byteOrder) { it.path })
                .mapNotNull { entry -> pageOf(entry.path)?.let { TagPage.of(it, entry.text) } },
        )
    }

    /**
     * El tag que ya se llama [name], con otras mayúsculas o como alias suyo,
     * escrito como se muestra; `null` si no hay ninguno.
     */
    fun knownTag(name: String): String? = tagsByKey[graph.resolve(TagName.key(name))]?.name

    /** La plantilla que pide la página de [tag], también por un alias suyo; `null` si no pide ninguna. */
    fun templateOf(tag: String): String? = graph.pages[graph.resolve(TagName.key(tag))]?.template

    /** Los tags que piden [template], en orden. */
    fun tagsAskingFor(template: String): List<String> = graph.askingFor(template).sortedWith(TagName.byteOrder)

    /** Un tag para personalizarlo; por un alias, el suyo. */
    class TagDetails(
        /** Como se escribe, y como se llamaría su página si no tiene. */
        val name: String,
        /** El id de su página, o `null` si no tiene. */
        val pageId: String?,
        val page: TagPage,
        /** Si los campos de la página se pueden cambiar. */
        val editable: Boolean,
    )

    fun tagDetails(name: String): TagDetails {
        val key = graph.resolve(TagName.key(name))
        val file = files.entries.filter { (_, entry) -> pageOf(entry.path)?.let(TagName::key) == key }
            .minWithOrNull(compareBy(TagName.byteOrder) { it.value.path })
        val shown = tagsByKey[key]?.name ?: name
        return TagDetails(shown, file?.key, graph.pages[key] ?: TagPage(shown), file == null || TagPageEdit.canEdit(file.value.text))
    }

    /** Los nombres de la vuelta que cerrarían estos [parents] de [tag]; vacía si no la hay. */
    fun loopWith(tag: String, parents: List<String>): List<String> =
        graph.loopWith(graph.resolve(TagName.key(tag)), parents.map(TagName::key)).map { tagsByKey[it]?.name ?: it }

    enum class AliasIssue {
        /** Es un tag con página o el alias de otro: no se puede. */
        Taken,

        /** Ya se escribe en notas: pasan a contar como este tag. */
        Absorbs,
    }

    /** Qué pasa si [alias] es otro nombre de [tag], y con cuál tag. */
    fun aliasIssue(alias: String, tag: String): Pair<AliasIssue, String>? {
        val key = graph.resolve(TagName.key(tag))
        val wanted = TagName.key(alias)
        if (wanted == key || graph.resolve(wanted) == key) return null
        graph.aliasTakenBy(wanted, key)?.let { return AliasIssue.Taken to (tagsByKey[it]?.name ?: it) }
        return tagsByKey[wanted]?.takeIf { it.notes > 0 || wanted in graph.parentKeys }?.let { AliasIssue.Absorbs to it.name }
    }

    /** Un `#tag` como está escrito en una nota, con lo que dice su página; `null` si el índice no lo conoce. */
    fun tag(name: String): TagSuggestion? = tagsByKey[graph.resolve(TagName.key(name))]?.shown?.copy(name = name)

    private class Tag(val shown: TagSuggestion, val key: String) {
        val notes: Int get() = shown.notes
        val name: String get() = shown.name
    }

    private val tagsByKey: Map<String, Tag> by lazy { tags.associateBy { it.key } }

    /** Una nota como destino de link: su ruta sin `.md` tal cual y en [linkKey], y su título plegado. */
    private class LinkName(val modified: Long, val path: String, val key: String) {
        val title = path.substringAfterLast('/')
        val folded = NoteSearch.fold(title)
        val foldedPath = NoteSearch.fold(path)
        val depth = path.count { it == '/' }

        /** El destino, calculado la primera vez que se sugiere. */
        var target: String? = null

        /**
         * Si `[[ruta]]` llega a esta nota: sin `[`, `]`, `|`, `#` ni `^` (que
         * cortan el link o el destino), sin espacios en los bordes (se
         * recortan) y sin otro `.md` al final (se quitaría al resolver).
         */
        val writable = path.none { it in "[]|#^" } && path == path.trim() && !path.endsWith(".md", ignoreCase = true)
    }

    val noteCount: Int get() = files.size

    /**
     * De más notas a menos; con las mismas notas, por nombre sin mayúsculas y
     * después tal cual, como el autocompletado de Metalmind (`complete.rs`). Se
     * muestra la forma con más apariciones en el vault, y si empatan la primera
     * en orden de bytes (`Rust` antes que `rust`), como Metalmind (05-tags §6).
     */
    private val tags: List<Tag> by lazy {
        val notes = HashMap<String, Int>()
        val forms = HashMap<String, HashMap<String, Int>>()
        // Un tag con página existe aunque ninguna nota lo lleve, y el nombre de su
        // página cuenta como una forma más. Lo que diga la página no suma.
        for (page in graph.pages.values) {
            notes[page.key] = 0
            forms.getOrPut(page.key, ::HashMap).merge(page.name, 1, Int::plus)
        }
        // Y uno que solo nombra el `parents` de otro, para agruparlos.
        for (key in graph.parentKeys) notes.putIfAbsent(key, 0)
        val lifted = HashMap<String, Set<String>>()
        for (entry in files.values) {
            if (pageOf(entry.path) != null) continue
            // Una nota suma una vez a sus tags y a todos de los que cuelgan.
            val counted = HashSet<String>()
            for ((form, count) in entry.forms) {
                val key = TagName.key(form)
                counted += lifted.getOrPut(key) { graph.ancestors(graph.resolve(key)) }
                if (!graph.isAlias(key)) forms.getOrPut(key, ::HashMap).merge(form, count, Int::plus)
            }
            for (key in counted) notes.merge(key, 1, Int::plus)
        }
        notes.map { (key, count) ->
            val name = forms[key]?.entries
                ?.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy(TagName.byteOrder) { it.key })
                ?.first()?.key ?: graph.parentSpelling(key) ?: key
            val page = graph.pages[key]
            Tag(TagSuggestion(name, count, page?.color, page?.icon), key)
        }.sortedWith(
            compareByDescending<Tag> { it.notes }
                .thenBy(TagName.byteOrder) { it.name.lowercase(Locale.ROOT) }
                .thenBy(TagName.byteOrder) { it.name },
        )
    }

    /**
     * Los tags que siguen a [prefix] (lo escrito tras el `#`), con la misma
     * identidad que los tags: `ru` sugiere `Rust`, y `rs` también si es alias
     * suyo. Primero los que empiezan así, después los que lo contienen; vacío,
     * los más usados.
     */
    fun suggestions(prefix: String, limit: Int = 20): List<TagSuggestion> {
        val key = TagName.key(prefix)
        fun matching(matches: (String) -> Boolean) = tags.asSequence().mapNotNull { tag ->
            if (matches(tag.key)) return@mapNotNull tag to tag.shown
            graph.aliases(tag.key).firstOrNull { matches(TagName.key(it)) }?.let { tag to tag.shown.copy(alias = it) }
        }
        return (matching { it.startsWith(key) } + matching { key in it }).distinctBy { it.first.key }.take(limit).map { it.second }.toList()
    }

    /** Todos los tags con su conteo, de más notas a menos. Un alias no sale aparte: es su tag. */
    fun tags(): List<TagSuggestion> = tags.map { it.shown }

    /** Los colores que dan las páginas, por la clave de cada nombre y de cada alias, para pintar un `#tag` en una nota. */
    fun tagColors(): Map<String, TagColor> = buildMap {
        for (page in graph.pages.values) {
            val color = page.color ?: continue
            for (name in graph.aliases(page.key) + page.name) put(TagName.key(name), color)
        }
    }

    /**
     * Los tags del panel lateral: arriba los que no cuelgan de ninguno y, bajo
     * cada uno de los [open] (por su [TagRow.path]), sus hijos. De más notas a
     * menos en cada nivel.
     */
    fun tagRows(open: Set<String>): List<TagRow> = buildList {
        val order = HashMap<String, Int>().apply { tags.forEachIndexed { n, tag -> put(tag.key, n) } }
        fun branch(tag: Tag, above: List<String>) {
            val path = (above + tag.key).joinToString("/")
            val cycle = tag.key in above
            val children = if (cycle) emptyList() else graph.children(tag.key).mapNotNull(tagsByKey::get)
            val isOpen = if (children.isEmpty()) null else path in open
            add(TagRow(path, tag.shown, above.size, isOpen, cycle))
            if (isOpen == true) for (child in children.sortedBy { order[it.key] }) branch(child, above + tag.key)
        }
        // En una vuelta sin salida ninguno es raíz: salen todos, o desaparecerían.
        for (tag in tags) if (graph.parents(tag.key).isEmpty() || graph.inClosedCycle(tag.key)) branch(tag, emptyList())
    }

    /** El árbol de carpetas con notas. */
    fun folders(): Folder = FolderTree.of(files.values.map { it.path })

    val inboxCount: Int get() = files.values.count(::inInbox)

    /** Todas las notas, de la más reciente a la más vieja; con la misma fecha, por ruta. */
    private val newestFirst: List<Map.Entry<String, Entry>> by lazy {
        files.entries.sortedWith(
            compareByDescending<Map.Entry<String, Entry>> { it.value.modified }
                .thenBy(TagName.byteOrder) { it.value.path },
        )
    }

    private fun row(note: Map.Entry<String, Entry>) =
        NoteRow(note.key, note.value.path, note.value.modified, note.value.excerpt)

    /** Las notas de [source], la más reciente primero. */
    fun notes(source: NoteSource): List<NoteRow> {
        val matches: (Entry) -> Boolean = when (source) {
            NoteSource.Inbox -> ::inInbox
            is NoteSource.Tagged -> graph.expansion(TagName.key(source.name)).let { keys ->
                { note -> note.tagKeys.any(keys::contains) && pageOf(note.path) == null }
            }
            is NoteSource.InFolder ->
                if (source.path.isEmpty()) ({ true }) else ({ note -> note.path.startsWith("${source.path}/") })
        }
        return newestFirst.filter { matches(it.value) }.map(::row)
    }

    /**
     * Las fijadas ([pins], rutas en el orden en que se muestran) y las [limit]
     * más recientes de las demás, sin las páginas de tag: crear un tag no es
     * escribir una nota. Una fijada que ya no está no sale.
     */
    fun home(pins: List<String>, limit: Int = 50): HomeNotes {
        val wanted = pins.toSet()
        val byPath = newestFirst.filter { it.value.path in wanted }.associateBy { it.value.path }
        return HomeNotes(
            pinned = pins.mapNotNull(byPath::get).map(::row),
            recent = newestFirst.asSequence().filter { it.value.path !in wanted && pageOf(it.value.path) == null }.take(limit).map(::row).toList(),
        )
    }

    /** Las notas como destino de link, de la más reciente a la más vieja. */
    private val linkNames: List<LinkName> by lazy {
        files.values
            .map { val path = TagName.nfc(stripMd(it.path)); LinkName(it.modified, path, linkKey(path)) }
            .filter { it.writable }
            .sortedWith(compareByDescending<LinkName> { it.modified }.thenBy { it.path })
    }

    /** Las de [linkNames] por nombre sin mayúsculas, para ver si un destino empata. */
    private val linksByName: Map<String, List<LinkName>> by lazy {
        linkNames.groupBy { it.key.substringAfterLast('/') }
    }

    /**
     * Las notas para un `[[link]]` que sigue con [prefix] (lo escrito tras el
     * `[[`), sin distinguir mayúsculas ni acentos: primero las que empiezan
     * así, después las que lo tienen en el nombre y al final en la ruta
     * (`proyectos/ru` encuentra `proyectos/rust`); en cada grupo, la más
     * reciente primero. Vacío, las últimas que cambiaron. Las notas que un
     * `[[link]]` no puede nombrar (ver [LinkName.writable]) no salen.
     */
    fun linkSuggestions(prefix: String, limit: Int = 20): List<LinkSuggestion> {
        val wanted = NoteSearch.fold(TagName.nfc(prefix.trim()))
        val starts = ArrayList<LinkName>()
        val inTitle = ArrayList<LinkName>()
        val inPath = ArrayList<LinkName>()
        // Una sola pasada, que para en cuanto hay [limit] que empiezan así.
        for (note in linkNames) {
            when {
                note.folded.startsWith(wanted) -> starts += note
                wanted in note.folded -> inTitle += note
                wanted in note.foldedPath -> inPath += note
            }
            if (starts.size >= limit) break
        }
        return (starts + inTitle + inPath).take(limit).map { note ->
            LinkSuggestion(note.title, note.path.substringBeforeLast('/', ""), note.target ?: target(note).also { note.target = it })
        }
    }

    /**
     * Lo más corto que lleva a [note] desde una nota en la raíz de la carpeta,
     * como el autocompletado de Metalmind (`links/complete.rs`): el nombre si
     * no empata con otro, si no la ruta con las carpetas que hagan falta.
     * Empatar es que otra nota con ese final de ruta esté a la misma
     * profundidad o menos; entre las igual de hondas gana la única escrita
     * igual, como `resolve_name` de Metalmind.
     */
    private fun target(note: LinkName): String {
        val parts = note.path.split('/')
        val sameName = linksByName[note.key.substringAfterLast('/')].orEmpty()
        for (n in 1..parts.size) {
            val candidate = parts.subList(parts.size - n, parts.size).joinToString("/")
            val key = linkKey(candidate)
            val matching = sameName.filter { it.key == key || it.key.endsWith("/$key") }
            val shallowest = matching.minOf { it.depth }
            val tied = matching.filter { it.depth == shallowest }
            if (tied.size == 1 && tied[0] === note) return candidate
            val exact = tied.filter { it.path == candidate || it.path.endsWith("/$candidate") }
            if (exact.size == 1 && exact[0] === note) return candidate
        }
        return note.path
    }

    /**
     * Las notas que coinciden con [query] (ver [NoteSearch]), las mejores
     * primero. Con un `#tag` son las mismas que en su lista: sin páginas de tag.
     */
    fun search(query: String, limit: Int = 50): List<SearchHit> {
        val parsed = NoteSearch.parse(query)
        return NoteSearch.search(
            files.entries.filter { parsed.tags.isEmpty() || pageOf(it.value.path) == null }
                .map { (id, entry) -> NoteSearch.Candidate(id, entry.modified, entry.searchable) },
            parsed,
            limit,
            graph::expansion,
        )
    }

    /** Sin la nota [id], antes de volver a leer el vault. */
    fun without(id: String): VaultIndex = if (id in files) VaultIndex(files - id, tagsFolder) else this

    fun note(id: String): IndexedNote? = files[id]?.let { IndexedNote(id, it.path, it.modified, it.text) }

    /**
     * La nota a la que lleva un `[[link]]`: sin el `#encabezado`, con o sin
     * `.md`, por nombre o por ruta (`[[rust]]` o `[[proyectos/rust]]`) y sin
     * distinguir mayúsculas. Si hay varias con ese nombre, la de ruta más
     * corta, como Obsidian; entre las igual de cortas, la escrita igual y luego
     * la que está junto a [from], la ruta de la nota que tiene el link, como
     * Metalmind. Con `./` o `../` es desde la carpeta de [from], y con `/`,
     * desde la raíz: ahí no vale otra con el mismo nombre.
     */
    fun resolve(target: String, from: String = ""): IndexedNote? = resolveId(target, folderOf(from))?.let(::note)

    private fun folderOf(path: String) = TagName.nfc(path).substringBeforeLast('/', "")

    /** Una nota como la busca [resolve]: su ruta sin `.md`, tal cual y en [linkKey]. */
    private class Destination(val id: String, val file: String, val path: String, val key: String) {
        val depth = file.count { it == '/' }
    }

    /** Todas, por nombre: lo último de su ruta y de lo que dice el link es lo mismo. */
    private val destinations: Map<String, List<Destination>> by lazy {
        files.map { (id, entry) ->
            val path = TagName.nfc(stripMd(entry.path))
            Destination(id, entry.path, path, linkKey(path))
        }.groupBy { it.key.substringAfterLast('/') }
    }

    private fun resolveId(target: String, folder: String): String? {
        val link = TagName.nfc(target.substringBefore('#').substringBefore('^').trim().removeSuffix(".md"))
        val rooted = link.startsWith("/") || link.startsWith("./") || link.startsWith("../")
        val written = VaultFiles.absolute(link, folder) ?: return null
        val wanted = linkKey(written)
        if (wanted.isEmpty()) return null
        return destinations[wanted.substringAfterLast('/')].orEmpty()
            .filter { it.key == wanted || !rooted && it.key.endsWith("/$wanted") }
            .minWithOrNull(
                compareBy<Destination> { it.depth }
                    .thenBy { it.path != written && !it.path.endsWith("/$written") }
                    .thenBy { it.path.substringBeforeLast('/', "") != folder }
                    .thenBy { it.file },
            )?.id
    }

    /** Los de cada nota que ya se pidieron: el índice no cambia, así que siguen valiendo. */
    private val foundBacklinks = ConcurrentHashMap<String, List<Backlink>>()

    /** [backlinks] si ya se buscaron, sin esperar. */
    fun knownBacklinks(id: String): List<Backlink>? = foundBacklinks[id]

    /**
     * Las notas con algún link que lleva a la nota [id] según [resolve], la más
     * reciente primero, y los renglones donde lo hacen. Cuentan los links que
     * se tocan al leer: los de código, comentarios y frontmatter no, ni los de la
     * nota a sí misma. Lee las notas que la nombran, así que va fuera del hilo
     * principal; [check] corre entre una y otra para poder cancelar.
     */
    fun backlinks(id: String, check: () -> Unit = {}): List<Backlink> {
        foundBacklinks[id]?.let { return it }
        val note = files[id] ?: return emptyList()
        val name = TagName.nfc(NoteSearch.title(note.path))
        // Por carpeta: el mismo link puede llevar a otra nota.
        val leadsHere = HashMap<Pair<String, String>, Boolean>()
        val found = ArrayList<Backlink>()
        for ((other, entry) in newestFirst) {
            check()
            if (other == id || !mayLink(entry.text, name)) continue
            val folder = folderOf(entry.path)
            val lines = NoteMarkdown.parse(entry.text).lines().mapNotNull { line ->
                val links = line.spans.filter { it is NoteLink && leadsHere.getOrPut(folder to it.target) { resolveId(it.target, folder) == id } }
                if (links.isEmpty()) null else BacklinkLine.of(line.text, links.map { it.start until it.end })
            }.toList()
            if (lines.isNotEmpty()) found += Backlink(other, entry.path, lines)
        }
        foundBacklinks[id] = found
        return found
    }

    /** Si vale la pena leer [text] buscando un link a [name]: lo nombra, o puede hacerlo con `%20`. */
    private fun mayLink(text: String, name: String): Boolean {
        val markdown = "](" in text
        return ((markdown || "[[" in text) && text.contains(name, ignoreCase = true)) || (markdown && '%' in text)
    }

    private fun linkKey(s: String) = TagName.nfc(s).lowercase(Locale.ROOT)

    private fun stripMd(path: String) = if (path.endsWith(".md", ignoreCase = true)) path.dropLast(3) else path

    /**
     * El índice de las notas de [listing]: las que no cambiaron salen de este,
     * las nuevas o cambiadas se leen con [read] (`null` si no se pudo: se
     * vuelve a intentar la próxima vez) y las que ya no están se olvidan.
     */
    fun refresh(listing: List<NoteFile>, read: (NoteFile) -> String?): VaultIndex = refresh(listing, tagsFolder, read)

    /** Lo mismo, con las páginas de tag en [tagsFolder]. */
    fun refresh(listing: List<NoteFile>, tagsFolder: String, read: (NoteFile) -> String?): VaultIndex {
        var changed = listing.size != files.size || tagsFolder != this.tagsFolder
        val next = HashMap<String, Entry>(listing.size)
        for (file in listing) {
            val old = files[file.id]
            if (old != null && old.modified == file.modified && old.size == file.size && old.path == file.path) {
                next[file.id] = old
                continue
            }
            changed = true
            val text = TagName.nfc(read(file) ?: continue)
            val forms = HashMap<String, Int>()
            for (tag in TagScanner.tags(text)) forms.merge(tag, 1, Int::plus)
            next[file.id] = Entry(file.modified, file.size, file.path, text, forms)
        }
        return if (changed) VaultIndex(next, tagsFolder) else this
    }

    fun write(output: OutputStream) {
        val out = DataOutputStream(output.buffered())
        out.writeInt(FORMAT)
        out.writeUTF(tagsFolder)
        out.writeInt(files.size)
        for ((id, entry) in files) {
            out.writeUTF(id)
            out.writeLong(entry.modified)
            out.writeLong(entry.size)
            out.writeUTF(entry.path)
            // writeUTF no pasa de 64 KB: el texto va como bytes con su largo.
            val text = entry.text.toByteArray(Charsets.UTF_8)
            out.writeInt(text.size)
            out.write(text)
            out.writeInt(entry.forms.size)
            for ((form, count) in entry.forms) {
                out.writeUTF(form)
                out.writeInt(count)
            }
        }
        out.flush()
    }

    companion object {
        /** Sube si cambia el formato o lo que cuenta como tag: la caché vieja se descarta. */
        private const val FORMAT = 3

        /** El de antes de guardar la carpeta de tags: se aprovecha. */
        private const val WITHOUT_TAGS_FOLDER = 2

        /** Más que el límite de lo que se lee de una nota: un largo mayor es basura. */
        private const val MAX_TEXT_BYTES = 8 * 1024 * 1024

        /** `tags_folder` si el vault no dice otra. */
        const val TAG_PAGES = "tags"

        val EMPTY = VaultIndex(emptyMap())

        /** La caché de [write]; vacío si es de otro formato o está rota (truncada, con basura). */
        fun read(input: InputStream): VaultIndex = try {
            val data = DataInputStream(input.buffered())
            val format = data.readInt()
            if (format != FORMAT && format != WITHOUT_TAGS_FOLDER) {
                EMPTY
            } else {
                val tagsFolder = if (format == FORMAT) data.readUTF() else TAG_PAGES
                val count = data.readInt()
                val files = HashMap<String, Entry>(count)
                repeat(count) {
                    val id = data.readUTF()
                    val modified = data.readLong()
                    val size = data.readLong()
                    val path = data.readUTF()
                    val length = data.readInt()
                    if (length !in 0..MAX_TEXT_BYTES) throw IOException("texto de $length bytes")
                    val text = ByteArray(length).also(data::readFully).toString(Charsets.UTF_8)
                    val forms = HashMap<String, Int>()
                    repeat(data.readInt()) { forms[data.readUTF()] = data.readInt() }
                    files[id] = Entry(modified, size, path, text, forms)
                }
                VaultIndex(files, tagsFolder)
            }
        } catch (_: IOException) {
            EMPTY
        } catch (_: RuntimeException) {
            // Un conteo negativo o enorme: IllegalArgumentException, NegativeArraySizeException…
            EMPTY
        } catch (_: OutOfMemoryError) {
            EMPTY
        }
    }
}
