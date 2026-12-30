package pe.cecom.agente.logica

import android.app.NotificationManager
import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lo que la revisión del celular afirma de las alarmas (auditoría de la app, paquete A4, hallazgos
 * 246, 248 y 253): no dice «Listo» ni «sonará» si el celular puede no dejarlas sonar.
 */
class RevisionAlarmasTest {

    private val android8 = 26
    private val android11 = 30
    private val android14 = 34
    private val android16 = 36
    private val android17 = 37

    private fun sonido(
        canalConSonido: Boolean = true,
        volumenEnCero: Boolean = false,
        alarmasExactas: Boolean = true,
        noMolestar: RevisionAlarmas.NoMolestar = RevisionAlarmas.NoMolestar.DEJA_SONAR,
    ) = RevisionAlarmas.sonido(canalConSonido, volumenEnCero, alarmasExactas, noMolestar)

    // ------------------------------------------------------------------ hallazgo 248

    @Test
    fun enAndroid14RecienInstaladoElSonidoDeLasAlarmasNoSaleListo() {
        // El permiso «Alarmas y recordatorios» viene apagado: con la app cerrada puede no sonar.
        val exactas = RevisionAlarmas.alarmasExactas(android14, permitidas = false, permiso = false)
        assertFalse(exactas)
        assertEquals(RevisionAlarmas.Sonido.PUEDE_NO_SONAR, sonido(alarmasExactas = exactas))
        // Con el permiso (o con la batería sin restricciones, que también lo da), sí.
        assertEquals(
            RevisionAlarmas.Sonido.BIEN,
            sonido(alarmasExactas = RevisionAlarmas.alarmasExactas(android14, permitidas = true, permiso = true)),
        )
    }

    @Test
    fun antesDeAndroid12NoHaceFaltaEsePermiso() {
        assertTrue(RevisionAlarmas.alarmasExactas(android11, permitidas = null, permiso = null))
        assertTrue(RevisionAlarmas.alarmasExactas(android8, permitidas = false, permiso = false))
        // Desde Android 12, si no se le puede preguntar al celular, no se da por permitido.
        assertFalse(RevisionAlarmas.alarmasExactas(RevisionAlarmas.ANDROID_12, permitidas = null, permiso = null))
        assertEquals(Build.VERSION_CODES.S, RevisionAlarmas.ANDROID_12)
    }

    @Test
    fun enAndroid17NoBastaLaBateriaSinRestricciones() {
        // D286: el celular responde que sí por la batería, pero sin el permiso la app no puede sonar.
        assertTrue(RevisionAlarmas.alarmasExactas(android16, permitidas = true, permiso = false))
        assertFalse(RevisionAlarmas.alarmasExactas(android17, permitidas = true, permiso = false))
        assertFalse(RevisionAlarmas.alarmasExactas(android17, permitidas = true, permiso = null))
        assertFalse(RevisionAlarmas.alarmasExactas(android17, permitidas = false, permiso = true))
        assertTrue(RevisionAlarmas.alarmasExactas(android17, permitidas = true, permiso = true))
    }

    @Test
    fun loQueYaSeRevisabaSigueSaliendoPrimero() {
        assertEquals(RevisionAlarmas.Sonido.CANAL_SILENCIADO, sonido(canalConSonido = false, volumenEnCero = true, alarmasExactas = false))
        assertEquals(RevisionAlarmas.Sonido.VOLUMEN_EN_CERO, sonido(volumenEnCero = true, alarmasExactas = false))
    }

    // ------------------------------------------------------------------ hallazgo 253

    @Test
    fun conNoMolestarEnSilencioTotalNoSaleListo() {
        val efecto = RevisionAlarmas.noMolestar(NotificationManager.INTERRUPTION_FILTER_NONE, android14, categorias = null)
        assertEquals(RevisionAlarmas.NoMolestar.CALLA, efecto)
        assertEquals(RevisionAlarmas.Sonido.NO_MOLESTAR_LAS_CALLA, sonido(noMolestar = efecto))
        // En cualquier Android.
        assertEquals(
            RevisionAlarmas.NoMolestar.CALLA,
            RevisionAlarmas.noMolestar(NotificationManager.INTERRUPTION_FILTER_NONE, android8, categorias = null),
        )
    }

