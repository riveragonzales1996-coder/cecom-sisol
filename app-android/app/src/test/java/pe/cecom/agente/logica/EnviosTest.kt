package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reglas de lo que la app guarda para enviar después (auditoría de la app, paquete A2): cuándo un
 * envío se repite solo, cuándo un reporte guardado espera a las ubicaciones y qué carpetas de fotos
 * se pueden borrar.
 */
class EnviosTest {

    private fun ubicacion(relojInternoMs: Long, horaCelularMs: Long, arranque: Int? = 7) = Pendiente(
        uuid = "u-$relojInternoMs-$horaCelularMs",
        latitud = -12.05,
        longitud = -77.03,
        precision = 8.0,
        bateria = 50,
        horaCelularMs = horaCelularMs,
        relojInternoMs = relojInternoMs,
        arranque = arranque,
        secuencia = 1,
        simulada = false,
        proveedor = "gps",
    )

    // ------------------------------------------------------------------ hallazgo 235

    @Test
    fun siElServidorEstaOcupadoOCaidoElEnvioSeRepiteSolo() {
        for (estado in listOf(429, 500, 502, 503, 504)) {
            assertTrue("Con $estado el servidor no decidió nada: se guarda y se reintenta", Envios.seReintenta(estado))
        }
    }

    @Test
    fun siElServidorDecidioNoSeRepite() {
        for (estado in listOf(200, 400, 401, 403, 404, 409, 422)) {
            assertFalse("Con $estado reenviarlo no lo arreglaría", Envios.seReintenta(estado))
        }
    }

    // ------------------------------------------------------------------ hallazgo 258

    @Test
    fun unaUbicacionMasNuevaQueElReporteNoLoFrena() {
        // El turno terminó con una ubicación en la cola, tomada DESPUÉS del reporte.
        val cola = listOf(ubicacion(relojInternoMs = 9_000, horaCelularMs = 1_009_000))
        assertFalse(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = cola))
    }

    @Test
    fun unaUbicacionAnteriorAlReporteSiLoFrena() {
        // El servidor decide con la ubicación de ese momento (regla 1): tiene que llegar antes.
        val cola = listOf(ubicacion(relojInternoMs = 3_000, horaCelularMs = 1_003_000))
        assertTrue(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = cola))
    }

    @Test
    fun laDelMismoInstanteTambienLoFrena() {
        val cola = listOf(ubicacion(relojInternoMs = 5_000, horaCelularMs = 1_005_000))
        assertTrue(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = cola))
    }

    @Test
    fun conLaColaVaciaNoEsperaNada() {
        assertFalse(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = emptyList()))
    }

    @Test
    fun siElCelularSeReinicioSeComparaConLaHoraDelCelular() {
        // Otro encendido: el reloj interno empezó de cero y ya no sirve para comparar.
        val anterior = listOf(ubicacion(relojInternoMs = 900_000, horaCelularMs = 1_003_000, arranque = 6))
        assertTrue(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = anterior))
        val posterior = listOf(ubicacion(relojInternoMs = 100, horaCelularMs = 1_009_000, arranque = 8))
        assertFalse(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = posterior))
        // Sin número de encendido en alguno de los dos, lo mismo.
        val sinNumero = listOf(ubicacion(relojInternoMs = 100, horaCelularMs = 1_003_000, arranque = null))
        assertTrue(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = null, reporteHoraMs = 1_005_000, cola = sinNumero))
    }

    @Test
    fun bastaUnaAnteriorEntreVariasParaEsperar() {
        val cola = listOf(
            ubicacion(relojInternoMs = 9_000, horaCelularMs = 1_009_000),
            ubicacion(relojInternoMs = 4_000, horaCelularMs = 1_004_000),
        )
        assertTrue(Envios.reporteEspera(reporteRelojMs = 5_000, reporteArranque = 7, reporteHoraMs = 1_005_000, cola = cola))
    }

    // ------------------------------------------------------------------ hallazgo 260

    @Test
    fun soloSeBorranLasCarpetasDeFotosQueYaNoSonDeNada() {
        val carpetas = listOf("captura", "espera-senal", "a-medio-escribir", "huerfana-1", "huerfana-2")
        assertEquals(
            listOf("huerfana-1", "huerfana-2"),
            Envios.carpetasSinDueno(carpetas, conservar = setOf("espera-senal", "a-medio-escribir"), capturas = "captura"),
        )
    }

    @Test
    fun sinNadaQueConservarLaCarpetaDeLaCamaraIgualSeQueda() {
        assertEquals(listOf("vieja"), Envios.carpetasSinDueno(listOf("captura", "vieja"), emptySet(), "captura"))
        assertEquals(emptyList<String>(), Envios.carpetasSinDueno(emptyList(), emptySet(), "captura"))
    }

    // ------------------------------------------------------------------ hallazgo 295

    @Test
    fun elPermisoQueFaltaSeAvisaAlCambiarOCadaDiezMinutos() {
        val diezMin = 10L * 60 * 1000
        assertTrue("La primera vez", Envios.tocaAvisarPermiso("APROXIMADA", ultimo = null, haceMs = 0))
        assertTrue("Cambió", Envios.tocaAvisarPermiso("NINGUNO", ultimo = "APROXIMADA", haceMs = 1_000))
        // Sigue igual: no se repite en cada lectura del inicio (cada 90 segundos), solo a los 10 minutos.
        assertFalse(Envios.tocaAvisarPermiso("APROXIMADA", ultimo = "APROXIMADA", haceMs = 90_000))
        assertFalse(Envios.tocaAvisarPermiso("APROXIMADA", ultimo = "APROXIMADA", haceMs = diezMin - 1))
        assertTrue(Envios.tocaAvisarPermiso("APROXIMADA", ultimo = "APROXIMADA", haceMs = diezMin))
    }
}
