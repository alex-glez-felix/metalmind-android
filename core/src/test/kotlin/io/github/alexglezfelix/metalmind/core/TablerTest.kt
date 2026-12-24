package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TablerTest {
    private val set = Tabler.load()

    @Test
    fun `trae los de línea y los rellenos, como el escritorio`() {
        assertEquals(6257, set.size)
        val folder = assertNotNull(set["folder"])
        assertTrue(folder.paths.all { it.stroke && !it.fill && it.alpha == 1f })
        assertTrue(assertNotNull(set["folder-filled"]).paths.all { it.fill && !it.stroke })
        for (missing in listOf("", "no-existe", "folde", "folder ", "zzzz", "Folder")) assertNull(set[missing], missing)
    }

    @Test
    fun `se encuentran todos, y todos tienen algo que dibujar`() {
        for (name in set.names) {
            val icon = assertNotNull(set[name], name)
            assertTrue(icon.paths.isNotEmpty() && icon.paths.all { it.data.startsWith("M") || it.data.startsWith("m") }, name)
            // Alguno trae un cuadro invisible; que no sea lo único.
            assertTrue(icon.paths.any { it.fill || it.stroke }, name)
        }
    }
}
