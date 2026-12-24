package io.github.alexglezfelix.metalmind.core

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/** Los casos de `tags_field.rs` de metalmind-template. */
class TagsFieldTest {
    companion object {
        @JvmStatic
        fun added() = listOf(
            Arguments.of("# Nota\n", emptyList<String>(), "# Nota\n"),
            Arguments.of("# Nota\n", listOf("a", "b"), "---\ntags: [a, b]\n---\n# Nota\n"),
            Arguments.of("", listOf("a"), "---\ntags: [a]\n---\n"),
            Arguments.of("\uFEFF# N", listOf("a"), "\uFEFF---\ntags: [a]\n---\n# N"),
            Arguments.of("", listOf("#a", "A", "a"), "---\ntags: [a]\n---\n"),
            Arguments.of("", listOf("straße", "STRASSE"), "---\ntags: [straße]\n---\n"),
            Arguments.of("---\ncreado: hoy # comentario\n---\n", listOf("a"), "---\ntags: [a]\ncreado: hoy # comentario\n---\n"),
            Arguments.of("---\ntags: [A]\n---\n", listOf("a"), "---\ntags: [A]\n---\n"),
            Arguments.of("---\ntipo: x\ntags: [reunion]\notro: y\n---\n", listOf("trabajo"), "---\ntipo: x\ntags: [reunion, trabajo]\notro: y\n---\n"),
            Arguments.of("---\ntags: [ reunion ]  # de la plantilla\n---\n", listOf("trabajo", "b"), "---\ntags: [ reunion, trabajo, b ]  # de la plantilla\n---\n"),
            Arguments.of("---\ntags: [a ,  ]\n---\n", listOf("b"), "---\ntags: [a, b ,  ]\n---\n"),
            Arguments.of("---\ntags: [] # vacía\n---\n", listOf("a"), "---\ntags: [a] # vacía\n---\n"),
            Arguments.of("---\ntags:\n  - reunion # la primera\n  - '#semanal'\n# fin de tags\notro: y\n---\n", listOf("trabajo"), "---\ntags:\n  - reunion # la primera\n  - '#semanal'\n  - trabajo\n# fin de tags\notro: y\n---\n"),
            Arguments.of("---\ntags:\n- reunion\n---\n", listOf("trabajo"), "---\ntags:\n- reunion\n- trabajo\n---\n"),
            Arguments.of("---\ntags:\n    -   reunion\n---\n", listOf("trabajo"), "---\ntags:\n    -   reunion\n    -   trabajo\n---\n"),
            Arguments.of("---\ntags: reunion # sola\n---\n", listOf("x"), "---\ntags: [reunion, x] # sola\n---\n"),
            Arguments.of("---\ntags: # ninguno\notro: 1\n---\n", listOf("x"), "---\ntags: [x] # ninguno\notro: 1\n---\n"),
            Arguments.of("---\ntags: [\n  a,\n  b\n  ]\n---\n", listOf("c"), "---\ntags: [a, b, c]\n---\n"),
            Arguments.of("---\ntags: [a]", listOf("b"), "---\ntags: [b]\n---\n---\ntags: [a]"),
            Arguments.of("---\n\"tags\": [a]\n---\n", listOf("b"), "---\n\"tags\": [a, b]\n---\n"),
            Arguments.of("---\r\ntags:\r\n  - a\r\notro: 1\r\n---\r\n", listOf("b"), "---\r\ntags:\r\n  - a\r\n  - b\r\notro: 1\r\n---\r\n"),
            Arguments.of("---\ntags: [ñandú]\n---\n", listOf("über"), "---\ntags: [ñandú, über]\n---\n"),
            Arguments.of("---\nmeta:\n  tags: [x]\n---\n", listOf("a"), "---\ntags: [a]\nmeta:\n  tags: [x]\n---\n"),
            Arguments.of("", listOf("null", "007", "1e3", "-0", "2024-10"), "---\ntags: [\"null\", \"007\", \"1e3\", \"-0\", \"2024-10\"]\n---\n"),
            Arguments.of("---\ntags:\n  - a\n---\n", listOf("NULL"), "---\ntags:\n  - a\n  - \"NULL\"\n---\n"),
            Arguments.of("---\ntags: \"a\" # b\n---\n", listOf("c"), "---\ntags: [a, c] # b\n---\n"),
            Arguments.of("---\ntags:\n  a\notro: 1\n---\n", listOf("c"), "---\ntags: [a, c]\notro: 1\n---\n"),
            Arguments.of("---\n---\n# N\n", listOf("a"), "---\ntags: [a]\n---\n# N\n"),
        )

        @JvmStatic
        fun left() = listOf(
            // YAML roto, un tag que no lo es, un mapa entre llaves, una clave repetida y algo que no es un texto.
            Arguments.of("---\ntags: [a\n---\n", listOf("b")),
            Arguments.of("---\ntags: [a b, c]\n---\n", listOf("x")),
            Arguments.of("", listOf("con espacio")),
            Arguments.of("---\n{tags: [a]}\n---\n", listOf("b")),
            Arguments.of("---\ntags: a\ntags: b\n---\n", listOf("c")),
            Arguments.of("---\ntags: [[a]]\n---\n", listOf("c")),
            Arguments.of("---\nsolo texto\n---\n", listOf("c")),
        )
    }

    @ParameterizedTest
    @MethodSource("added")
    fun `agrega los tags`(text: String, tags: List<String>, expected: String) = assertEquals(expected, TagsField.with(text, tags))

    @ParameterizedTest
    @MethodSource("left")
    fun `si no se puede, lo dice`(text: String, tags: List<String>) = assertNull(TagsField.with(text, tags))
}
