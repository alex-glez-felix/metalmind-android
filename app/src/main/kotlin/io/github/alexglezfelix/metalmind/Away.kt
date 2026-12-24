package io.github.alexglezfelix.metalmind

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.alexglezfelix.metalmind.core.StartScreen

/** Cuánto se estuvo fuera de la app desde esta pantalla (ver [StartScreen.isStale]). */
@Stable
class Away internal constructor(private val leftAt: MutableLongState) {
    private var inside = false

    /** Se abre otra pantalla de la app encima: volver de ella no es volver a la app. */
    fun goInside() {
        inside = true
    }

    internal fun stopped() {
        leftAt.longValue = if (inside) 0 else System.currentTimeMillis()
        inside = false
    }

    internal fun returned(): Boolean {
        val stale = StartScreen.isStale(leftAt.longValue, System.currentTimeMillis())
        leftAt.longValue = 0
        return stale
    }
}

/** [onReturn] se llama cada vez que la pantalla vuelve a verse; con `true`, tras un rato fuera. */
@Composable
fun rememberAway(onReturn: (Boolean) -> Unit): Away {
    val leftAt = rememberSaveable { mutableLongStateOf(0) }
    val away = remember { Away(leftAt) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { away.stopped() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onReturn(away.returned()) }
    return away
}
