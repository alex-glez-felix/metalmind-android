package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VaultFilesTest {
    private fun files(vararg paths: String) = VaultFiles(paths.map { NoteFile(it, 1, 1) })

    @Test
    fun `por nombre o por el final de la ruta, sin mayúsculas`() {
        val files = files("adjuntos/Foto.PNG", "otra/deep/foto.png", "mapa.jpg")
        assertEquals("adjuntos/Foto.PNG", files.resolve("foto.png", "nota.md")?.path)
        assertEquals("otra/deep/foto.png", files.resolve("deep/foto.png", "nota.md")?.path)
        assertEquals("mapa.jpg", files.resolve(" MAPA.jpg ", "a/b/nota.md")?.path)
        assertNull(files.resolve("no.png", "nota.md"))
        assertNull(files.resolve("", "nota.md"))
    }

    @Test
    fun `relativa a la carpeta de la nota`() {
        val files = files("a/fotos/x.png", "fotos/x.png")
        assertEquals("a/fotos/x.png", files.resolve("./fotos/x.png", "a/nota.md")?.path)
        assertEquals("fotos/x.png", files.resolve("../fotos/x.png", "a/nota.md")?.path)
        assertEquals("fotos/x.png", files.resolve("/fotos/x.png", "a/nota.md")?.path)
        assertNull(files.resolve("../../x.png", "a/nota.md"))
        assertNull(files.resolve("./x.png", "a/nota.md"))
    }

    @Test
    fun `con dos iguales, la que está junto a la nota`() {
        assertEquals("b/x.png", files("a/x.png", "b/x.png").resolve("x.png", "b/nota.md")?.path)
        assertEquals("a/x.png", files("b/x.png", "a/x.png").resolve("x.png", "c/nota.md")?.path)
    }

    @Test
    fun `NFC y NFD son el mismo nombre`() {
        assertEquals("cancio\u0301n.png", files("cancio\u0301n.png").resolve("canción.png", "n.md")?.path)
    }

    @Test
    fun `una imagen enorme se reduce sin deformarla`() {
        assertEquals(100 to 50, ImageSize.fit(100, 50, 1000, 1_000_000))
        assertEquals(1000 to 750, ImageSize.fit(4000, 3000, 1000, 10_000_000))
        val (w, h) = ImageSize.fit(12_000, 9_000, 12_000, 4_000_000)
        assertTrue(w.toLong() * h <= 4_000_000 && w in 2300..2310, "$w x $h")
        // Una captura larguísima: manda el total de píxeles.
        assertTrue(ImageSize.fit(1080, 60_000, 1080, 4_000_000).let { (a, b) -> a.toLong() * b <= 4_000_000 })
        assertEquals(1 to 10, ImageSize.fit(2000, 20_000, 1, 4_000_000))
        assertEquals(1, ImageSize.fit(10, 100_000, 1000, 10_000).first)
    }
}
