package pe.cecom.agente.logica

import android.content.pm.ServiceInfo
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Con qué tipo de servicio suena la alarma en cada Android (D286). */
class TipoAlarmaTest {

    private val conSegundoIntento = listOf(TipoAlarma.DE_ALARMA, TipoAlarma.CORTO)
    private val unSoloIntento = listOf(TipoAlarma.DE_ALARMA)

    @Test
    fun deAndroid14A16HaySegundoIntento() {
        for (android in 34..36) {
            assertEquals(conSegundoIntento, TipoAlarma.intentos(android, aLaVistaOEnTurno = true))
            assertEquals(conSegundoIntento, TipoAlarma.intentos(android, aLaVistaOEnTurno = false))
        }
    }

    @Test
    fun enAndroid17ElServicioCortoSoloSeUsaSiSeVaAOir() {
        for (android in 37..38) {
            // Las rondas suenan durante el turno: no se pierden.
            assertEquals(conSegundoIntento, TipoAlarma.intentos(android, aLaVistaOEnTurno = true))
            // En su casa, con la app cerrada, quedaría mudo: suena la notificación.
            assertEquals(unSoloIntento, TipoAlarma.intentos(android, aLaVistaOEnTurno = false))
        }
    }

    @Test
    fun antesDeAndroid14BastaUnIntento() {
        for (android in 26..33) assertEquals(unSoloIntento, TipoAlarma.intentos(android, aLaVistaOEnTurno = true))
    }

    @Test
    fun losNumerosSonLosDeAndroid() {
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED, TipoAlarma.DE_ALARMA)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE, TipoAlarma.CORTO)
        assertEquals(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, TipoAlarma.ANDROID_14)
    }

    @Test
    fun laAlarmaCabeDeSobraEnElServicioCorto() {
        val tresMinutos = 3 * Agenda.MINUTO_MS
        assertTrue(Agenda.SUENA_RONDA_MS + Agenda.SUENA_ASISTENCIA_MS < tresMinutos)
    }
}