    @Test
    fun enSoloPrioridadDependeDeSiDejaPasarLasAlarmas() {
        val prioridad = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        val conAlarmas = NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS or NotificationManager.Policy.PRIORITY_CATEGORY_CALLS
        val sinAlarmas = NotificationManager.Policy.PRIORITY_CATEGORY_CALLS or NotificationManager.Policy.PRIORITY_CATEGORY_MESSAGES
        assertEquals(RevisionAlarmas.NoMolestar.DEJA_SONAR, RevisionAlarmas.noMolestar(prioridad, android14, conAlarmas))
        assertEquals(RevisionAlarmas.NoMolestar.CALLA, RevisionAlarmas.noMolestar(prioridad, android14, sinAlarmas))
        assertEquals(RevisionAlarmas.NoMolestar.CALLA, RevisionAlarmas.noMolestar(prioridad, android14, 0))
        // Antes de Android 9 las alarmas pasaban siempre en ese modo.
        assertEquals(RevisionAlarmas.NoMolestar.DEJA_SONAR, RevisionAlarmas.noMolestar(prioridad, android8, sinAlarmas))
        assertEquals(Build.VERSION_CODES.P, RevisionAlarmas.ANDROID_9)
    }

    @Test
    fun siElCelularNoDejaLeerElModoNoSeAfirmaNada() {
        val efecto = RevisionAlarmas.noMolestar(NotificationManager.INTERRUPTION_FILTER_PRIORITY, android14, categorias = null)
        assertEquals(RevisionAlarmas.NoMolestar.NO_SE_SABE, efecto)
        // Ni «Listo» ni «Falta»: se le pide al agente que la pruebe.
        assertEquals(RevisionAlarmas.Sonido.NO_MOLESTAR_SIN_COMPROBAR, sonido(noMolestar = efecto))
    }

    @Test
    fun sinNoMolestarOConSoloAlarmasSuena() {
        for (filtro in listOf(
            NotificationManager.INTERRUPTION_FILTER_ALL,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
            NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
        )) {
            assertEquals(RevisionAlarmas.NoMolestar.DEJA_SONAR, RevisionAlarmas.noMolestar(filtro, android14, categorias = null))
        }
        assertEquals(RevisionAlarmas.Sonido.BIEN, sonido())
    }

    @Test
    fun losNumerosDeNoMolestarSonLosDeAndroid() {
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, RevisionAlarmas.SOLO_PRIORIDAD)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_NONE, RevisionAlarmas.SILENCIO_TOTAL)
        assertEquals(NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS, RevisionAlarmas.CATEGORIA_ALARMAS)
    }

    // ------------------------------------------------------------------ hallazgo 246

    @Test
    fun elInicioAdvierteSiFaltaAlgoDeLoQueLaAlarmaNecesita() {
        assertFalse(RevisionAlarmas.alarmaPuedeFallar(notificaciones = true, bateriaSinRestriccion = true, alarmasExactas = true))
        assertTrue(RevisionAlarmas.alarmaPuedeFallar(notificaciones = false, bateriaSinRestriccion = true, alarmasExactas = true))
        assertTrue(RevisionAlarmas.alarmaPuedeFallar(notificaciones = true, bateriaSinRestriccion = false, alarmasExactas = true))
        assertTrue(RevisionAlarmas.alarmaPuedeFallar(notificaciones = true, bateriaSinRestriccion = true, alarmasExactas = false))
    }

    @Test
    fun enUnAndroidAnteriorAl12ConTodoListoNoSeAdvierte() {
        // Ese permiso no existe ahí: no puede ser lo que falte.
        val exactas = RevisionAlarmas.alarmasExactas(android11, permitidas = null, permiso = null)
        assertFalse(RevisionAlarmas.alarmaPuedeFallar(notificaciones = true, bateriaSinRestriccion = true, alarmasExactas = exactas))
    }
}
