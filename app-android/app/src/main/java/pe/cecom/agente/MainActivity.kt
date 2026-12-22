package pe.cecom.agente

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import pe.cecom.agente.ui.AppAgente
import pe.cecom.agente.ui.TemaCecom

/**
 * La única pantalla de la app. Girar el celular o cambiar el tema no la reinicia (ver el
 * manifiesto); si Android la cierra, al volver se lee todo de nuevo del servidor.
 *
 * Tocar un aviso de la app tampoco la reinicia (hallazgos 229 y 249): el manifiesto la declara
 * «singleTop», así que Android trae al frente la que ya está abierta y solo pasa por [onResume].
 * Los avisos no traen datos: por eso no hace falta atender onNewIntent.
 */
class MainActivity : ComponentActivity() {

    private val alcance = MainScope()
    private lateinit var estado: EstadoApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Pantallas siempre claras (D212): la barra de arriba y la de abajo, con íconos oscuros.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        estado = EstadoApp(applicationContext, alcance)
        setContent {
            TemaCecom {
                AppAgente(estado)
            }
        }
        estado.arrancar()
    }

    override fun onResume() {
        super.onResume()
        // El agente pudo cambiar permisos o ajustes fuera de la app: la revisión se recalcula.
        estado.alVolver()
    }

    override fun onStop() {
        // Hallazgo 244: la ocurrencia que quedó anotada al abrir la cámara se pone al día con lo
        // último que escribió el agente, por si Android cierra la app mientras no está a la vista.
        estado.alOcultarse()
        super.onStop()
    }

    override fun onDestroy() {
        alcance.cancel()
        super.onDestroy()
    }
}
