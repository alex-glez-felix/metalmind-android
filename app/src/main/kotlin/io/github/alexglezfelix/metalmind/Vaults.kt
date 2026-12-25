package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import io.github.alexglezfelix.metalmind.core.VaultIndex
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * El índice del vault en memoria, compartido por la captura y la búsqueda
 * mientras la app vive: pasar de una a otra no vuelve a leer la caché, y
 * buscar nunca lee el vault, solo el índice.
 */
object Vaults {
    /** [images] es `null` hasta que se lista el vault: no están en la caché. */
    private class Loaded(val tree: Uri, val index: VaultIndex, val images: VaultImages?)

    @Volatile
    private var loaded: Loaded? = null
    private val refreshing = Mutex()

    /** Lo que ya hay, enseguida: en memoria o, si no, de la caché de la app. */
    suspend fun cached(context: Context, tree: Uri): VaultIndex = withContext(Dispatchers.IO) {
        loaded?.takeIf { it.tree == tree }?.index
            ?: VaultCache(context.applicationContext, tree).cached().also { loaded = Loaded(tree, it, null) }
    }

    /**
     * Al día con el vault: solo relee las notas que cambiaron. Una a la vez;
     * si la captura y la búsqueda lo piden juntas, la segunda parte del
     * resultado de la primera y ya casi no tiene nada que leer.
     */
    suspend fun refresh(context: Context, tree: Uri): VaultIndex = withContext(Dispatchers.IO) {
        refreshing.withLock {
            val cache = VaultCache(context.applicationContext, tree)
            val base = loaded?.takeIf { it.tree == tree }?.index ?: cache.cached()
            val now = cache.refresh(base)
            loaded = Loaded(tree, now.index, VaultImages(tree, now.images))
            now.index
        }
    }

    /**
     * Dónde van las páginas de tag, leído del vault ahora: el índice puede ser
     * todavía el de otra vez, o estar vacío. Usa el disco.
     *
     * @throws IOException si no se pudo leer: no se adivina.
     */
    fun tagsFolder(context: Context, tree: Uri): String =
        VaultCache(context.applicationContext, tree).tagsFolder() ?: throw IOException(context.getString(R.string.config_unreadable))

    /** Las imágenes del vault, de la última vez que se puso al día. */
    fun images(tree: Uri): VaultImages? = loaded?.takeIf { it.tree == tree }?.images
}
