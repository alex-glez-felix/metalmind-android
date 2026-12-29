package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeStackTest {
    @Test
    fun `una nota que ya no está sale de todo el camino`() {
        val list = NoteSource.InFolder("a")
        val stack = HomeStack().goTo(list).show("1").open(Place.Note("2")).open(Place.Note("1"))
        assertEquals(HomeStack().goTo(list).open(Place.Note("2")), stack.without("1"))
        assertEquals(stack, stack.without("3"))
    }

    private val folder = Place.Notes(NoteSource.InFolder("proyectos"))
    private val tag = Place.Notes(NoteSource.Tagged("rust"))

    /** Lo que se ve al ir tocando Atrás, hasta salir. */
    private fun HomeStack.wayBack(): List<Place> = generateSequence(this) { it.back() }.map { it.current }.toList()

    @Test
    fun `de la nota a su lista, a Inicio y afuera`() {
        val stack = HomeStack().goTo(folder.source).show("a")
        assertEquals(listOf(Place.Note("a"), folder, Place.Home), stack.wayBack())
        assertNull(HomeStack().back())
    }

    @Test
    fun `de una nota abierta en Inicio se vuelve a Inicio`() {
        assertEquals(listOf(Place.Note("a"), Place.Home), HomeStack().show("a").wayBack())
    }

    @Test
    fun `otra carpeta desde el panel reemplaza a la anterior`() {
        assertEquals(listOf(tag, Place.Home), HomeStack().goTo(folder.source).goTo(tag.source).wayBack())
    }

    @Test
    fun `los links y los tags de una nota se deshacen uno a uno`() {
        val stack = HomeStack().goTo(folder.source).show("a").open(Place.Note("b")).open(tag).show("c")
        assertEquals(listOf(Place.Note("c"), tag, Place.Note("b"), Place.Note("a"), folder, Place.Home), stack.wayBack())
    }

    @Test
    fun `con dos paneles, otra nota de la lista reemplaza a la abierta`() {
        val stack = HomeStack().goTo(folder.source).show("a").open(Place.Note("b"))
        assertEquals(folder, stack.list)
        assertEquals(listOf(Place.Note("c"), folder, Place.Home), stack.show("c").wayBack())
        assertEquals(Place.Home, HomeStack().show("a").list)
    }

    @Test
    fun `de los ajustes se vuelve a donde se estaba`() {
        assertEquals(listOf(Place.Settings, folder, Place.Home), HomeStack().goTo(folder.source).open(Place.Settings).wayBack())
    }

    @Test
    fun `se guarda y se lee igual`() {
        val stack = HomeStack().goTo(NoteSource.Inbox).show("primary:Notas/a: b.md")
            .open(tag).open(folder).open(Place.Notes(NoteSource.InFolder(""))).open(Place.Settings)
        assertEquals(stack, HomeStack.decode(stack.encode()))
        assertEquals(HomeStack(), HomeStack.decode(listOf("algo-de-otra-versión")))
    }
}
