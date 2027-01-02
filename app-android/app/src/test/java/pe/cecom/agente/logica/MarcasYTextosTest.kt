package pe.cecom.agente.logica

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarcasYTextosTest {

    @Test
    fun familiaDeLaMarca() {
        assertEquals(Marcas.Familia.XIAOMI, Marcas.familia("Xiaomi", "Redmi"))
        assertEquals(Marcas.Familia.XIAOMI, Marcas.familia("Xiaomi", "POCO"))
        assertEquals(Marcas.Familia.SAMSUNG, Marcas.familia("samsung", "samsung"))
        assertEquals(Marcas.Familia.OPPO, Marcas.familia("realme", "realme"))
        assertEquals(Marcas.Familia.VIVO, Marcas.familia("vivo", "vivo"))
        assertEquals(Marcas.Familia.MOTOROLA, Marcas.familia("motorola", "moto"))
        assertEquals(Marcas.Familia.OTRA, Marcas.familia("Google", "google"))
    }

    @Test
    fun pasosParaXiaomi() {
        val pasos = Marcas.pasos(Marcas.Familia.XIAOMI, "CECOM Control")
        assertTrue(pasos.any { "Sin restricciones" in it })
        assertTrue(pasos.any { "Inicio automático" in it })
        assertTrue(pasos.all { it.endsWith(".") })
        assertTrue(Marcas.pasos(Marcas.Familia.OTRA, "CECOM Control").isEmpty())
    }

    @Test
    fun pasosDeLaBateria() {
        // D286: el agente lo hace a mano. Los nombres de los botones cambian con la marca y la versión.
        for (familia in Marcas.Familia.entries) {
            val pasos = Marcas.pasosBateria(familia, "CECOM Control")
            assertTrue(pasos.any { "«CECOM Control»" in it })
            assertTrue(pasos.first().contains("elige «Todas"))
            assertTrue(pasos.last().contains("aquí debe decir «Listo»"))
            assertTrue(pasos.all { it.endsWith(".") })
        }
        val android = Marcas.pasosBateria(Marcas.Familia.XIAOMI, "CECOM Control")
        assertTrue(android.any { "«No optimizar»" in it && "confirma con «Listo»" in it })
        // Apagar ese interruptor deja la app restringida y corta el envío del turno.
        // Con él apagado, además, «Sin restricciones» no se puede elegir.
        assertTrue(android.any { "«Permitir uso en segundo plano», no lo apagues; si está apagado, préndelo" in it })
        assertTrue(Marcas.pasosBateria(Marcas.Familia.SAMSUNG, "CECOM Control").any { "apaga su interruptor" in it })
        assertTrue(Marcas.pasosBateria(Marcas.Familia.HUAWEI, "CECOM Control").any { "«No permitir»" in it })
    }

    @Test
    fun codigosDelServidorEnPalabras() {
        assertEquals("Turno de noche", Textos.turno("NOCTURNO"))
        assertEquals("Retén", Textos.tipo("RETEN"))
        assertEquals("Sur", Textos.zona("SUR"))
        assertNull(Textos.relevo(null))
        assertEquals("Tu llegada todavía no está registrada.", Textos.relevo("PENDIENTE"))
        assertEquals("Estado del relevo: otro_estado", Textos.relevo("OTRO_ESTADO"))
    }

    @Test
    fun elAhorroDeBateriaSoloCuentaSiCortaLaUbicacion() {
        // Hallazgo 219: encendido y en uno de los tres modos que apagan o frenan la ubicación con la
        // pantalla apagada.
        assertTrue(AhorroBateria.cortaUbicacion(true, AhorroBateria.GPS_APAGADO_CON_PANTALLA_APAGADA))
        assertTrue(AhorroBateria.cortaUbicacion(true, AhorroBateria.TODO_APAGADO_CON_PANTALLA_APAGADA))
        assertTrue(AhorroBateria.cortaUbicacion(true, AhorroBateria.PEDIDOS_FRENADOS_CON_PANTALLA_APAGADA))
        // Los otros dos modos no cuentan: la consola marcaría con problema a quien sí está enviando.
        assertFalse(AhorroBateria.cortaUbicacion(true, AhorroBateria.SIN_CAMBIO))
        assertFalse(AhorroBateria.cortaUbicacion(true, AhorroBateria.SOLO_EN_PRIMER_PLANO))
        // Con el ahorro apagado, nunca; y si el celular no informa el modo (antes de Android 9), tampoco.
        assertFalse(AhorroBateria.cortaUbicacion(false, AhorroBateria.GPS_APAGADO_CON_PANTALLA_APAGADA))
        assertFalse(AhorroBateria.cortaUbicacion(true, null))
        assertFalse(AhorroBateria.cortaUbicacion(true, 99))
    }

    @Test
    fun losModosDelAhorroSonLosDeAndroid() {
        assertEquals(PowerManager.LOCATION_MODE_NO_CHANGE, AhorroBateria.SIN_CAMBIO)
        assertEquals(PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF, AhorroBateria.GPS_APAGADO_CON_PANTALLA_APAGADA)
        assertEquals(PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF, AhorroBateria.TODO_APAGADO_CON_PANTALLA_APAGADA)
        assertEquals(PowerManager.LOCATION_MODE_FOREGROUND_ONLY, AhorroBateria.SOLO_EN_PRIMER_PLANO)
        assertEquals(
            PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF,
            AhorroBateria.PEDIDOS_FRENADOS_CON_PANTALLA_APAGADA,
        )
    }

    @Test
    fun elAvisoDelTurnoAdvierteDelAhorroDeBateriaSoloSiHaceFalta() {
        val envio = Textos.envio(Textos.Envio.ENVIANDO, 0, 120)
        assertEquals(envio, Textos.avisoDelTurno(envio, ahorroCortaUbicacion = false))
        assertEquals(
            "Turno en curso: tu ubicación se envía cada 2 min. Tienes activado el Ahorro de batería: " +
                "tu ubicación puede dejar de enviarse con la pantalla apagada.",
            Textos.avisoDelTurno(envio, ahorroCortaUbicacion = true),
        )
    }
}
