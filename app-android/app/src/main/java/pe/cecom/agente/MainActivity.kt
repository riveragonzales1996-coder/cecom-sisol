package pe.cecom.agente

import android.content.Intent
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
 * «singleTop», así que Android trae al frente la que ya está abierta y pasa por [onNewIntent] y
 * después por [onResume]. Los avisos no traen datos, pero el toque sí es una orden: el agente
 * quiere ir a hacer lo que el aviso le pide (segunda revisión de la auditoría).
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // El agente tocó un aviso (o la alarma) con la app ya abierta. Antes de «singleTop» ese toque
        // la reiniciaba y por eso llegaba siempre al inicio; ahora, si quedó en un resultado («Reporte
        // registrado», «Mi semana»…), se le lleva al inicio, donde está «Enviar mi reporte». Lo que
        // esté escribiendo se queda como está. No se mira el aviso: Android también puede pasar por
        // aquí al tocar el ícono de la app, y la regla vale igual.
        estado.alTocarAviso()
    }

    override fun onResume() {
        super.onResume()
        // El agente pudo cambiar permisos o ajustes fuera de la app: la revisión se recalcula. Y la
        // app anota que está a la vista: ya puede empezar el envío de la ubicación (hallazgo 280).
        estado.alVolver()
    }

    override fun onStop() {
        // Hallazgo 244: la ocurrencia que quedó anotada al abrir la cámara se pone al día con lo
        // último que escribió el agente, por si Android cierra la app mientras no está a la vista.
        // Hallazgo 280: y la app anota que está oculta, para no empezar el envío de la ubicación así.
        estado.alOcultarse()
        super.onStop()
    }

    override fun onDestroy() {
        alcance.cancel()
        super.onDestroy()
    }
}
