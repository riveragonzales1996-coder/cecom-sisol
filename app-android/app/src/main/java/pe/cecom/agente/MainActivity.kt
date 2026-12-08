package pe.cecom.agente

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import pe.cecom.agente.ui.AppAgente
import pe.cecom.agente.ui.TemaCecom

/**
 * La única pantalla de la app. Girar el celular o cambiar el tema no la reinicia (ver el
 * manifiesto); si Android la cierra, al volver se lee todo de nuevo del servidor.
 */
class MainActivity : ComponentActivity() {

    private val alcance = MainScope()
    private lateinit var estado: EstadoApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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

    override fun onDestroy() {
        alcance.cancel()
        super.onDestroy()
    }
}
