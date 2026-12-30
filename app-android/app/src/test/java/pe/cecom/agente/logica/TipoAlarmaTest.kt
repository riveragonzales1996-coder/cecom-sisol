package pe.cecom.agente.logica

import android.content.pm.ServiceInfo
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Con qué tipo de servicio suena la alarma en cada Android (D286). */
class TipoAlarmaTest {

    @Test
    fun deAndroid14A16HaySegundoIntentoSinElPermiso() {
        for (android in 34..36) {
            assertEquals(listOf(TipoAlarma.DE_ALARMA, TipoAlarma.CORTO), TipoAlarma.intentos(android))
        }
    }

    @Test
    fun enAndroid17ElServicioCortoNoSeUsaPorqueQuedaMudo() {
        assertEquals(listOf(TipoAlarma.DE_ALARMA), TipoAlarma.intentos(37))
        assertEquals(listOf(TipoAlarma.DE_ALARMA), TipoAlarma.intentos(38))
    }

    @Test
    fun antesDeAndroid14BastaUnIntento() {
        for (android in 26..33) assertEquals(listOf(TipoAlarma.DE_ALARMA), TipoAlarma.intentos(android))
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
