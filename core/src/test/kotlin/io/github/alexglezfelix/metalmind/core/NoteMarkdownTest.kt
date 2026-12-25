package io.github.alexglezfelix.metalmind.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NoteMarkdownTest {
    private fun parse(md: String) = NoteMarkdown.parse(md)

    /** Los textos de un bloque, celda por celda en una tabla. */
    private fun texts(block: Block): List<RichText> = when (block) {
        is Block.Paragraphs -> listOf(block.rich)
        is Block.Heading -> listOf(block.rich)
        is Block.CalloutTitle -> listOf(block.rich)
        is Block.Table -> block.header + block.rows.flatten()
        is Block.Code, is Block.Math, is Block.Image, is Block.Rule -> emptyList()
    }

    private fun texts(md: String) = parse(md).blocks.flatMap(::texts)

    /** Todo lo que se lee, con un salto de línea entre bloques. */
    private fun text(md: String) = parse(md).blocks.joinToString("\n") { block ->
        when (block) {
            is Block.Code -> block.code
            is Block.Math -> "$$${block.latex}$$"
            is Block.Image -> "<${block.target}>"
            is Block.Rule -> "───"
            else -> texts(block).joinToString("|") { it.text }
        }
    }

    /** Lo que lleva [style], como texto. */
    private fun styled(md: String, style: TextStyle): List<String> = texts(md).flatMap { rich ->
        rich.spans.filterIsInstance<Styled>().filter { it.style == style }.map { rich.text.substring(it.start, it.end) }
    }

    /** Los spans tocables como `texto -> destino`. */
    private fun links(md: String): List<String> = texts(md).flatMap { rich ->
        rich.spans.mapNotNull {
            val shown = rich.text.substring(it.start, it.end)
            when (it) {
                is TagSpan -> "$shown -> tag:${it.name}"
                is NoteLink -> "$shown -> nota:${it.target}"
                is WebLink -> "$shown -> ${it.url}"
                is Styled, is TaskBox, is MathSpan -> null
            }
        }
    }

    private fun indents(md: String) = texts(md).flatMap { it.indents }

    private inline fun <reified T : Block> blocks(md: String): List<T> = parse(md).blocks.filterIsInstance<T>()

    /** El tipo de cada cita en la que está cada bloque. */
    private fun quotes(md: String) = parse(md).blocks.map { block -> block.frame.quotes.map { it.callout ?: ">" } }

    private fun formulas(md: String) = texts(md).flatMap { it.spans }.filterIsInstance<MathSpan>().map { it.latex }

    @Test
    fun `sin frontmatter ni líneas en blanco al principio o al final`() {
        assertEquals("Hola", text("---\ntags: [a]\n---\n\n\nHola\n\n\n"))
        assertEquals("", text("---\ntags: [a]\n---\n"))
        assertEquals("a\nb", text("a\r\nb\r\n"))
    }

    @Test
    fun `encabezados sin los numerales`() {
        assertEquals("Título\nSub\nC#\n#tag", text("# Título\n### Sub ###\n## C#\n#tag"))
        assertEquals(listOf(1, 3, 2), blocks<Block.Heading>("# Título\n### Sub ###\n## C#\n#tag").map { it.level })
        // Sin texto no hay encabezado que ver.
        assertEquals("a\nb", text("a\n##\nb"))
        assertEquals(listOf("#tag -> tag:tag"), links("## C#\n#tag"))
    }

    @Test
    fun `negrita, cursiva, tachado y resaltado sin marcas`() {
        val md = "**negrita** y *cursiva* y _otra_ y ***las dos*** y ~~no~~ y ==ojo=="
        assertEquals("negrita y cursiva y otra y las dos y no y ojo", text(md))
        assertEquals(listOf("negrita", "las dos"), styled(md, TextStyle.Bold))
        assertEquals(listOf("cursiva", "otra", "las dos"), styled(md, TextStyle.Italic))
        assertEquals(listOf("no"), styled(md, TextStyle.Strike))
        assertEquals(listOf("ojo"), styled(md, TextStyle.Highlight))
    }

    @Test
    fun `énfasis anidado`() {
        val md = "**bold *it* más**"
        assertEquals("bold it más", text(md))
        assertEquals(listOf("it"), styled(md, TextStyle.Italic))
        assertEquals(listOf("bold it más"), styled(md, TextStyle.Bold))
    }

    @Test
    fun `lo que no cierra o va entre espacios se queda`() {
        assertEquals("2 * 3 * 4", text("2 * 3 * 4"))
        assertEquals("**abierto", text("**abierto"))
        assertEquals("a == b", text("a == b"))
        assertEquals("snake_case_name", text("snake_case_name"))
        assertEquals("~uno~", text("~uno~"))
    }

    @Test
    fun `escapes`() {
        assertEquals("*no* y #no", text("\\*no\\* y \\#no"))
        assertEquals(emptyList(), links("\\#no"))
    }

    @Test
    fun `código en línea sin marcar lo de dentro`() {
        val md = "usa `**x** #tag` y ``a ` b``"
        assertEquals("usa **x** #tag y a ` b", text(md))
        assertEquals(listOf("**x** #tag", "a ` b"), styled(md, TextStyle.Code))
        assertEquals(emptyList(), links(md))
        assertEquals("un ` suelto", text("un ` suelto"))
    }

    @Test
    fun `un asterisco dentro de código no cierra la cursiva`() {
        assertEquals("a * b", text("*a `*` b*"))
        assertEquals(listOf("a * b"), styled("*a `*` b*", TextStyle.Italic))
    }

    @Test
    fun `bloques de código sin las vallas`() {
        val md = "antes\n```kotlin\nval x = **1** // #no\n```\ndespués"
        assertEquals("antes\nval x = **1** // #no\ndespués", text(md))
        assertEquals(listOf("val x = **1** // #no"), blocks<Block.Code>(md).map { it.code })
        assertEquals(emptyList(), links(md))
    }

    @Test
    fun `una valla sin cerrar llega al final`() {
        assertEquals("a\n# no es título\n~~~", text("a\n~~~~\n# no es título\n~~~"))
        assertEquals(emptyList(), blocks<Block.Heading>("~~~~\n# x\n~~~"))
        assertEquals("x", text("```\nx\n\n\n"))
    }

    @Test
    fun `listas con viñeta, numeradas y de tareas`() {
        val md = "- uno\n  * dos\n    + tres\n1. primero\n10) décimo\n- [ ] pendiente\n- [x] hecha\n* [X] también"
        assertEquals("• uno\n◦ dos\n• tres\n1. primero\n10) décimo\n☐ pendiente\n☑ hecha\n☑ también", text(md))
        assertEquals(listOf(1, 2, 3, 1, 1, 1, 1, 1), indents(md).map { it.level })
        assertEquals(listOf("• ", "◦ ", "• ", "1. ", "10) ", "☐ ", "☑ ", "☑ "), indents(md).map { it.marker })
        val boxes = texts(md).flatMap { it.spans }.filterIsInstance<TaskBox>()
        assertEquals(listOf(false, true, true), boxes.map { it.checked })
        assertEquals(listOf("hecha", "también"), styled(md, TextStyle.Done))
    }

    @Test
    fun `el texto de una lista también lleva formato`() {
        val md = "- **ojo** con #tag"
        assertEquals("• ojo con #tag", text(md))
        assertEquals(listOf("ojo"), styled(md, TextStyle.Bold))
        assertEquals(listOf("#tag -> tag:tag"), links(md))
    }

    @Test
    fun `el índice de la nota`() {
        val note = parse("texto\n# Uno **dos**\n### Tres [[x|link]]\n> # En cita\n\n```\n# código\n```\n## Uno\n### Tres link")
        assertEquals(listOf("1 Uno dos", "3 Tres link", "2 Uno", "3 Tres link"), note.headings.map { "${it.level} ${it.text}" })
        for (heading in note.headings) assertEquals(heading.text, (note.blocks[heading.block] as Block.Heading).rich.text)
    }

    @Test
    fun `un link a un título de la misma nota`() {
        val note = parse("# Qué es: esto\n## Ventajas\n# Otra cosa\n## Ventajas")
        assertEquals(0, note.heading("#que es esto")?.block)
        assertEquals(0, note.heading("#qué-es-esto")?.block)
        assertEquals(1, note.heading("#Ventajas")?.block)
        assertEquals(3, note.heading("#Otra cosa#Ventajas")?.block)
        assertEquals(null, note.heading("#no está"))
        assertEquals(null, note.heading("#"))
        assertEquals(null, note.heading("#^bloque"))
    }

    @Test
    fun `citas y callouts`() {
        val md = "> dijo *algo*\n>> anidada\n> [!warning] Cuidado\n> con esto\n\n> [!tip]\nfuera"
        assertEquals("dijo algo\nanidada\nCuidado\ncon esto\nTip\nfuera", text(md))
        assertEquals(
            listOf(listOf(">"), listOf(">", ">"), listOf("warning"), listOf("warning"), listOf("tip"), emptyList()),
            quotes(md),
        )
        // El título y lo de dentro son del mismo callout; el que sigue es otro.
        val ids = parse(md).blocks.mapNotNull { it.frame.quotes.firstOrNull()?.id }
        assertEquals(ids[2], ids[3])
        assertEquals(5 - 2, ids.toSet().size)
    }

    @Test
    fun `un callout dentro de otro y una lista dentro`() {
        val md = "> [!note]- Uno\n> > [!TIP|ancho]\n> > - a\n> >   - b\n> fin"
        assertEquals("Uno\nTIP\n• a\n◦ b\nfin", text(md))
        assertEquals(
            listOf(listOf("note"), listOf("note", "tip"), listOf("note", "tip"), listOf("note")),
            quotes(md),
        )
    }

    @Test
    fun `miles de citas anidadas se quedan en ocho`() {
        assertEquals(8, parse(">".repeat(5000) + " x").blocks.single().frame.quotes.size)
    }

    @Test
    fun `líneas horizontales`() {
        assertEquals("a\n───\n───\n───", text("a\n\n---\n* * *\n___"))
        assertEquals("a --- b", text("a --- b"))
    }

    @Test
    fun `tags y wikilinks tocables, con alias`() {
        val md = "ver [[proyectos/rust|Rust]] y [[otra]] y ![[img.png]] #tag"
        assertEquals("ver Rust y otra y img.png #tag\n<img.png>", text(md))
        assertEquals(
            listOf("Rust -> nota:proyectos/rust", "otra -> nota:otra", "#tag -> tag:tag"),
            links(md),
        )
    }

    @Test
    fun `un wikilink no se rompe con el énfasis de alrededor`() {
        val md = "*mira [[a_b_c]]*"
        assertEquals("mira a_b_c", text(md))
        assertEquals(listOf("mira a_b_c"), styled(md, TextStyle.Italic))
        assertEquals(listOf("a_b_c -> nota:a_b_c"), links(md))
    }

    @Test
    fun `links de markdown a la web y a otras notas`() {
        val md = "[la **doc**](https://ejemplo.org/a_(b)) y [nota](carpeta/Otra%20nota.md#sec) y [ancla](#sec)"
        assertEquals("la doc y nota y ancla", text(md))
        assertEquals(listOf("doc"), styled(md, TextStyle.Bold))
        assertEquals(
            listOf("la doc -> https://ejemplo.org/a_(b)", "nota -> nota:carpeta/Otra nota.md", "ancla -> nota:#sec"),
            links(md),
        )
    }

    @Test
    fun `una URL como texto del link no se duplica`() {
        assertEquals(listOf("https://a.org -> https://b.org"), links("[https://a.org](https://b.org)"))
    }

    @Test
    fun `imágenes en su propio bloque`() {
        val md = "antes\n![un gato](fotos/gato%20negro.png) ![](../perro.JPG)\ndespués"
        assertEquals("antes\n<fotos/gato negro.png>\n<../perro.JPG>\ndespués", text(md))
        assertEquals(listOf("un gato", "perro.JPG"), blocks<Block.Image>(md).map { it.alt })
        assertEquals(emptyList(), links(md))
        val sized = blocks<Block.Image>("![[a.png|300]]\n![[b.webp|300x200]]\n![[c.gif|Un mapa|120]]\n![Pie|80](d.png)\n![[e.png|Foto 2]]")
        assertEquals(listOf(300, 300, 120, 80, null), sized.map { it.width })
        assertEquals(listOf("a.png", "b.webp", "Un mapa", "Pie", "Foto 2"), sized.map { it.alt })
    }

    @Test
    fun `una imagen entre texto deja su nombre y va debajo`() {
        val md = "mira ![el mapa](mapa.png) aquí\n- paso ![[p.png]]\n- otro"
        assertEquals("mira el mapa aquí\n<mapa.png>\n• paso p.png\n<p.png>\n• otro", text(md))
        assertEquals(listOf("el mapa", "p.png"), styled(md, TextStyle.Italic))
        assertEquals(listOf(0, 1), blocks<Block.Image>(md).map { it.frame.level })
        // En una celda o un título solo cabe el nombre.
        assertEquals("a|b.png", text("| a |\n|---|\n| ![[b.png]] |"))
        assertEquals("Con x.png", text("# Con ![[x.png]]"))
        assertEquals("tip", blocks<Block.Image>("> [!tip] T\n> ![[x.png]]").single().frame.quotes.single().callout)
    }

    @Test
    fun `lo que no es una imagen del vault sigue siendo un link`() {
        assertEquals(listOf("audio.m4a -> nota:audio.m4a", "otra -> nota:otra"), links("![[audio.m4a]] ![[otra]]"))
        assertEquals(listOf("foto -> https://a.org/x.png"), links("![foto](https://a.org/x.png)"))
        assertEquals(emptyList(), links("![x](data:image/png;base64,AAAA)"))
        assertEquals(listOf("foto.png -> nota:foto.png"), links("[[foto.png]]"))
    }

    @Test
    fun `URLs sueltas y entre ángulos`() {
        val md = "en https://ejemplo.org/x?y=1. Y (https://w.org/A_(b)) <https://c.org> <yo@correo.mx>"
        assertEquals("en https://ejemplo.org/x?y=1. Y (https://w.org/A_(b)) https://c.org yo@correo.mx", text(md))
        assertEquals(
            listOf(
                "https://ejemplo.org/x?y=1 -> https://ejemplo.org/x?y=1",
                "https://w.org/A_(b) -> https://w.org/A_(b)",
                "https://c.org -> https://c.org",
                "yo@correo.mx -> mailto:yo@correo.mx",
            ),
            links(md),
        )
        assertEquals(emptyList(), links("xhttps://no.org"))
    }

    @Test
    fun `comentarios ocultos`() {
        assertEquals("a  b\nc", text("a %%oculto%% b\n%%\nvarias\nlíneas #no\n%%\nc"))
        assertEquals(emptyList(), links("%%\n#no\n%%"))
    }

    @Test
    fun `comentarios que empiezan o terminan a media línea`() {
        assertEquals("Idea \nPárrafo importante\nOtro", text("Idea %%\nborrador\n%%\nPárrafo importante\nOtro"))
        assertEquals("Texto \nmás texto", text("Texto %%comentario\nque sigue%% más texto"))
        assertEquals("visible", text("%%\nsecreto\n%% visible"))
        assertEquals("a\nb", text("a\n%%\nx\n%%\nb"))
    }

    @Test
    fun `fórmulas sin tocar lo de dentro`() {
        val md = "si \$a*b\$ y \$c*d\$ entonces \$\\{x\\}\$ y \$\$e_1 * e_2\$\$, cuesta \$5 o *\$6*"
        assertEquals("si \$a*b\$ y \$c*d\$ entonces \$\\{x\\}\$ y \$\$e_1 * e_2\$\$, cuesta \$5 o \$6", text(md))
        assertEquals(listOf("a*b", "c*d", "\\{x\\}", "e_1 * e_2"), formulas(md))
        assertEquals(listOf("\$6"), styled(md, TextStyle.Italic))
    }

    @Test
    fun `los precios no son fórmulas`() {
        for (md in listOf("\$20 y \$30", "de \$20 a \$30, o \$ 5", "\$5, \$10 y \$15.", "| \$20 | \$30 |", "US\$ 4 y US\$ 5", "entre \$20 y \$30, o US\$ 5", "\$8 (MX\$ 150)", "a \\\$x\\\$ b")) {
            assertEquals(emptyList(), formulas(md), md)
            assertEquals(md.replace("\\\$", "\$"), text(md), md)
        }
        // Un segmento que se llama como una moneda sigue siendo una fórmula.
        assertEquals(listOf("AU"), formulas("el lado \$AU\$ 5 veces"))
        assertEquals(listOf("x + 1"), formulas("vale \$x + 1\$ y cuesta \$20"))
    }

    @Test
    fun `fórmulas en bloque`() {
        assertEquals(listOf("*a*\nb"), blocks<Block.Math>("\$\$\n*a*\nb\n\$\$\n*c*").map { it.latex })
        assertEquals("a\n\$\$x^2\$\$\nb", text("a\n\n\$\$ x^2 \$\$\n\nb"))
        assertEquals(listOf("x\n+ y"), blocks<Block.Math>("> \$\$\n> x\n> + y\n> \$\$").map { it.latex })
        assertEquals(1, blocks<Block.Math>("- a\n  \$\$x\$\$").single().frame.level)
        // Lo que sigue al cierre es texto.
        assertEquals("\$\$x\$\$\ny ya", text("\$\$\nx\n\$\$ y ya"))
    }

    @Test
    fun `todas las fórmulas de la nota`() {
        val md = "# T \$a\$\n\$b\$ y [\$c\$](x.md)\n\n\$\$\nd\n\$\$\n| \$e\$ |\n|---|\n| \$|f|\$ |\n> [!tip] \$g\$\n> \$\$h\$\$ i\n`\$no\$`"
        val formulas = parse(md).formulas
        assertEquals(listOf("a", "b", "c", "d", "e", "|f|", "g", "h"), formulas.map { it.latex })
        assertEquals(listOf("d", "h"), formulas.filter { it.display }.map { it.latex })
    }

    @Test
    fun `una fórmula en bloque sin cerrar no se lleva la nota`() {
        assertEquals("\$\$\nx\nTítulo\nb", text("\$\$\nx\n# Título\n**b**"))
        assertEquals("\$\$\nx\nfuera", text("> \$\$\n> x\nfuera"))
        assertEquals("\$\$\$\$", text("\$\$\$\$"))
    }

    @Test
    fun `bloques de código en listas y citas`() {
        val md = "1. Paso\n    ```bash\n    rm *.tmp # borra *todo*\n      x\n    ```\n2. Otro"
        assertEquals("1. Paso\nrm *.tmp # borra *todo*\n  x\n2. Otro", text(md))
        val code = blocks<Block.Code>(md).single()
        assertEquals("bash", code.language)
        assertEquals(1, code.frame.level)

        val quote = "> [!example]\n> ```python\n> x = a*b*c\n> ```\n> fin"
        assertEquals("Example\nx = a*b*c\nfin", text(quote))
        assertEquals(listOf("example"), quotes(quote).distinct().single())
        assertEquals("\tx", text("\t```\n\t\tx\n\t```"))
    }

    @Test
    fun `un elemento de lista puede empezar con código`() {
        assertEquals("• \nx\n• b", text("- ```js\n  x\n  ```\n- b"))
    }

    @Test
    fun `los mayores que de un bloque de código no son citas`() {
        assertEquals("> hola\n>> eco", text("```\n> hola\n>> eco\n```"))
        assertEquals("> hola", text("> ```\n> > hola\n> ```"))
        // La cita que se acaba cierra el bloque.
        assertEquals("a\nb", text("> ```\n> a\nb"))
    }

    @Test
    fun `listas anidadas con tab o con cuatro espacios`() {
        assertEquals(listOf(1, 2, 3), indents("- a\n\t- b\n\t\t- c").map { it.level })
        assertEquals("• a\n◦ b\n• c", text("- a\n\t- b\n\t\t- c"))
        assertEquals(listOf(1, 2, 1), indents("- a\n    - b\n- c").map { it.level })
        // Un párrafo sin sangría termina la lista: la siguiente vuelve al primer nivel.
        assertEquals(listOf(1, 1), indents("  - a\ntexto\n- b").map { it.level })
    }

    @Test
    fun `otra línea del mismo elemento va alineada con él`() {
        val md = "- a\n  sigue\n  1. b\n     también\n\n  y a\nfuera"
        assertEquals("• a\nsigue\n1. b\ntambién\n\ny a\nfuera", text(md))
        assertEquals(
            listOf("1 • ", "1 • +", "2 1. ", "2 1. +", "1 • +"),
            indents(md).map { "${it.level} ${it.marker}" + if (it.continued) "+" else "" },
        )
    }

    @Test
    fun `casillas marcadas con cualquier cosa y viñeta vacía`() {
        assertEquals("☑ a\n☑ b\n☐ c\n• ", text("- [-] a\n- [✅] b\n1. [ ] c\n-"))
        assertEquals("• [x](y", text("- [x](y"))
    }

    @Test
    fun `tarea vacía`() {
        assertEquals("☐ \n☑ ", text("- [ ]\n- [x]"))
    }

    @Test
    fun `un destino con espacios no es link, salvo entre ángulos`() {
        assertEquals("[x](mi nota.md)", text("[x](mi nota.md)"))
        assertEquals(listOf("x -> nota:mi nota.md"), links("[x](<mi nota.md>)"))
        assertEquals(listOf("x -> https://a.org"), links("[x](https://a.org \"título\")"))
        assertEquals(listOf("x -> nota:../../otra.md"), links("[x](../../otra.md)"))
    }

    @Test
    fun `el título del callout lleva formato y links`() {
        val md = "> [!note] Título con [[nota]] y **negrita**"
        assertEquals("Título con nota y negrita", text(md))
        assertEquals(listOf("nota -> nota:nota"), links(md))
    }

    @Test
    fun `los spans no se salen del texto`() {
        for (md in listOf("**a**\n\n", "- [ ] x\n", "```\nx\n", "> a\n\n", "[[a]]\n\n\n", "#t\n", "|a|\n|-|\n|**b**|", "\$x\$ %%\ny")) {
            for (r in texts(md)) {
                for (s in r.spans) assertTrue(s.start < s.end && s.end <= r.text.length, "$md: $s")
                for (i in r.indents) assertTrue(i.start <= i.end && i.end <= r.text.length, "$md: $i")
            }
        }
    }

    @Test
    fun `miles de links o énfasis anidados no agotan la pila`() {
        // Con 5000 `[` seguidos, NoteMarkdown se llamaba a sí mismo una vez por
        // cada uno y la vista de la nota cerraba la app con StackOverflowError.
        val links = "[".repeat(5000) + "x" + "](y)".repeat(5000)
        assertTrue(text(links).isNotEmpty())
        val emphasis = "*_".repeat(5000) + "x" + "_*".repeat(5000)
        assertTrue(text(emphasis).contains('x'))
        // Por dentro del límite, igual que siempre.
        assertEquals("a", text("[".repeat(10) + "a" + "](b.md)".repeat(10)))
    }
}
