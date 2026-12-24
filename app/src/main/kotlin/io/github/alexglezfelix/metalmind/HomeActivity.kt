package io.github.alexglezfelix.metalmind

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.alexglezfelix.metalmind.core.StartScreen

/** Lo que abre el icono de la app: Inicio o, si así se eligió en Ajustes, la captura. */
class HomeActivity : ComponentActivity() {
    /** Cuántas veces se pidió volver a Inicio con esta pantalla ya abierta. */
    private var homeRequests by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val settings = VaultSettings(applicationContext)
        val fromIcon = savedInstanceState == null && intent.action == Intent.ACTION_MAIN
        if (fromIcon && settings.start == StartScreen.Capture) {
            // Sin componer nada: la captura no tarda más que cuando era lo que abría el icono.
            toCapture()
            return
        }
        setContent {
            MetalmindTheme {
                HomeScreen(
                    settings = settings,
                    homeRequests = homeRequests,
                    onCapture = { template, tag -> startActivity(CaptureLaunch.fromHome(this, template, tag)) },
                    onDaily = { path, template -> startActivity(CaptureLaunch.daily(this, path, template)) },
                    onNewTemplate = { name -> startActivity(CaptureLaunch.newTemplate(this, name)) },
                    onSearch = { startActivity(Intent(this, SearchActivity::class.java)) },
                    onStartWithCapture = ::toCapture,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_HOME) homeRequests++
    }

    private fun toCapture() {
        startActivity(CaptureLaunch.intent(this).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
    }

    companion object {
        private const val ACTION_HOME = "io.github.alexglezfelix.metalmind.INICIO"

        /** Volver a Inicio desde otra pantalla de la app, cerrando las que tenga encima. */
        fun intent(context: Context): Intent =
            Intent(context, HomeActivity::class.java)
                .setAction(ACTION_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
