package io.github.alexglezfelix.metalmind.core

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NoteTrashTest {
    /**
     * El vault en memoria, con lo que hace el almacenamiento de Android: no
     * distingue mayúsculas, no pisa, y mover o renombrar es de una vez. [step]
     * corre antes y después de cada cosa, y al escribir una copia, a la mitad.
     */
    private class Vault(vararg files: Pair<String, String>, val moves: Boolean = true, val renames: Boolean = true) : TrashFiles {
        val files = sortedMapOf<String, ByteArray>().apply { for ((path, text) in files) put(path, text.toByteArray()) }
        val folders = sortedSetOf<String>()
        val log = ArrayList<String>()
        var step: (String) -> Unit = {}

        init {
            for (path in this.files.keys) addFolders(parent(path))
        }

        fun text(path: String) = files[path]?.let { String(it) }
        fun put(path: String, text: String) {
            addFolders(parent(path))
            files[path] = text.toByteArray()
        }

        private fun addFolders(folder: String) {
            var at = folder
            while (at.isNotEmpty()) {
                folders += at
                at = parent(at)
            }
        }

        private fun parent(path: String) = path.substringBeforeLast('/', "")
        private fun name(path: String) = path.substringAfterLast('/')
        private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
        private fun exists(path: String) = (files.keys + folders).any { it.equals(path, ignoreCase = true) }

        private fun <T> op(name: String, action: () -> T): T {
            log += name
            step("antes de $name")
            return action().also { step("después de $name") }
        }

        override fun read(path: String) = op("leer $path") { files[path]?.copyOf() }
        override fun names(folder: String) = op("listar $folder") { (files.keys + folders).filter { parent(it) == folder && it.isNotEmpty() }.map(::name) }
        override fun ensureFolder(folder: String) = op("carpeta $folder") {
            if (folder in files) throw IOException("$folder es un archivo")
            addFolders(folder)
        }

        override fun newFolder(inside: String, name: String) = op("carpeta nueva $name") {
            generateSequence(0) { it + 1 }.map { join(inside, if (it == 0) name else "$name ($it)") }.first { !exists(it) }.also { addFolders(it) }
        }

        override fun move(path: String, folder: String) = op("mover $path a $folder") {
            if (moves) relocate(path, join(folder, name(path))) else null
        }

        override fun rename(path: String, name: String) = op("renombrar $path a $name") {
            if (renames) relocate(path, join(parent(path), name)) else null
        }

        private fun relocate(from: String, to: String): String {
            if (exists(to)) throw IOException("ya existe $to")
            if (parent(to).isNotEmpty() && parent(to) !in folders) throw IOException("no hay carpeta para $to")
            files[to] = files.remove(from) ?: throw IOException("no está $from")
            return to
        }

        override fun create(path: String, bytes: ByteArray) = op("crear $path") {
            if (exists(path)) return@op false
            files[path] = ByteArray(0)
            try {
                step("creada $path")
                files[path] = bytes.copyOf(bytes.size / 2)
                step("a la mitad $path")
                files[path] = bytes.copyOf()
            } catch (e: IOException) {
                files -= path
                throw e
            }
            true
        }

        override fun delete(path: String) = op("borrar $path") {
            files.remove(path) ?: throw IOException("no está $path")
            Unit
        }

        override fun removeEmpty(folder: String) = op("quitar $folder") {
            if ((files.keys + folders).none { parent(it) == folder }) folders -= folder
        }
    }

    private fun Vault.send(path: String) = NoteTrash(this).let { it.send(path, it.look(path)!!) }
    private fun Vault.sent(path: String) = assertIs<TrashResult.Sent>(send(path)).note
    private fun Vault.restore(note: TrashedNote) = NoteTrash(this).restore(note)

    @Test
    fun `la nota va suelta a la papelera, tal cual, y vuelve a su carpeta`() {
        val vault = Vault("proyectos/rust/nota.md" to "\uFEFFcancio\u0301n\r\n", "otra.md" to "otra")
        val note = vault.sent("proyectos/rust/nota.md")
        assertEquals(TrashedNote("proyectos/rust/nota.md", ".trash/nota.md"), note)
        assertEquals(setOf(".trash/nota.md", "otra.md"), vault.files.keys.toSet())
        assertEquals("\uFEFFcancio\u0301n\r\n", vault.text(".trash/nota.md"))

        assertEquals(RestoreResult.Restored("proyectos/rust/nota.md"), vault.restore(note))
        assertEquals(setOf("proyectos/rust/nota.md", "otra.md"), vault.files.keys.toSet())
        assertEquals("\uFEFFcancio\u0301n\r\n", vault.text("proyectos/rust/nota.md"))
    }

    @Test
    fun `con el nombre ocupado lleva un número, como en el escritorio, y no pisa ninguna`() {
        for (moves in listOf(true, false)) {
            val vault = Vault("a.md" to "1", "sub/a.md" to "2", "hondo/sub/A.md" to "3", moves = moves)
            val sent = listOf("a.md", "sub/a.md", "hondo/sub/A.md").map { vault.sent(it) }
            assertEquals(listOf(".trash/a.md", ".trash/a 1.md", ".trash/A 2.md"), sent.map { it.at })
            assertEquals(listOf("1", "2", "3"), sent.map { vault.text(it.at) })
            assertEquals(3, vault.files.size)
            // Sin la carpeta de paso.
            assertEquals(setOf(".trash", "hondo", "hondo/sub", "sub"), vault.folders.toSet())

            // Y cada una vuelve con su nombre.
            for (note in sent) assertEquals(RestoreResult.Restored(note.path), vault.restore(note))
            assertEquals(mapOf("a.md" to "1", "hondo/sub/A.md" to "3", "sub/a.md" to "2"), vault.files.mapValues { String(it.value) })
            assertEquals(setOf(".trash", "hondo", "hondo/sub", "sub"), vault.folders.toSet())
        }
    }

    @Test
    fun `el número va antes de la extensión`() {
        assertEquals("nota.md", NoteTrash.trashName("nota.md", 0))
        assertEquals("nota 2.md", NoteTrash.trashName("nota.md", 2))
        assertEquals("v1.2 1.md", NoteTrash.trashName("v1.2.md", 1))
        assertEquals("sin extensión 1", NoteTrash.trashName("sin extensión", 1))
        assertEquals(".oculta 1", NoteTrash.trashName(".oculta", 1))
    }

    @Test
    fun `el nombre se compara también con el acento suelto`() {
        val vault = Vault(".trash/canci\u00F3n.md" to "vieja", "cancio\u0301n.md" to "nueva")
        assertEquals(".trash/cancio\u0301n 1.md", vault.sent("cancio\u0301n.md").at)
        assertEquals("vieja", vault.text(".trash/canci\u00F3n.md"))
    }

    @Test
    fun `si cambió desde que se preguntó, se queda`() {
        for (moves in listOf(true, false)) {
            val vault = Vault("a.md" to "vista", moves = moves)
            val trash = NoteTrash(vault)
            val seen = trash.look("a.md")!!
            vault.put("a.md", "cambiada")
            assertEquals(TrashResult.Changed, trash.send("a.md", seen))
            assertEquals(mapOf("a.md" to "cambiada"), vault.files.mapValues { String(it.value) })
        }
    }

    @Test
    fun `si ya no está, lo dice`() {
        val vault = Vault("a.md" to "x")
        val trash = NoteTrash(vault)
        val seen = trash.look("a.md")!!
        vault.files -= "a.md"
        assertEquals(TrashResult.Gone, trash.send("a.md", seen))
        assertEquals(null, trash.look("a.md"))
    }

    @Test
    fun `deshacer no pisa la que ya esté en su sitio`() {
        for (moves in listOf(true, false)) for (busy in listOf("sub/a.md", "sub/A.md")) {
            val vault = Vault("sub/a.md" to "mía", moves = moves)
            val note = vault.sent("sub/a.md")
            vault.put(busy, "de otro equipo")
            assertEquals(RestoreResult.Occupied(note), vault.restore(note))
            assertEquals(mapOf(".trash/a.md" to "mía", busy to "de otro equipo"), vault.files.mapValues { String(it.value) })
        }
    }

    @Test
    fun `deshacer crea la carpeta si ya no está`() {
        val vault = Vault("sub/hondo/a.md" to "x")
        val note = vault.sent("sub/hondo/a.md")
        vault.folders.removeAll(setOf("sub", "sub/hondo"))
        assertEquals(RestoreResult.Restored("sub/hondo/a.md"), vault.restore(note))
        assertEquals("x", vault.text("sub/hondo/a.md"))
    }

    @Test
    fun `si la vaciaron, deshacer lo dice`() {
        val vault = Vault("a.md" to "x")
        val note = vault.sent("a.md")
        vault.files.clear()
        assertEquals(RestoreResult.Gone, vault.restore(note))
    }

    @Test
    fun `un archivo llamado como la papelera no se toca`() {
        val vault = Vault(".trash" to "no soy carpeta", "a.md" to "x")
        assertFailsWith<IOException> { vault.send("a.md") }
        assertEquals(mapOf(".trash" to "no soy carpeta", "a.md" to "x"), vault.files.mapValues { String(it.value) })
    }

    @Test
    fun `si no se puede mover, solo borra tras comprobar la copia`() {
        val vault = Vault("a.md" to "completa", moves = false)
        // La copia queda corta sin que nadie avise.
        vault.step = { if (it == "después de crear .trash/a.md") vault.files[".trash/a.md"] = "comp".toByteArray() }
        assertFailsWith<IOException> { vault.send("a.md") }
        assertEquals(mapOf("a.md" to "completa"), vault.files.mapValues { String(it.value) })
        assertTrue(vault.log.none { it == "borrar a.md" })
    }

    @Test
    fun `si se puede mover pero falla, no lo intenta copiando y borrando`() {
        for (busy in listOf(true, false)) {
            val vault = if (busy) Vault("a.md" to "x", ".trash/a.md" to "vieja") else Vault("a.md" to "x")
            val before = vault.files.mapValues { String(it.value) }
            vault.step = { if (it.startsWith("antes de mover")) throw IOException("falla") }
            assertFailsWith<IOException> { vault.send("a.md") }
            assertEquals(before, vault.files.mapValues { String(it.value) })
            assertEquals(setOf(".trash"), vault.folders.toSet())
            assertTrue(vault.log.none { it.startsWith("crear") || it.startsWith("borrar") })
        }
    }

    @Test
    fun `si no se puede renombrar, se queda en la carpeta de paso y también vuelve`() {
        val vault = Vault(".trash/a.md" to "vieja", "a.md" to "nueva", renames = false)
        val note = vault.sent("a.md")
        assertEquals(".trash/moviendo/a.md", note.at)
        assertEquals(RestoreResult.Restored("a.md"), vault.restore(note))
        assertEquals(mapOf(".trash/a.md" to "vieja", "a.md" to "nueva"), vault.files.mapValues { String(it.value) })
        assertEquals(setOf(".trash"), vault.folders.toSet())
    }

    private class Case(val name: String, val moves: Boolean, val renames: Boolean, val busy: Boolean)

    private val cases = buildList {
        for (moves in listOf(true, false)) for (renames in listOf(true, false)) for (busy in listOf(true, false)) {
            add(Case("mueve=$moves renombra=$renames ocupado=$busy", moves, renames, busy))
        }
    }

    private fun vault(case: Case) = Vault(
        *listOfNotNull("sub/a.md" to MINE, "sub/otra.md" to "otra", (".trash/a.md" to "vieja").takeIf { case.busy }).toTypedArray(),
        moves = case.moves,
        renames = case.renames,
    )

    /** La nota está entera en algún sitio, lo demás no se tocó y no hay nada que no se sepa de dónde salió. */
    private fun Vault.nothingLost(case: Case, at: String) {
        assertTrue(files.values.any { String(it) == MINE }, "$at: se perdió; queda ${files.mapValues { String(it.value) }}")
        assertEquals("otra", text("sub/otra.md"), at)
        if (case.busy) assertEquals("vieja", text(".trash/a.md"), at)
        for ((path, bytes) in files) if (path !in setOf("sub/otra.md", ".trash/a.md".takeIf { case.busy })) {
            assertTrue(MINE.startsWith(String(bytes)), "$at: $path dice ${String(bytes)}")
        }
    }

    /** Corre [action] fallando en cada paso con [error], hasta que ya no quede ninguno; [check] mira cómo quedó. */
    private fun everyStep(start: () -> Vault, error: () -> Throwable, action: (Vault) -> Unit, check: (Vault, String, Boolean) -> Unit) {
        var at = 0
        while (true) {
            val vault = start()
            var n = 0
            var failed: String? = null
            vault.step = { if (n++ == at) { failed = it; throw error() } }
            var threw = false
            try {
                action(vault)
            } catch (_: Killed) {
                threw = true
            } catch (_: IOException) {
                threw = true
            }
            vault.step = {}
            check(vault, "paso $at, ${failed ?: "ninguno"}", threw)
            if (failed == null) return
            at++
        }
    }

    @Test
    fun `si la app muere en cualquier paso, la nota sigue entera`() {
        for (case in cases) {
            val seen = NoteVersion.of(MINE.toByteArray())
            everyStep({ vault(case) }, ::Killed, { NoteTrash(it).send("sub/a.md", seen) }) { vault, at, _ -> vault.nothingLost(case, "mandar, ${case.name}, $at") }
            var note = TrashedNote("", "")
            everyStep({ vault(case).also { note = it.sent("sub/a.md") } }, ::Killed, { it.restore(note) }) { vault, at, _ ->
                vault.nothingLost(case, "regresar, ${case.name}, $at")
            }
        }
    }

    @Test
    fun `con el vault moviéndose de una vez, al morir nunca queda a medias ni repetida`() {
        for (case in cases.filter { it.moves }) {
            val seen = NoteVersion.of(MINE.toByteArray())
            fun Vault.once(at: String) = assertEquals(1, files.values.count { String(it) == MINE }, at)
            everyStep({ vault(case) }, ::Killed, { NoteTrash(it).send("sub/a.md", seen) }) { vault, at, _ -> vault.once("mandar, ${case.name}, $at") }
            if (!case.renames) continue
            var note = TrashedNote("", "")
            everyStep({ vault(case).also { note = it.sent("sub/a.md") } }, ::Killed, { it.restore(note) }) { vault, at, _ -> vault.once("regresar, ${case.name}, $at") }
        }
    }

    @Test
    fun `si algo falla en cualquier paso, la nota sigue entera y se dice dónde`() {
        for (case in cases) {
            val seen = NoteVersion.of(MINE.toByteArray())
            var result: TrashResult? = null
            everyStep({ vault(case).also { result = null } }, { IOException("falla") }, { result = NoteTrash(it).send("sub/a.md", seen) }) { vault, at, threw ->
                val where = "mandar, ${case.name}, $at"
                vault.nothingLost(case, where)
                val sent = result as? TrashResult.Sent
                if (sent != null) {
                    assertEquals(MINE, vault.text(sent.note.at), where)
                    assertEquals(null, vault.text("sub/a.md"), where)
                } else {
                    // Un solo fallo siempre se puede aclarar: si no se mandó, ahí sigue.
                    assertTrue(threw, "$where: $result")
                    assertEquals(MINE, vault.text("sub/a.md"), where)
                    // Ni una copia de más: quitarla o la carpeta de paso no pudo fallar también.
                    assertEquals(1, vault.files.values.count { String(it) == MINE }, where)
                }
            }
            var note = TrashedNote("", "")
            var back: RestoreResult? = null
            everyStep({ vault(case).also { note = it.sent("sub/a.md") } }, { IOException("falla") }, { back = it.restore(note) }) { vault, at, threw ->
                val where = "regresar, ${case.name}, $at"
                vault.nothingLost(case, where)
                assertTrue(!threw, where)
                when (val result = back!!) {
                    is RestoreResult.Restored -> assertEquals(MINE, vault.text(result.path), where)
                    is RestoreResult.Failed -> {
                        assertEquals(MINE, vault.text(result.note.at), where)
                        // Y otra vez, ya sin fallos, vuelve.
                        assertEquals(RestoreResult.Restored("sub/a.md"), vault.restore(result.note), where)
                    }
                    else -> throw AssertionError("$where: $result")
                }
            }
        }
    }

    /** Otro programa, como Syncthing, pone su versión en cada paso. */
    @Test
    fun `si llega otra versión en medio, tampoco se pierde`() {
        for (case in cases) {
            val seen = NoteVersion.of(MINE.toByteArray())
            var at = 0
            while (true) {
                val vault = vault(case)
                var n = 0
                var arrived: String? = null
                vault.step = { if (n++ == at) { arrived = it; vault.put("sub/a.md", REMOTE) } }
                val result = NoteTrash(vault).send("sub/a.md", seen)
                vault.step = {}
                val moment = arrived ?: break
                // Donde no se puede mover, entre la última lectura y borrar queda un instante (docs/edicion.md).
                val blind = moment == "antes de borrar sub/a.md" ||
                    moment == "después de leer sub/a.md" && vault.log.count { it == "leer sub/a.md" } == 2 && !case.moves
                if (!blind) {
                    val where = "${case.name}, paso $at, $moment: $result, ${vault.files.mapValues { String(it.value) }}"
                    assertTrue(vault.files.values.any { String(it) == REMOTE }, where)
                    if (result == TrashResult.Changed) assertEquals(REMOTE, vault.text("sub/a.md"), where)
                    if (result is TrashResult.Sent) assertTrue(vault.text(result.note.at) in setOf(MINE, REMOTE), where)
                    if (case.busy) assertEquals("vieja", vault.text(".trash/a.md"), where)
                }
                at++
            }
        }
    }

    @Test
    fun `si llega otra a su sitio mientras vuelve, no se pisa`() {
        for (case in cases) {
            var at = 0
            while (true) {
                val vault = vault(case)
                val note = vault.sent("sub/a.md")
                var n = 0
                var arrived: String? = null
                vault.step = { if (n++ == at && "sub/a.md" !in vault.files) { arrived = it; vault.put("sub/a.md", REMOTE) } }
                val result = NoteTrash(vault).restore(note)
                vault.step = {}
                if (n <= at) break
                val where = "${case.name}, paso $at, $arrived: $result, ${vault.files.mapValues { String(it.value) }}"
                assertTrue(vault.files.values.any { String(it) == MINE }, where)
                if (arrived != null) assertEquals(REMOTE, vault.text("sub/a.md"), where)
                at++
            }
        }
    }

    @Test
    fun `la nota guarda todos sus bytes, también si no es texto`() {
        val bytes = ByteArray(5 * 1024 * 1024) { (it * 31).toByte() }
        for (moves in listOf(true, false)) {
            val vault = Vault(moves = moves)
            vault.files["grande.md"] = bytes
            val note = vault.sent("grande.md")
            assertContentEquals(bytes, vault.files[note.at])
        }
    }

    private companion object {
        const val MINE = "lo que dice la nota\n"
        const val REMOTE = "la versión del otro equipo\n"
    }
}
