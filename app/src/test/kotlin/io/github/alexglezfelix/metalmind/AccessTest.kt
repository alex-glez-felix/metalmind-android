package io.github.alexglezfelix.metalmind

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AccessTest {
    @Test
    fun `lo que lance el proveedor llega como IOException, que es lo que se atrapa al guardar`() {
        val failures = listOf(SecurityException("sin permiso"), IllegalArgumentException("no existe"), IllegalStateException("cerrado"), NullPointerException())
        for (failure in failures) assertEquals(failure, assertFailsWith<IOException> { access { throw failure } }.cause)
        assertEquals("sin espacio", assertFailsWith<IOException> { access { throw IOException("sin espacio") } }.message)
    }
}
