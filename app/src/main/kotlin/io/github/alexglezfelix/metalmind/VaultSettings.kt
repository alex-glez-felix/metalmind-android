package io.github.alexglezfelix.metalmind

import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.alexglezfelix.metalmind.core.DailyNote
import io.github.alexglezfelix.metalmind.core.DrawerSection
import io.github.alexglezfelix.metalmind.core.NoteTemplate
import io.github.alexglezfelix.metalmind.core.StartScreen

/** La carpeta del vault elegida, con su permiso persistente, qué se ve al abrir la app y cómo quedó el panel lateral. */
class VaultSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    /** La carpeta guardada, si todavía hay permiso para escribir en ella. */
    val folder: Uri?
        get() {
            val uri = prefs.getString(KEY_TREE, null)?.let(Uri::parse) ?: return null
            val granted = context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
            return uri.takeIf { granted }
        }

    /** Si se eligió una carpeta y ya no hay permiso para usarla. */
    val folderLost: Boolean get() = prefs.contains(KEY_TREE) && folder == null

    var start: StartScreen
        get() = StartScreen.of(prefs.getString(KEY_START, null))
        set(screen) = prefs.edit().putString(KEY_START, screen.key).apply()

    /** Las secciones plegadas del panel lateral. */
    var closedSections: Set<DrawerSection>
        get() = DrawerSection.closed(prefs.getStringSet(KEY_CLOSED, null))
        set(closed) = prefs.edit().putStringSet(KEY_CLOSED, DrawerSection.keys(closed)).apply()

    /** La carpeta de plantillas dentro del vault. La del escritorio va en `~/.config`, que no se sincroniza. */
    var templatesFolder: String
        get() = prefs.getString(KEY_TEMPLATES, null) ?: NoteTemplate.DEFAULT_FOLDER
        set(folder) = prefs.edit().putString(KEY_TEMPLATES, folder).apply()

    /** Dónde va la nota del día y con qué nace. */
    var daily: DailyNote
        get() = DailyNote().let {
            DailyNote(
                prefs.getString(KEY_DAILY_FOLDER, null) ?: it.folder,
                prefs.getString(KEY_DAILY_FORMAT, null) ?: it.format,
                prefs.getString(KEY_DAILY_TEMPLATE, null),
            )
        }
        set(daily) = prefs.edit()
            .putString(KEY_DAILY_FOLDER, daily.folder)
            .putString(KEY_DAILY_FORMAT, daily.format)
            .putString(KEY_DAILY_TEMPLATE, daily.template)
            .apply()

    /** Si la app puede cambiar notas que ya existen (docs/edicion.md). Apagado mientras no se pida. */
    var editNotes: Boolean
        get() = prefs.getBoolean(KEY_EDIT, false)
        set(allowed) = prefs.edit().putBoolean(KEY_EDIT, allowed).apply()

    fun choose(tree: Uri) {
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(tree, FLAGS)
        // Soltar la anterior: la app no debe quedarse con acceso a carpetas que ya no usa.
        resolver.persistedUriPermissions
            .filter { it.uri != tree }
            .forEach {
                val flags = (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                resolver.releasePersistableUriPermission(it.uri, flags)
            }
        prefs.edit().putString(KEY_TREE, tree.toString()).apply()
    }

    fun forget() {
        prefs.edit().remove(KEY_TREE).apply()
    }

    private companion object {
        const val KEY_TREE = "tree"
        const val KEY_START = "al_abrir"
        const val KEY_TEMPLATES = "plantillas"
        const val KEY_DAILY_FOLDER = "diario_carpeta"
        const val KEY_DAILY_FORMAT = "diario_formato"
        const val KEY_DAILY_TEMPLATE = "diario_plantilla"
        const val KEY_EDIT = "modificar_notas"
        const val KEY_CLOSED = "secciones_plegadas"
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
