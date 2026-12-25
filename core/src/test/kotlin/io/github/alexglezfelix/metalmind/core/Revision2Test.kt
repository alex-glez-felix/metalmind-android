package io.github.alexglezfelix.metalmind.core

import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Segunda y tercera revisión independiente del editor. Cada prueba dice lo que debería pasar.
 *
 * Con -Pazar=largo, «azar 2» falla a propósito: con fallos de disco encadenados, 6 de 3 000 000 historias repiten
 * un renglón, sin perder ninguno (#52). */
class Revision2Test {
    /** Lo que guarda la app, en memoria y cortable en cada paso, como el disco. Sobrevive a que muera el proceso. */
    private class Phone(val disk: Disk) {
        private fun <T> cut(change: () -> T): T {
            disk.before(disk.steps++)
            // Ya hecho, solo puede morir: un fallo de disco es no haberlo hecho.
            return change().also { try { disk.before(disk.steps++) } catch (_: IOException) {} }
        }
        val draftFiles = HashMap<String, NoteDraft>()
        val edits = HashMap<String, PendingEdit>()
        val texts = HashMap<String, String>()

        /** Todo lo que la nota ha dicho entera. Otra cosa, sin nada anotado, es una nota rota. */
        val whole = HashSet<String>()

        val drafts = object : NoteDrafts {
            override fun load(note: String) = draftFiles[note]
            override fun save(draft: NoteDraft) = cut { draftFiles[draft.note] = draft }
            override fun remove(note: String) = cut { draftFiles -= note }
            override fun notes() = draftFiles.keys.toSet()
        }
        val journal = object : EditJournal {
            override fun put(edit: PendingEdit) = cut {
                edits[edit.note] = edit
                // Lo que se escribe sobre una rota sigue siendo roto.
                if (String(edit.before) in whole) whole += String(edit.after)
            }
            override fun get(note: String) = edits[note]
            override fun all() = edits.values.toList()
            override fun remove(note: String) = cut { edits -= note }
        }
        val appends = object : AppendDrafts {
            override fun load(note: String) = texts[note].orEmpty()
            override fun save(note: String, text: String) { if (text.isEmpty()) texts -= note else texts[note] = text }
        }

        /** Un proceso nuevo de la app. */
        inner class App {
            val writer = NoteWriter(disk, journal)
            val appender = NoteAppender(writer, appends)
            val editing = NoteEditing(writer, drafts, appender)
        }
    }

    private fun phone(note: String) = Phone(Disk().apply { text = note })
    private fun draft(base: String, text: String, ask: Boolean = false) = NoteDraft(NOTE, base.toByteArray(), text, 0, ask)
    private fun lines(text: String) = assertNotNull(NoteLines.of(text.toByteArray()))
    private fun open(app: Phone.App) = assertIs<NoteEditing.Opened.Draft>(app.editing.open(NOTE))
    private fun NoteDraft.typed(text: String) = NoteDraft(note, base, text, cursor, ask, version)

    // --- H1: lo que NoteOwnerTest y NoteWriterTest no prueban ---

    private val shapes = listOf(
        "a\nb\nimportante\n" to "un renglon nuevo y largo\na\nb\nimportante\n",
        "a\nb\nimportante\nfin\n" to "a\nX\nfin\n",
        "a\nb\nimportante\n" to "A\nB\nimportantE\n",
    )

    @Test
    fun `H1 un fallo en cualquier paso, y descartar, deja la nota entera`() {
        val broken = ArrayList<String>()
        for ((before, after) in shapes) for (at in 0..80) {
            val phone = phone(before)
            val disk = phone.disk
            // No por tamaño: el almacenamiento deja de responder a la mitad, y ya no vuelve.
            disk.before = { if (it >= at) throw IOException("EIO") }
            val result = runCatching { phone.App().editing.save(draft(before, after)) }.getOrNull()
            disk.before = {}
            if (result is EditorResult.Saved) continue
            val left = disk.text
            // Con la app viva o cerrada, da igual quién descarte.
            phone.App().editing.discard(NOTE)
            if (disk.text != before && left != after) broken += "$at: <$left> -> <${disk.text}>"
        }
        assertEquals(emptyList(), broken)
    }

    @Test
    fun `R1 morir mientras se devuelve la nota no la deja mutilada y sin copia`() {
        val broken = ArrayList<String>()
        for ((before, after) in shapes) for (fail in 0..60) for (die in fail + 1..fail + 60) {
            val phone = phone(before)
            val disk = phone.disk
            disk.before = { if (it == fail) throw IOException("EIO") else if (it == die) throw Killed() }
            runCatching { phone.App().editing.save(draft(before, after)) }
            disk.before = {}
            val left = disk.text
            phone.App().editing.recover { true }
            // Lo escrito es la nota entera: con el borrador se puede rehacer.
            if (disk.text != before && disk.text != after && phone.draftFiles[NOTE]?.text != after) broken += "falla $fail, muere $die: <$left> -> <${disk.text}>, anotadas ${phone.edits.size}"
        }
        assertEquals(emptyList(), broken.take(3), "${broken.size} casos")
    }

    @Test
    fun `R1b morir mientras se descarta un guardado cortado no deja la nota mutilada`() {
        val broken = ArrayList<String>()
        for ((before, after) in shapes) for (cut in 0..60) for (die in 0..60) {
            val phone = phone(before)
            val disk = phone.disk
            disk.before = { if (it == cut) throw Killed() }
            runCatching { phone.App().editing.save(draft(before, after)) }
            disk.steps = 0
            disk.before = { if (it == die) throw Killed() }
            runCatching { phone.App().editing.discard(NOTE) }
            disk.before = {}
            val left = disk.text
            phone.App().editing.recover { true }
            if (disk.text != before && disk.text != after && phone.draftFiles[NOTE]?.text != after) broken += "corte $cut, muere $die: <$left> -> <${disk.text}>, anotadas ${phone.edits.size}"
        }
        assertEquals(emptyList(), broken.take(3), "${broken.size} casos")
    }

    @Test
    fun `R1c lo mismo con la página de un tag, que no tiene borrador`() {
        val before = "---\naliases: [uno, dos, tres]\ncolor: rojo\n---\nLo que escribí de este tag.\n"
        val seen = TagPage.of("t", before)
        val changes = listOf(PageChange.Aliases(listOf("uno")))
        val after = TagPageEdit.apply(before, changes)
        val broken = ArrayList<String>()
        for (fail in 0..160) for (die in fail + 1..fail + 160) {
            val phone = phone(before)
            val disk = phone.disk
            disk.before = { if (it == fail) throw IOException("EIO") else if (it == die) throw Killed() }
            runCatching { phone.App().editing.change(NOTE, NoteEdit.PageFields(seen, changes)) }
            disk.before = {}
            phone.App().editing.recover { true }
            if (disk.text != before && disk.text != after) broken += "falla $fail, muere $die: <${disk.text}>, anotadas ${phone.edits.size}, borradores ${phone.draftFiles.size}"
        }
        assertEquals(emptyList(), broken.take(2), "${broken.size} casos")
    }

    @Test
    fun `R2 si dijo que no se guardó, descartar deja la nota como estaba`() {
        // Se escribe entera, y falla la lectura que lo comprueba.
        val wrong = ArrayList<String>()
        for (at in 0..80) {
            val phone = phone("a\nb\n")
            phone.disk.before = { if (it >= at) throw IOException("EIO") }
            val app = phone.App()
            val result = app.editing.save(draft("a\nb\n", "a\nme arrepiento\nb\n"))
            phone.disk.before = {}
            if (result !is EditorResult.NotSaved) continue
            app.editing.discard(NOTE)
            if (phone.disk.text != "a\nb\n") wrong += "$at: <${phone.disk.text}>"
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `D1 dos fallos seguidos del disco, sin morir la app, no cambian lo que ya decía la nota`() {
        // Falla al guardar y al devolverla; y otra vez al recuperarla. Después responde.
        val before = "b0\nb1\nb2\nb3\nb4\n"
        val typed = "m5\n" + before
        val broken = ArrayList<String>()
        for (one in 0..70) for (lasts in 1..12) for (two in one + lasts + 1..one + lasts + 40) {
            val phone = phone(before)
            val disk = phone.disk
            disk.before = { if (it in one until one + lasts || it in two until two + lasts) throw IOException("EIO") }
            val app = phone.App()
            var result: EditorResult? = null
            repeat(3) {
                if (result !is EditorResult.Saved) result = runCatching { app.editing.save(app.editing.draft(NOTE) ?: draft(before, typed)) }.getOrNull()
            }
            disk.before = {}
            if (result !is EditorResult.Saved) {
                val open = open(app)
                if (open.unsaved) result = app.editing.save(open.draft)
                (result as? EditorResult.Conflict)?.let { r -> app.editing.save(app.editing.draft(NOTE)!!, Rewrite.Answers(NoteVersion.of(r.theirs), r.merged.conflicts.map { MergeChoice.Both })) }
            }
            val end = disk.text!!.lines()
            if (before.lines().any { it !in end }) broken += "falla en $one y $two, $lasts pasos: <${disk.text}>"
        }
        assertEquals(emptyList(), broken.take(2), "${broken.size} casos")
    }

    // --- Agregar ---

    @Test
    fun `A1 lo que dijo que no se agregó, y sí quedó, no va dos veces al seguir escribiendo`() {
        val repeated = ArrayList<String>()
        for (at in 0..60) for (lasts in 1..4) {
            val phone = phone("a\n")
            phone.disk.before = { if (it in at until at + lasts) throw IOException("EIO") }
            val app = phone.App()
            val first = app.appender.append(NOTE, "leche")
            phone.disk.before = {}
            if (first !is AppendResult.NotSaved) continue
            // «No se agregó. Lo que escribiste sigue aquí»: se escribe algo más y se manda.
            val shown = phone.appends.load(NOTE)
            val text = phone.appends.change(NOTE, shown, "$shown\npan")
            app.appender.append(NOTE, text)
            if (phone.disk.text != "a\nleche\npan\n") repeated += "$at+$lasts: <${phone.disk.text}>"
        }
        assertEquals(emptyList(), repeated)
    }

    // --- El dueño del borrador ---

    @Test
    fun `K1 morir tras escribir, y que otro equipo quite uno de mis renglones, no repite los demás`() {
        val phone = phone("a\n")
        val typed = "a\nuno\ndos\n"
        phone.draftFiles[NOTE] = draft("a\n", typed)
        phone.edits[NOTE] = PendingEdit(NOTE, typed, "a\n".toByteArray(), typed.toByteArray(), PendingEdit.Kind.Rewrite)
        phone.disk.text = "a\ndos\n"
        val app = phone.App()
        app.editing.recover { true }
        val open = open(app)
        if (open.unsaved) {
            val result = app.editing.save(open.draft)
            if (result is EditorResult.Conflict) app.editing.save(app.editing.draft(NOTE)!!, Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both }))
        }
        assertEquals(1, phone.disk.text!!.lines().count { it == "dos" }, "<${phone.disk.text}>")
    }


    @Test
    fun `R3 sumar dos veces no repite lo que ya se sumó`() {
        val app = phone("a\n").App()
        val one = open(app).draft
        val two = open(app).draft
        app.editing.keep(one.typed("a\nde la otra\n"))
        app.editing.keep(two.typed("a\nmio\n"))
        // Se siguió escribiendo mientras se guardaba: la sesión no lee lo que quedó (EditorSession.read) y manda otra vez, con su versión de antes.
        val left = app.editing.keep(two.typed("a\nmio\nsigo\n")).text.split('\n')
        assertEquals(listOf(1, 1, 1), listOf("de la otra", "mio", "sigo").map { line -> left.count { it == line } }, "$left")
    }

    @Test
    fun `R4 lo que se borró aquí no se olvida porque otro equipo agregó el mismo renglón`() {
        val phone = phone("a\nsecreto\nb\n")
        // Muere con la edición anotada y la nota sin tocar.
        phone.edits[NOTE] = PendingEdit(NOTE, "a\nb\n- pan\n", "a\nsecreto\nb\n".toByteArray(), "a\nb\n- pan\n".toByteArray(), PendingEdit.Kind.Rewrite)
        phone.draftFiles[NOTE] = draft("a\nsecreto\nb\n", "a\nb\n- pan\n")
        phone.disk.text = "a\nsecreto\nb\n- pan\n"
        val app = phone.App()
        app.editing.recover { true }
        val open = open(app)
        if (open.unsaved) app.editing.save(open.draft)
        assertEquals("a\nb\n- pan\n", phone.disk.text)
    }

    // --- Al azar: la app entera ---

    /** Lo que hace [io.github.alexglezfelix.metalmind.EditorSession], sin hilos. */
    private class Screen(val app: Phone.App, val note: String, d: NoteDraft, unsaved: Boolean) {
        var text = d.text
        var from = d
        var fromText = String(d.base).let { NoteLines.of(d.base)!!.text }
        var safe = d.text
        var dirty = unsaved
        val onlyHere get() = dirty && text != safe
        private fun draft() = NoteDraft(note, from.base, text, 0, from.ask, from.version)
        private fun unchanged() = text == fromText && !from.ask
        private fun from(d: NoteDraft) { from = d; fromText = NoteLines.of(d.base)!!.text }
        private fun read(left: NoteDraft) { text = left.text; safe = left.text; from(left) }
        fun type(new: String) { text = new; dirty = true }
        fun keep() {
            if (!dirty) return
            if (unchanged()) safe = text
            if (text == safe) return
            try { read(app.editing.keep(draft())) } catch (_: IOException) {}
        }
        fun save(answers: Rewrite.Answers? = null): EditorResult? {
            if (!dirty) return null
            var left: NoteDraft? = null
            // Como EditorSession.save en 8f02e13: solo vale el borrador que dejó este guardado.
            val result = try {
                if (unchanged()) {
                    app.editing.discard(note, from.version)
                    null
                } else {
                    app.editing.save(draft(), answers).also {
                        val kept = when (it) {
                            is EditorResult.NotSaved -> it.kept
                            is EditorResult.Conflict -> it.kept
                            is EditorResult.Saved -> false
                            EditorResult.Gone, is EditorResult.NotEditable -> true
                        }
                        if (kept) left = app.editing.draft(note)
                    }
                }
            } catch (e: IOException) {
                EditorResult.NotSaved(e.message, false)
            }
            left?.let(::read)
            if (result is EditorResult.Saved) {
                from(NoteDraft(note, result.note, "", 0, version = NoteDraft.newVersion()))
                text = fromText
                safe = fromText
            }
            if (result == null || result is EditorResult.Saved) dirty = false
            return result
        }
        fun undo(joined: Joined): Boolean {
            val done = app.editing.undo(joined, text, from.base, from.version)
            if (done) app.editing.draft(note)?.let { dirty = true; read(it) }
            return done
        }
    }

    private class Story(val seed: Int, val toggles: Boolean, val faults: Boolean) {
        val random = Random(seed)
        var state: () -> String = { "" }
        val log = object : ArrayList<String>() {
            override fun add(element: String) = super.add(element + "   " + state())
        }
        /** Renglones que tienen que estar al final, una vez. */
        val must = LinkedHashSet<String>()
        /** Los que alguien quitó, o que no se llegaron a guardar en ningún lado: uno como mucho. */
        val maybe = LinkedHashSet<String>()
        var n = 0
        fun fresh(who: String) = (if (random.nextInt(3) == 0) "- [ ] " else "") + "$who${n++}"
    }

    private fun run(story: Story): String? = with(story) {
        val eol = if (random.nextInt(4) == 0) "\r\n" else "\n"
        val head = if (random.nextInt(4) == 0) "---${eol}clave: v$eol---$eol" else ""
        val body = List(random.nextInt(0, 7)) { fresh("b").also { l -> must += l } }.joinToString(eol) + if (random.nextBoolean()) eol else ""
        val phone = Phone(Disk())
        val disk = phone.disk
        var note = NOTE
        if (System.getProperty("traza") != null || TRACE) state = { "[paso ${disk.steps} nota <${disk.names[NOTE]?.bytes?.let(::String)}> borradores ${phone.draftFiles.map { (k, d) -> k.take(4) + " <" + d.text + "> de <" + String(d.base) + ">" + (if (d.ask) " pregunta" else "") }} anotadas ${phone.edits.map { (k, e) -> k.take(4) + " " + e.kind + " <" + String(e.before) + "> a <" + String(e.after) + ">" }} por agregar ${phone.texts}]" }
        fun put(text: String) {
            val inode = Disk.Inode(text.toByteArray())
            disk.names[NOTE] = inode
            disk.names[OTHER] = inode
            phone.whole += text
        }
        fun now() = String(disk.names[NOTE]!!.bytes)
        val bom = if (random.nextInt(6) == 0) "\uFEFF" else ""
        put(bom + head + body)
        log += "nota <${now()}>"
        var torn = false
        fun look() { if (now() !in phone.whole && (phone.edits.isEmpty() || phone.edits.values.none { now() == String(it.after) || NoteWriter.isPartial(now().toByteArray(), it.before, it.after) })) torn = true }
        fun outside() {
            look()
            // Otro equipo, con una nota entera.
            if (phone.edits.values.any { NoteWriter.isPartial(disk.names[NOTE]!!.bytes, it.before, it.after) }) return
            val all = now().removePrefix(bom).split('\n').toMutableList()
            val from = if (head.isEmpty()) 0 else 3
            val lines = (from until all.size).filter { all[it].trimEnd('\r').isNotEmpty() }
            if (random.nextInt(4) == 0 && lines.isNotEmpty()) {
                val at = lines.random(random)
                val old = all[at].trimEnd('\r').replace("- [x] ", "- [ ] ")
                must -= old
                maybe += old
                if (random.nextBoolean()) all[at] = fresh("x").also { must += it } + (if (all[at].endsWith('\r')) "\r" else "") else all.removeAt(at)
            } else {
                val line = fresh("x").also { must += it }
                all.add(random.nextInt(from, all.size + 1), line)
            }
            put(bom + all.joinToString("\n").removeSuffix("\r"))
            log += "fuera <${now()}>"
        }
        val typed = LinkedHashSet<String>()
        fun Screen.write() {
            val all = text.split('\n').toMutableList()
            val from = if (head.isEmpty()) 0 else 3
            val lines = (from until all.size).filter { all[it].isNotEmpty() }
            if (random.nextInt(4) == 0 && lines.isNotEmpty()) {
                val at = lines.random(random)
                val old = all[at].replace("- [x] ", "- [ ] ")
                must -= old
                maybe += old
                typed -= old
                if (random.nextBoolean()) all[at] = fresh("m").also { typed += it } else all.removeAt(at)
            } else {
                all.add(random.nextInt(from, all.size + 1), fresh("m").also { typed += it })
            }
            type(all.joinToString("\n"))
            log += "escribe <$text>"
        }
        fun settle(screen: Screen?) {
            if (screen != null && !screen.onlyHere) { must += typed.filter { it !in maybe }; typed.clear() }
        }
        fun answers(c: EditorResult.Conflict) = Rewrite.Answers(NoteVersion.of(c.theirs), c.merged.conflicts.map { MergeChoice.Both })
        fun release(app: Phone.App) = app.appender.interrupted { true }.forEach {
            log += "pregunta por ${it.text} ${it.state}"
            // Pregunta: «mira si ya lo tiene». Se mira.
            try { if (now().removePrefix(bom).lines().any { l -> l.trimEnd('\r') == it.text.lines().last() }) app.appender.forget(it) else app.appender.release(it) } catch (_: IOException) {}
        }

        /** Cada vez que se abre la app: lo que siga en la otra dirección, a esta. */
        fun bring(app: Phone.App) {
            val from = if (note == NOTE) OTHER else NOTE
            if (from in phone.draftFiles || from in phone.edits || from in phone.texts) try { app.editing.move(from, note) } catch (_: IOException) {}
        }

        repeat(random.nextInt(1, 4)) { life ->
            val start = disk.steps
            val die = if (random.nextInt(3) > 0) start + random.nextInt(0, 260) else Int.MAX_VALUE
            val fail = if (faults && random.nextInt(2) == 0) (start + random.nextInt(0, 200)).let { it..it + listOf(0, 0, 1, 5, 40).random(random) } else IntRange.EMPTY
            disk.before = { if (it == die) throw Killed() else if (it in fail) throw IOException("EIO") }
            var screen: Screen? = null
            var adding: String? = null
            try {
                val app = phone.App()
                app.editing.recover { true }
                bring(app)
                release(app)
                var joined: Joined? = null
                repeat(random.nextInt(1, 9)) {
                    look()
                    val s = screen
                    if (s == null) {
                        if (random.nextInt(4) == 0) {
                            val to = if (note == NOTE) OTHER else NOTE
                            try {
                                log += "carpeta $to"
                                app.editing.move(note, to)
                            } catch (_: IOException) {}
                            note = to
                            // El aviso de una mezcla es de su carpeta.
                            joined = null
                        }
                        try {
                            screen = (app.editing.open(note) as? NoteEditing.Opened.Draft)?.let { Screen(app, note, it.draft, it.unsaved) }
                        } catch (_: IOException) {}
                        return@repeat
                    }
                    when (random.nextInt(if (toggles) 13 else 12)) {
                        0, 1, 2, 3 -> s.write()
                        4 -> { log += "deja"; s.keep(); settle(s) }
                        5, 6 -> {
                            log += "guarda"
                            var result = s.save()
                            settle(s)
                            if (result is EditorResult.Conflict && random.nextInt(3) > 0) { log += "las dos"; result = s.save(answers(result)); settle(s) }
                            log += "-> ${result?.javaClass?.simpleName} <${now()}>"
                            joined = (result as? EditorResult.Saved)?.joined ?: joined
                        }
                        7 -> joined?.let {
                            log += "separa"
                            // Lo escrito sin dejar va con ello.
                            val done = s.undo(it)
                            settle(s)
                            log += "-> $done <${now()}> campo <${s.text}>"
                            joined = null
                        }
                        8, 9 -> outside()
                        10 -> {
                            val line = fresh("g")
                            // La barra enseña lo que faltaba, y lo deja de borrador antes de mandarlo.
                            val whole = listOfNotNull(phone.texts[note], line).joinToString("\n")
                            phone.texts[note] = whole
                            adding = line
                            log += "agrega $line"
                            val result = app.appender.append(note, whole)
                            log += "-> $result"
                            must += line
                            adding = null
                        }
                        11 -> {
                            // Atrás: guarda, y se cierra si no está solo en la pantalla.
                            s.save()
                            settle(s)
                            if (!s.onlyHere) screen = null
                        }
                        12 -> {
                            val seen = TagName.nfc(now())
                            val box = NoteMarkdown.parse(seen).blocks.filterIsInstance<Block.Paragraphs>().flatMap { it.rich.spans.filterIsInstance<TaskBox>() }.randomOrNull(random) ?: return@repeat
                            log += "casilla ${box.line}"
                            try { app.editing.change(note, NoteEdit.Check(seen, TaskMark(box.line, box.column, box.checked))) } catch (_: IOException) {}
                        }
                    }
                }
                screen?.let { it.keep(); settle(it) }
            } catch (_: Killed) {
                log += "muere en ${disk.steps} <${now()}>"
                adding?.let { must += it }
            }
            maybe += typed
            typed.clear()
            disk.before = {}
            if (random.nextInt(2) == 0) outside()
        }
        // Todo vuelve a responder: se abre la app y se guarda lo que haya.
        val app = phone.App()
        app.editing.recover { true }
        bring(app)
        release(app)
        look()
        for (at in listOf(NOTE, OTHER)) {
            val open = app.editing.open(at) as NoteEditing.Opened.Draft
            if (!open.unsaved) continue
            log += "borrador final <${open.draft.text}> de <${String(open.draft.base)}>"
            val result = app.editing.save(open.draft)
            if (result is EditorResult.Conflict) app.editing.save(app.editing.draft(at)!!, answers(result))
        }
        log += "antes de agregar lo que falte"
        for (at in listOf(NOTE, OTHER)) phone.texts[at]?.let { text ->
            // Lo que quedó por agregar se ve en la barra: solo se agrega lo que no esté ya.
            val left = text.split('\n').filter { l -> now().removePrefix(bom).lines().none { it.trimEnd('\r').replace("- [x] ", "- [ ] ") == l } }
            if (left.isEmpty()) phone.texts.remove(at) else { phone.texts.remove(at); app.appender.append(at, left.joinToString("\n")) }
        }
        val end = now().trimStart('\uFEFF').split('\n').map { it.trimEnd('\r').replace("- [x] ", "- [ ] ") }
        val wrong = must.filter { it !in maybe && end.count { l -> l == it } != 1 && !(toggles && it in end) } +
            (if (toggles) emptyList() else maybe.filter { end.count { l -> l == it } > 1 })
        val rest = listOf(phone.draftFiles.size, phone.edits.size, phone.texts.size)
        when {
            wrong.isNotEmpty() -> "semilla $seed${if (torn) " ROTA" else ""}: ${wrong.map { it to end.count { l -> l == it } }} fin <${now()}>\n${log.joinToString("\n")}"
            rest.any { it != 0 } -> "semilla $seed: queda algo $rest"
            else -> null
        }
    }

    private fun stories(from: Int, count: Int, toggles: Boolean, faults: Boolean) {
        val wrong = ArrayList<String>()
        for (seed in from until from + cases(count)) run(Story(seed, toggles, faults))?.let { wrong += it.replace("\r", "␍") }
        fun loses(s: String) = Regex(", 0\\)").containsMatchIn(s.substringBefore(" fin <"))
        println("AZAR ${cases(count)} historias, ${wrong.size} mal: ${wrong.count(::loses)} pierden, ${wrong.count { !loses(it) }} repiten o dejan algo; pierden sin que la nota se rompiera: ${wrong.count { loses(it) && " ROTA" !in it.substringBefore(":") }}")
        for (s in wrong.filter(::loses).sortedBy { if (" ROTA" in it.substringBefore(":")) 1 else 0 }.take(200).sortedBy { it.length }.take(4)) println("PIERDE " + s.replace("   \n", "\u0001").replace("\n", "⏎").replace("\u0001", " ; "))
        for (s in wrong.filter { !loses(it) }.sortedBy { it.length }.take(3)) println("REPITE " + s.replace("   \n", "\u0001").replace("\n", "⏎").replace("\u0001", " ; "))
        assertEquals(emptyList(), wrong.sortedBy { it.length }.take(3), "${wrong.size} de ${cases(count)}")
    }

    @Test
    fun `azar 1 cierres, otro equipo, mezclas, Separar, agregar y cambio de carpeta`() = stories(10_000_000, 1_500_000, toggles = false, faults = false)

    @Test
    fun `azar 2 lo mismo con fallos de disco`() = stories(50_000_000, 3_000_000, toggles = false, faults = true)

    @Test
    fun `lo que se guardó sin saberse no se repite al seguir escribiendo`() {
        // De azar 2 (#52): falla quitar la anotación, o el guardado, que sí quedó, lo termina otro.
        for (seed in listOf(50_635_458, 51_540_887)) assertNull(run(Story(seed, toggles = false, faults = true)))
        // Lo mismo con algo agregado al final, y otro equipo que cambia la nota antes de saberse.
        for (seed in listOf(52_770_040, 50_209_138, 50_534_115, 51_795_557)) assertNull(run(Story(seed, toggles = false, faults = true)))
    }

    @Test
    fun `azar 3 lo mismo con casillas`() = stories(60_000_000, 3_000_000, toggles = true, faults = true)

    @Test
    fun `N1 una nota que otro equipo cambió no se toma por una a medias`() {
        // Dos casillas marcadas en el editor; la app muere tras escribir, y en la computadora se desmarca la primera.
        val before = "- [ ] a\n- [ ] b\n"
        val after = "- [x] a\n- [x] b\n"
        val phone = phone(before)
        phone.draftFiles[NOTE] = draft(before, after)
        phone.edits[NOTE] = PendingEdit(NOTE, after, before.toByteArray(), after.toByteArray(), PendingEdit.Kind.Rewrite)
        phone.disk.text = "- [ ] a\n- [x] b\n"
        phone.App().editing.recover { true }
        assertEquals("- [ ] a\n- [x] b\n", phone.disk.text)
    }

    @Test
    fun `N2 tras un cierre, un renglón viejo que quitó otro equipo no vuelve`() {
        val before = "a\nviejo\nb\n"
        val after = "a\nviejo\nb\nmio\n"
        val phone = phone(before)
        phone.draftFiles[NOTE] = draft(before, after)
        phone.edits[NOTE] = PendingEdit(NOTE, after, before.toByteArray(), after.toByteArray(), PendingEdit.Kind.Rewrite)
        phone.disk.text = "a\nb\nmio\n"
        val app = phone.App()
        app.editing.recover { true }
        val open = open(app)
        val result = if (open.unsaved) app.editing.save(open.draft) else null
        val asked = (result as? EditorResult.Conflict)?.merged?.conflicts
        if (result is EditorResult.Conflict) app.editing.save(app.editing.draft(NOTE)!!, Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both }))
        assertEquals("a\nb\nmio\n", phone.disk.text, "preguntó: $asked")
    }

    @Test
    fun `N5 morir al separar y elegir otra carpeta no pierde lo mío`() {
        // Sin fallos de disco. La mezcla está en la nota; «Separar» deja el borrador, se anota, y la app muere en cada paso.
        val lost = ArrayList<String>()
        for (die in 0..60) {
            val phone = phone("a\nb\nc\nd\n")
            val app = phone.App()
            val typed = "a\nb\nc\nd\nmio\n"
            phone.disk.text = "X\na\nb\nc\nd\n"
            val joined = assertNotNull(assertIs<EditorResult.Saved>(app.editing.save(draft("a\nb\nc\nd\n", typed))).joined)
            phone.disk.steps = 0
            phone.disk.before = { if (it == die) throw Killed() }
            val died = runCatching { app.editing.undo(joined) }.exceptionOrNull() is Killed
            phone.disk.before = {}
            if (!died) break
            // Se perdió el acceso a la carpeta: se elige otra vez, y la misma nota tiene otra dirección.
            phone.disk.names[OTHER] = phone.disk.names[NOTE]!!
            val later = phone.App()
            later.editing.move(NOTE, OTHER)
            later.editing.recover { true }
            val open = later.editing.open(OTHER) as NoteEditing.Opened.Draft
            if (open.unsaved) {
                val result = later.editing.save(open.draft)
                if (result is EditorResult.Conflict) later.editing.save(later.editing.draft(OTHER)!!, Rewrite.Answers(NoteVersion.of(result.theirs), result.merged.conflicts.map { MergeChoice.Both }))
            }
            val end = String(phone.disk.names[OTHER]!!.bytes)
            if ("mio" !in end) lost += "muere en $die: <$end>"
        }
        assertEquals(emptyList(), lost)
    }

    @Test
    fun `azar 4 casillas, sin fallos de disco`() = stories(40_000_000, 1_500_000, toggles = true, faults = false)

    // --- Mezclas al azar ---

    @Test
    fun `mezclas al azar, renglones únicos`() {
        val random = Random(5)
        val wrong = ArrayList<String>()
        repeat(cases(3_000_000)) {
            var n = 0
            val eols = if (random.nextInt(5) == 0) listOf("\n", "\r\n") else listOf(listOf("\n", "\r\n").random(random))
            val base = List(random.nextInt(0, 8)) { "b${n++}" + eols.random(random) }.joinToString("").let { if (random.nextBoolean()) it.trimEnd('\n', '\r') else it }
            fun edit(who: String): List<NoteLine> = lines(base).lines.flatMap { l ->
                when (random.nextInt(9)) {
                    0 -> listOf(NoteLine("$who${n++}", "\n"), l)
                    1 -> if (l.end.isEmpty()) listOf(NoteLine(l.text, "\n"), NoteLine("$who${n++}", "")) else listOf(l, NoteLine("$who${n++}", l.end))
                    2 -> listOf(NoteLine("$who${n++}", l.end))
                    3 -> if (l.end.isEmpty()) listOf(l) else emptyList()
                    else -> listOf(l)
                }
            }
            val mine = edit("m").joinToString("\n") { it.text }
            val theirs = NoteLines(random.nextInt(9) == 0, edit("x"))
            val ask = random.nextInt(4) == 0
            val merged = NoteMerge.merge(lines(base), mine, theirs, ask)
            val result = lines(String(merged.bytes(merged.conflicts.map { MergeChoice.Both })))
            val end = result.lines.map { it.text }
            fun fail(what: String) { if (wrong.size < 50) wrong += "$what ask=$ask base <$base> mío <$mine> llegó <${String(theirs.bytes())}> quedó <${String(result.bytes())}>".replace("\r", "␍") }
            val m = mine.split('\n').filter { it.isNotEmpty() }.toSet()
            val t = theirs.lines.map { it.text }.filter { it.isNotEmpty() }.toSet()
            val b = lines(base).lines.map { it.text }.filter { it.isNotEmpty() }.toSet()
            for (l in m + t) if (end.count { it == l } > 1) fail("repite $l")
            for (l in (m - b) + (t - b) + (m intersect t)) if (l !in end) fail("pierde $l")
            if (merged.conflicts.isEmpty()) for (l in b) if ((l !in m || l !in t) && l in end) fail("revive $l")
            if (end.any { '\r' in it }) fail("retorno suelto")
            if (result.bom != theirs.bom) fail("BOM")
            if (mine == lines(base).text && !merged.bytes(merged.conflicts.map { MergeChoice.Both }).contentEquals(theirs.bytes())) fail("sin tocar nada, cambia bytes")
            // Lo que ya estaba y no se tocó conserva su salto.
            val ends = theirs.lines.dropLast(1).associate { it.text to it.end }
            for (l in result.lines.dropLast(1)) ends[l.text]?.let { if (l.text.isNotEmpty() && it != l.end) fail("cambia el salto de ${l.text}") }
        }
        assertEquals(emptyList(), wrong.sortedBy { it.length }.take(4), "${wrong.size}+")
    }

    @Test
    fun `mezclas al azar, renglones repetidos`() {
        val random = Random(6)
        val wrong = ArrayList<String>()
        repeat(cases(3_000_000)) {
            val alphabet = listOf("", "a", "b", "- pan", "---")
            fun text(from: List<String>, who: String) = from.flatMap { l ->
                when (random.nextInt(8)) { 0 -> listOf(alphabet.random(random), l); 1 -> emptyList(); 2 -> listOf("$who${random.nextInt(1000)}"); else -> listOf(l) }
            }.ifEmpty { listOf("") }
            val base = List(random.nextInt(1, 9)) { alphabet.random(random) }
            val mine = text(base, "m")
            val theirs = text(base, "x")
            fun note(l: List<String>) = lines(l.joinToString("\n"))
            val merged = NoteMerge.merge(note(base), mine.joinToString("\n"), note(theirs))
            val end = String(merged.bytes(merged.conflicts.map { MergeChoice.Both })).split('\n')
            fun fail(what: String) { if (wrong.size < 50) wrong += "$what base $base mío $mine llegó $theirs quedó $end" }
            for (l in (mine + theirs).filter { it.matches(Regex("[mx]\\d+")) }.toSet()) if (end.none { it == l || it == "# $l" }) fail("pierde $l")
            // Si un lado no hizo nada, vale el otro tal cual.
            if (mine == base && end != theirs) fail("sin cambios aquí")
            if (theirs == base && end != mine) fail("sin cambios allá")
            if (mine == theirs && end != mine) fail("lo mismo en los dos")
        }
        assertEquals(emptyList(), wrong.sortedBy { it.length }.take(4), "${wrong.size}+")
    }

    @Test
    fun `frontmatter al azar con Las dos, ni claves repetidas ni nada perdido`() {
        val random = Random(8)
        val wrong = ArrayList<String>()
        repeat(cases(200_000)) {
            var n = 0
            val keys = listOf("tags", "title", "fecha", "alias")
            fun value(k: String) = when (random.nextInt(3)) { 0 -> listOf("$k: v${n++}"); 1 -> listOf("$k:", "  - v${n++}", "  - v${n++}"); else -> listOf("$k: [v${n++}]") }
            val base = keys.shuffled(random).take(random.nextInt(1, 4)).associateWith { value(it) }
            fun edit(): Map<String, List<String>> {
                val out = LinkedHashMap(base)
                repeat(random.nextInt(1, 3)) { val k = keys.random(random); if (random.nextInt(4) == 0) out.remove(k) else out[k] = value(k) }
                return out
            }
            fun note(f: Map<String, List<String>>) = "---\n" + f.values.flatten().joinToString("") { "$it\n" } + "---\ncuerpo\n"
            val (mine, theirs) = edit() to edit()
            val merged = NoteMerge.merge(lines(note(base)), note(mine), lines(note(theirs)))
            val end = String(merged.bytes(merged.conflicts.map { MergeChoice.Both }))
            fun fail(what: String) { if (wrong.size < 50) wrong += "$what base $base mío $mine llegó $theirs quedó <$end>" }
            val yaml = Frontmatter.split(end)?.yaml ?: return@repeat fail("sin frontmatter")
            val found = yaml.lines().filter { it.isNotEmpty() && it[0].isLetter() }.map { it.substringBefore(':') }
            if (found != found.distinct()) fail("clave repetida")
            if (runCatching { YamlNode.parse(yaml) }.isFailure) fail("ya no es YAML")
            val old = Regex("v\\d+").findAll(note(base)).map { it.value }.toSet()
            for (v in Regex("v\\d+").findAll(note(mine) + note(theirs)).map { it.value }.toSet() - old) if (!Regex("$v\\b").containsMatchIn(end)) fail("pierde $v")
        }
        assertEquals(emptyList(), wrong.sortedBy { it.length }.take(4), "${wrong.size}+")
    }

    // --- Tags y casillas ---

    @Test
    fun `T1 agregar un alias no quita los que el teléfono no entiende`() {
        val page = "---\naliases: [rs, mi alias]\n---\n"
        val seen = TagPage.of("rust", page)
        val after = TagPageEdit.apply(page, listOf(PageChange.Aliases(seen.aliases + "nuevo")))
        assertTrue(after == null || "mi alias" in after, "<$after>")
    }

    @Test
    fun `T2 cambiar el color no quita el comentario del renglón`() {
        val after = TagPageEdit.apply("---\ncolor: rojo  # el de la portada\n---\n", listOf(PageChange.Color(TagColor.Named("azul"))))
        assertEquals("---\ncolor: azul  # el de la portada\n---\n", after)
    }

    @Test
    fun `T3 al azar, una página conserva cada byte fuera del campo`() {
        val random = Random(31)
        val fields = mapOf(
            "title" to listOf("title: Rust  # a mano", "title: >\n  largo\n\n  color: no", "title: \"a\n\n  b\"", "title: é e\u0301 😀"),
            "color" to listOf("color: rojo", "\"color\": '#fa0'", "color:", "color   : rojo"),
            "aliases" to listOf("aliases: [rs]", "aliases:\n  - rs\n  - r-s", "aliases:\n- rs", "aliases: [rs,\n  r2]"),
            "parents" to listOf("parents: a", "parents:\n\n  - a\n\n  - b"),
            "x" to listOf("x: {color: 1}", "x:\n  color: verde\n  aliases: [no]", "x: |\n  color: no\n\n  # no", "x: &a [1]\ny: *a"),
        )
        val loose = listOf("# comentario é", "", "   ", "\t# tab", "#color: azul")
        val changes = listOf(PageChange.Color(TagColor.Named("azul")), PageChange.Color(null), PageChange.Icon(TagIcon.Emoji("🦀")), PageChange.Aliases(listOf("uno", "dos")), PageChange.Aliases(emptyList()), PageChange.Parents(listOf("z")))
        val wrong = ArrayList<String>()
        var done = 0
        repeat(cases(300_000)) {
            val eol = if (random.nextInt(3) == 0) "\r\n" else "\n"
            // Cada pedazo, con la clave de la que es.
            val parts = ArrayList<Pair<String?, String>>()
            for (key in fields.keys.shuffled(random).take(random.nextInt(0, 5))) {
                while (random.nextInt(4) == 0) parts += null to loose.random(random)
                parts += key to fields.getValue(key).random(random)
            }
            while (random.nextInt(4) == 0) parts += null to loose.random(random)
            fun bytes(s: String) = s.replace("\n", eol) + eol
            val head = (if (random.nextInt(5) == 0) "\uFEFF" else "") + "---$eol"
            val tail = "---$eol" + "color: cuerpo${eol}---$eol" + "e\u0301"
            val change = changes.random(random)
            val key = TagPageEdit.key(change)
            val page = head + parts.joinToString("") { bytes(it.second) } + tail
            val after = TagPageEdit.apply(page, listOf(change)) ?: return@repeat
            done++
            // Lo de fuera del campo, en orden: el renglón nuevo va donde estaba el campo, o antes de cerrar.
            val at = parts.indexOfFirst { it.first == key }
            val before = head + parts.take(if (at < 0) parts.size else at).joinToString("") { bytes(it.second) }
            val rest = (if (at < 0) "" else parts.drop(at + 1).joinToString("") { bytes(it.second) }) + tail
            val middle = if (after.startsWith(before) && after.endsWith(rest) && after.length >= before.length + rest.length) after.substring(before.length, after.length - rest.length) else null
            if (middle == null || middle.count { it == '\n' } > 1 || (middle.isNotEmpty() && !middle.endsWith(eol))) if (wrong.size < 50) wrong += "$change <$page> -> <$after>".replace("\r", "␍")
        }
        assertTrue(done > cases(100_000), "$done")
        assertEquals(emptyList(), wrong.sortedBy { it.length }.take(4), "${wrong.size}+")
    }

    private fun boxes(text: String) = NoteMarkdown.parse(TagName.nfc(text)).blocks.flatMap { b ->
        when (b) {
            is Block.Paragraphs -> b.rich.spans
            is Block.Heading -> b.rich.spans
            is Block.CalloutTitle -> b.rich.spans
            is Block.Table -> (b.header + b.rows.flatten()).flatMap { it.spans }
            else -> emptyList()
        }
    }.filterIsInstance<TaskBox>()

    @Test
    fun `C1 al azar con acentos sueltos, una casilla cambia su marca o ninguna`() {
        val random = Random(41)
        val pieces = listOf("- [ ] ", "- [x] ", "[ ]", "[x]", " ", "  ", "\t", "> ", "* ", "1. ", "e\u0301", "n\u0303", "texto", "😀", "%%", "`", "```", "\n", "\n", "\n", "\r\n", "- ", "[e\u0301]", "[✓]", "|", "---", "[!todo] ", "\u2028", "\uFEFF", "가".let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD) })
        val wrong = ArrayList<String>()
        var tapped = 0
        var refused = 0
        repeat(cases(600_000)) {
            val note = buildString { repeat(random.nextInt(1, 22)) { append(pieces.random(random)) } }
            for ((n, box) in boxes(note).withIndex()) {
                tapped++
                val result = NoteEditor.apply(note.toByteArray(), NoteEdit.Check(TagName.nfc(note), TaskMark(box.line, box.column, box.checked)))
                val after = (result as? EditResult.Edited)?.note?.let(::String)
                if (after == null) { refused++; continue }
                fun fail(what: String) { if (wrong.size < 50) wrong += "$what $n <$note> -> <$after>".replace("\r", "␍").replace("\u0301", "´") }
                val states = boxes(note).map { it.checked }
                val now = boxes(after).map { it.checked }
                if (now.size == states.size && now != states.mapIndexed { i, c -> if (i == n) !c else c }) fail("marca otra")
                if (now.size != states.size) fail("cambia cuántas hay")
                val gone = note.length - after.length
                if (gone !in 0..1) fail("cambia de más")
            }
        }
        println("CASILLAS $tapped tocadas, $refused rechazadas")
        assertEquals(emptyList(), wrong.sortedBy { it.length }.take(4), "${wrong.size}+")
    }

    @Test
    fun `C2 una casilla tras un comentario con acentos sueltos se puede marcar, y no marca la escondida`() {
        // Lo que guarda un Mac: acentos en dos piezas. La tarea va tras el cierre de un comentario.
        val note = "%%\nrevisio\u0301n %% - [ ] visible\n"
        val box = boxes(note).single()
        val result = NoteEditor.apply(note.toByteArray(), NoteEdit.Check(TagName.nfc(note), TaskMark(box.line, box.column, box.checked)))
        assertEquals(note.replace("[ ]", "[x]"), String(assertIs<EditResult.Edited>(result).note))
    }

    @Test
    fun `traza`() {
        TRACE = true
        for ((seed, toggles, faults) in EXTRA) println("TRAZA " + run(Story(seed, toggles, faults))?.replace("\n", "⏎")?.replace("⏎", "⏎").orEmpty().replace("]⏎", "]\n") + "\n")
        TRACE = false
    }

    private companion object {
        /** Los casos de cada prueba al azar: todos con -Pazar=largo; en CI, uno de cada cien. */
        fun cases(all: Int) = if (System.getProperty("azar") == "largo") all else all / 100

        var TRACE = false
        val EXTRA = System.getenv("SEMILLAS").orEmpty().split(',').filter { it.isNotEmpty() }.map { Triple(it.toInt(), it.toInt() >= 30_000_000 && it.toInt() !in 50_000_000 until 60_000_000, it.toInt() >= 20_000_000) }
        const val OTHER = "otra carpeta/nota"
    }
}
