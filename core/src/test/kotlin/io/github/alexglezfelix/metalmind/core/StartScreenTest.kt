package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StartScreenTest {
    @Test
    fun `Inicio si no se eligió nada`() {
        assertEquals(StartScreen.Home, StartScreen.of(null))
        assertEquals(StartScreen.Home, StartScreen.of("otra"))
        for (screen in StartScreen.entries) assertEquals(screen, StartScreen.of(screen.key))
    }

    @Test
    fun `solo después de un rato fuera se vuelve a la pantalla elegida`() {
        assertFalse(StartScreen.isStale(leftAt = 0, now = 10_000_000))
        assertFalse(StartScreen.isStale(leftAt = 1000, now = 1000 + StartScreen.STALE_MILLIS - 1))
        assertTrue(StartScreen.isStale(leftAt = 1000, now = 1000 + StartScreen.STALE_MILLIS))
        // El reloj del teléfono se atrasó.
        assertFalse(StartScreen.isStale(leftAt = 5_000_000, now = 1000))
    }
}
