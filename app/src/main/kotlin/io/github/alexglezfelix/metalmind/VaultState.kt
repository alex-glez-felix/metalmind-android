package io.github.alexglezfelix.metalmind

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.VaultFiles
import io.github.alexglezfelix.metalmind.core.VaultIndex
import kotlin.coroutines.cancellation.CancellationException

/** El índice del vault para una pantalla: primero el de la caché, después al día. */
@Stable
class VaultState {
    /** `null` mientras se lee la caché; después, al día con el vault. */
    var index by mutableStateOf<VaultIndex?>(null)
        private set

    /** Las imágenes del vault; `null` hasta que se lista. */
    var images by mutableStateOf<VaultImages?>(null)
        private set
    var reading by mutableStateOf(true)
        private set
    var readFailed by mutableStateOf(false)
        private set

    /** Cuántas veces se pidió releer el vault (al volver a la app, al guardar). */
    internal var refreshes by mutableIntStateOf(0)
        private set

    /** Releer el vault: solo las notas que cambiaron. */
    fun refresh() {
        refreshes++
    }

    /** La nota [id] ya no está: que no se vea mientras se relee el vault. */
    fun forget(id: String) {
        index = index?.without(id)
    }

    internal suspend fun load(context: Context, tree: Uri) {
        if (index == null) index = Vaults.cached(context, tree)
        if (images == null) images = Vaults.images(tree)
        try {
            index = Vaults.refresh(context, tree)
            images = Vaults.images(tree)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Sin acceso a la carpeta o con el proveedor fallando, queda lo de la caché.
            if (images == null) images = VaultImages(tree, VaultFiles.EMPTY)
            readFailed = true
            reading = false
            return
        }
        readFailed = false
        reading = false
    }
}

@Composable
fun rememberVaultState(tree: Uri): VaultState {
    val context = LocalContext.current
    val state = remember(tree) { VaultState() }
    // Al volver a la app se relee lo que cambió: la pantalla puede vivir mucho.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state.refresh() }
    LaunchedEffect(state, state.refreshes) { state.load(context, tree) }
    return state
}
