package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BacklinksTest {
    /** `ruta` a texto; la primera es la más vieja. */
    private fun index(vararg notes: Pair<String, String>): VaultIndex {
        val texts = notes.toMap()
        return VaultIndex.EMPTY.refresh(notes.mapIndexed { n, (path, _) -> NoteFile(path, n.toLong(), 1) }) { texts[it.path] }
    }

    private fun VaultIndex.linking(id: String) = backlinks(id).associate { link -> link.path to link.lines.map { it.text } }

    @Test
    fun `quién enlaza y en qué renglón`() {
        val index = index(
            "rust.md" to "# Rust",
            "a/uno.md" to "Nada\n- ver **[[rust|el lenguaje]]** ya\ny [[Rust]] y [[RUST#Hilos]]\n",
            "dos.md" to "---\ntags: [x]\n---\n| a | b |\n|---|---|\n| x | [md](../notas/rust.md) |",
            "tres.md" to "rust sin link, [[otra]] y `[[rust]]` en código %%[[rust]]%%",
        )
        val links = index.backlinks("rust.md")
        // La más reciente primero, y los renglones como se leen.
        assertEquals(listOf("a/uno.md"), links.map { it.path })
        assertEquals(listOf("ver el lenguaje ya", "y Rust y RUST#Hilos"), links.single().lines.map { it.text })
        assertEquals("uno" to "a", links.single().title to links.single().folder)
        val (first, second) = links.single().lines
        assertEquals(listOf("el lenguaje"), first.links.map { first.text.substring(it) })
        assertEquals(2, second.links.size)
    }

    @Test
    fun `las mismas reglas que al tocar un link`() {
        val index = index(
            "rust.md" to "",
            "proyectos/rust.md" to "",
            "por-nombre.md" to "[[rust]]",
            "por-ruta.md" to "[[proyectos/rust]]",
            "markdown.md" to "[x](proyectos/rust.md) y [y](mi%20nota.md)",
            "mi nota.md" to "[[mi nota]] se enlaza sola",
            "embebida.md" to "| ![[mi nota]] |\n|---|",
        )
        assertEquals(setOf("por-nombre.md"), index.linking("rust.md").keys)
        assertEquals(setOf("por-ruta.md", "markdown.md"), index.linking("proyectos/rust.md").keys)
        assertEquals(setOf("markdown.md", "embebida.md"), index.linking("mi nota.md").keys)
        // Y siempre lo mismo que resuelve cada link.
        for (id in listOf("rust.md", "proyectos/rust.md", "mi nota.md")) {
            for (link in index.backlinks(id)) {
                val targets = NoteMarkdown.parse(index.note(link.id)!!.text).lines()
                    .flatMap { it.spans }.filterIsInstance<NoteLink>().map { it.target }
                assertTrue(targets.any { index.resolve(it)?.id == id })
            }
        }
    }

    @Test
    fun `acentos, NFD y mayúsculas`() {
        val index = index("Cancio\u0301n.md" to "", "a.md" to "[[CANCIÓN]]", "b.md" to "[[cancion]]")
        assertEquals(setOf("a.md"), index.linking("Cancio\u0301n.md").keys)
    }

    @Test
    fun `un renglón larguísimo se corta alrededor del link`() {
        val text = "palabra ".repeat(100) + "[[rust]] " + "🎉".repeat(300)
        val line = index("rust.md" to "", "a.md" to text).backlinks("rust.md").single().lines.single()
        assertEquals(listOf("rust"), line.links.map { line.text.substring(it) })
        assertTrue(line.text.startsWith("…palabra") && line.text.endsWith("🎉…"), line.text)
        assertTrue(line.text.length <= 182)
        // Sin espacios donde cortar, y con el link al final.
        val glued = index("rust.md" to "", "a.md" to "🎉".repeat(300) + "[[rust]]").backlinks("rust.md").single().lines.single()
        assertEquals(listOf("rust"), glued.links.map { glued.text.substring(it) })
        assertTrue(!glued.text[1].isLowSurrogate())
    }

    @Test
    fun `se buscan una vez por índice`() {
        val index = index("rust.md" to "", "a.md" to "[[rust]]")
        assertNull(index.knownBacklinks("rust.md"))
        val links = index.backlinks("rust.md")
        assertSame(links, index.knownBacklinks("rust.md"))
        assertSame(links, index.backlinks("rust.md"))
        assertEquals(emptyList(), index.backlinks("no está"))
    }

    @Test
    fun `se puede cancelar`() {
        val index = index("rust.md" to "", "a.md" to "[[rust]]", "b.md" to "[[rust]]")
        assertFailsWith<IllegalStateException> { index.backlinks("rust.md") { error("cancelado") } }
        assertNull(index.knownBacklinks("rust.md"))
    }

    @Test
    fun `con tres mil notas`() {
        val body = "Texto de relleno con **marcas** y [[nota-0002]] y #tag.\n".repeat(40)
        val notes = Array(3000) { n -> "c${n % 30}/nota-%04d.md".format(n) to "# Nota\n[[nota-0001]]\n$body" }
        val index = index(*notes)
        val started = System.nanoTime()
        // El peor caso: todas la nombran y hay que leerlas todas.
        assertEquals(2999, index.backlinks("c1/nota-0001.md").size)
        val all = (System.nanoTime() - started) / 1_000_000
        val few = System.nanoTime()
        assertEquals(0, index.backlinks("c3/nota-0003.md").size)
        val none = (System.nanoTime() - few) / 1_000_000
        println("backlinks con 3000 notas: todas $all ms, ninguna $none ms")
        assertTrue(all < 10_000 && none < 2_000, "$all ms, $none ms")
    }

    // Los de la cuarta revisión: un link relativo lleva a la de su carpeta, y no a otra del mismo nombre.

    private fun vault(vararg notes: Pair<String, String>): VaultIndex {
        val texts = notes.toMap()
        return VaultIndex.EMPTY.refresh(notes.mapIndexed { n, (path, _) -> NoteFile(path, n.toLong(), 1) }) { texts[it.path] }
    }

    @Test
    fun `un link relativo es desde la carpeta de su nota`() {
        val index = vault("plan.md" to "", "a/plan.md" to "", "a/indice.md" to "[Plan](./plan.md)", "a/b/x.md" to "[[../plan]] y [Plan](../../plan.md)")
        assertEquals(listOf("a/b/x.md", "a/indice.md"), index.backlinks("a/plan.md").map { it.path })
        assertEquals(listOf("a/b/x.md"), index.backlinks("plan.md").map { it.path })
        for ((target, from, path) in listOf(
            Triple("./plan.md", "a/indice.md", "a/plan.md"),
            Triple("./Plan", "indice.md", "plan.md"),
            Triple("../plan.md#Hoy", "a/b/x.md", "a/plan.md"),
            Triple("../../plan", "a/b/x.md", "plan.md"),
            Triple("/plan.md", "a/indice.md", "plan.md"),
            Triple("./b/x", "a/indice.md", "a/b/x.md"),
            // Sin carpeta, como siempre: la de menos carpetas.
            Triple("plan", "a/indice.md", "plan.md"),
            // Sale del vault, o ahí no hay ninguna.
            Triple("../../../plan", "a/b/x.md", null),
            Triple("./plan", "a/b/x.md", null),
            Triple("/x", "a/indice.md", null),
        )) assertEquals(path, index.resolve(target, from)?.path, "$target en $from")
    }

    @Test
    fun `si empatan, la que está junto a la nota`() {
        val index = vault("a/plan.md" to "", "b/plan.md" to "", "b/indice.md" to "ver [[plan]]", "c/otra.md" to "[[plan]]")
        assertEquals(listOf("b/indice.md"), index.backlinks("b/plan.md").map { it.path })
        assertEquals(listOf("c/otra.md"), index.backlinks("a/plan.md").map { it.path })
    }

    @Test
    fun `una carpeta con acentos de Mac`() {
        val index = vault("plan.md" to "", "Mu\u0301sica/plan.md" to "")
        assertEquals("Mu\u0301sica/plan.md", index.resolve("./plan", "Mu\u0301sica/nota.md")?.path)
    }
}
