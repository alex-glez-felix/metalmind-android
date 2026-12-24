package io.github.alexglezfelix.metalmind

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** Cómo se abre la captura. */
object CaptureLaunch {
    const val EXTRA_FROM_HOME = "desde_inicio"

    /** El nombre de la plantilla con la que empieza. */
    const val EXTRA_TEMPLATE = "plantilla"

    /** El tag que pide esa plantilla, si no se eligió a mano. */
    const val EXTRA_TAG = "tag"

    /** El nombre de la plantilla que se va a escribir. */
    const val EXTRA_NEW_TEMPLATE = "plantilla_nueva"

    /** La ruta, sin `.md`, de la nota del día que se va a empezar. */
    const val EXTRA_DAILY = "nota_del_dia"

    /**
     * Directo, desde fuera de Inicio: el tile, el widget y "Al abrir la app:
     * Captura". Si ya hay una captura abierta, vuelve esa con su borrador
     * (cerrando la búsqueda que tuviera encima) en vez de abrir otra.
     */
    fun intent(context: Context): Intent =
        Intent(context, CaptureActivity::class.java)
            .setAction(CaptureActivity.ACTION_CAPTURE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** Encima de Inicio: Atrás vuelve ahí. Con [template], empieza con esa plantilla; con [tag], porque la pide ese tag. */
    fun fromHome(context: Context, template: String? = null, tag: String? = null): Intent =
        Intent(context, CaptureActivity::class.java)
            .putExtra(EXTRA_FROM_HOME, true)
            .putExtra(EXTRA_TEMPLATE, template)
            .putExtra(EXTRA_TAG, tag)

    /** Encima de Inicio, para escribir la plantilla nueva [name]. */
    fun newTemplate(context: Context, name: String): Intent =
        Intent(context, CaptureActivity::class.java).putExtra(EXTRA_FROM_HOME, true).putExtra(EXTRA_NEW_TEMPLATE, name)

    /** Encima de Inicio, para empezar la nota del día [path], con [template] si tiene. */
    fun daily(context: Context, path: String, template: String?): Intent =
        fromHome(context, template).putExtra(EXTRA_DAILY, path)

    fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            intent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
