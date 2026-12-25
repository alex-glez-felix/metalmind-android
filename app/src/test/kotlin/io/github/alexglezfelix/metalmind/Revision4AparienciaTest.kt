package io.github.alexglezfelix.metalmind

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.github.alexglezfelix.metalmind.core.Theme
import io.github.alexglezfelix.metalmind.core.Themes
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Revisión de #35 y #38: el contraste con temas que el escritorio enseña bien, y lo guardado con el vault fuera de alcance. */
class Revision4AparienciaTest {
    private fun theme(name: String, yaml: String): Theme = Themes(mapOf(name to yaml)).load(name).theme!!

    private fun look(yaml: String) = Look.of(theme("mio", yaml))

    private fun assertReads(look: Look) {
        val ratio = Contrast.ratio(look.scheme.onSurface, look.scheme.background)
        assertTrue(ratio >= Contrast.TEXT, "texto normal sobre el fondo de la pantalla: $ratio")
    }

    @Test
    fun `un resaltado amarillo en un tema oscuro no apaga el texto de toda la app`() =
        assertReads(look("extends: metalmind-oscuro\nsyntax:\n  highlight: \"#ffff00\"\n"))

    @Test
    fun `un panel oscuro en un tema claro se lee`() {
        val look = look("extends: metalmind-claro\nui:\n  panel_background: \"#1e1e1e\"\n  panel_foreground: \"#cccccc\"\n")
        val ratio = Contrast.ratio(look.scheme.onSurface, look.scheme.surfaceContainerLow)
        assertTrue(ratio >= Contrast.TEXT, "texto del panel: $ratio")
    }

    private class Prefs(val kept: MutableMap<String, Any?>) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = kept
        override fun getString(key: String, default: String?) = kept[key] as String? ?: default
        override fun getStringSet(key: String, default: MutableSet<String>?) = default
        override fun getInt(key: String, default: Int) = default
        override fun getLong(key: String, default: Long) = default
        override fun getFloat(key: String, default: Float) = default
        override fun getBoolean(key: String, default: Boolean) = default
        override fun contains(key: String) = key in kept
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { if (value == null) kept.remove(key) else kept[key] = value }
            override fun putStringSet(key: String, value: MutableSet<String>?) = this
            override fun putInt(key: String, value: Int) = this
            override fun putLong(key: String, value: Long) = this
            override fun putFloat(key: String, value: Float) = this
            override fun putBoolean(key: String, value: Boolean) = this
            override fun remove(key: String) = apply { kept.remove(key) }
            override fun clear() = apply { kept.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }

    /** La app recién abierta con [kept] en `apariencia` y un vault que no se puede leer. */
    private fun opened(kept: MutableMap<String, Any?>): Appearance {
        val none = Prefs(HashMap())
        val prefs = Prefs(kept)
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getContentResolver(): ContentResolver = object : ContentResolver(null) {}
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = if (name == "apariencia") prefs else none
        }
        Appearance::class.java.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
        return Appearance.of(context)
    }

    @Test
    fun `cambiar la letra con el vault inaccesible no quita el tema`() = runBlocking {
        val mine = theme("bosque", "extends: metalmind-oscuro\npalette:\n  bg: \"#1b211c\"\n")
        val kept = mutableMapOf<String, Any?>("tema" to "bosque", "en_claro" to mine.encode(), "en_oscuro" to mine.encode())
        val appearance = opened(kept)
        assertEquals(mine, appearance.state.value.dark)
        appearance.refresh()
        assertEquals(mine, appearance.state.value.dark, "sin poder leer, todo queda como estaba")

        appearance.chooseFontSize(20f)
        assertEquals(emptyList(), appearance.state.value.problems.map { it.toString() })
        assertEquals("bosque", appearance.state.value.dark?.name)
        assertEquals("bosque", Theme.decode(kept["en_oscuro"] as String)?.name)
    }
}
