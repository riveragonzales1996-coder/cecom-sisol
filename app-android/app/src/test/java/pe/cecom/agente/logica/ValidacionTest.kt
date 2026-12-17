package pe.cecom.agente.logica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidacionTest {

    @Test
    fun dniOCarnetDeExtranjeria() {
        assertEquals("71710100", Validacion.dni(" 71710100 "))
        assertNull(Validacion.dni("7171010"))
        // D252: el carnet de extranjería tiene de 9 a 12 números.
        assertEquals("717101001", Validacion.dni("717101001"))
        assertEquals("001234567890", Validacion.dni("001234567890"))
        assertNull(Validacion.dni("0012345678901"))
        assertNull(Validacion.dni("7171O100"))
        assertNull(Validacion.dni(""))
        assertEquals("123456789", Validacion.filtrarDni("12.345-678 9"))
        assertEquals("123456789012", Validacion.filtrarDni("1234567890123"))
    }

    @Test
    fun codigoComoLoAceptaElServidor() {
        assertEquals("Z7TH4JC4", Validacion.codigo("Z7TH-4JC4"))
        assertEquals("Z7TH4JC4", Validacion.codigo(" z7th 4jc4 "))
        // Letras y números que se confunden no existen en los códigos.
        assertNull(Validacion.codigo("Z7TH4JCO"))
        assertNull(Validacion.codigo("Z7TH4JC0"))
        assertNull(Validacion.codigo("Z7TH4JC1"))
        assertNull(Validacion.codigo("Z7TH4JCI"))
        assertNull(Validacion.codigo("Z7TH4JCL"))
        assertNull(Validacion.codigo("Z7TH4JC"))
        assertNull(Validacion.codigo("Z7TH4JC44"))
        assertNull(Validacion.codigo("Ñ7TH4JC4"))
        assertNull(Validacion.codigo("A".repeat(41)))
        assertEquals("Z7TH-4JC4", Validacion.filtrarCodigo("z7th-4jc4"))
        assertEquals("Z7TH4JC4", Validacion.filtrarCodigo("z7th 4jc4!"))
        assertEquals(9, Validacion.filtrarCodigo("ABCDEFGHJKMN").length)
    }

    @Test
    fun secretoDelServidor() {
        assertTrue(Validacion.pareceSecreto("A".repeat(40) + "_-9"))
        assertFalse(Validacion.pareceSecreto("A".repeat(42)))
        assertFalse(Validacion.pareceSecreto("A".repeat(42) + "="))
    }

    @Test
    fun direccionDeLaRedLocalEnPruebas() {
        assertEquals(
            Validacion.Direccion.Valida("http://192.168.1.50:8081"),
            Validacion.direccionServidor("192.168.1.50:8081", redLocalPermitida = true),
        )
        assertEquals(
            Validacion.Direccion.Valida("http://10.0.0.7:8081"),
            Validacion.direccionServidor(" HTTP://10.0.0.7:8081/ ", redLocalPermitida = true),
        )
        assertEquals(
            Validacion.Direccion.Valida("http://172.20.1.2"),
            Validacion.direccionServidor("http://172.20.1.2", redLocalPermitida = true),
        )
    }

    @Test
    fun sinCifradoSoloRedLocal() {
        // Una dirección de internet sin https: nunca.
        assertTrue(Validacion.direccionServidor("http://8.8.8.8:8081", true) is Validacion.Direccion.Invalida)
        assertTrue(Validacion.direccionServidor("http://172.32.0.1:8081", true) is Validacion.Direccion.Invalida)
        assertTrue(Validacion.direccionServidor("http://mi-pc:8081", true) is Validacion.Direccion.Invalida)
        // La app real no acepta http ni siquiera en la red local.
        assertTrue(Validacion.direccionServidor("http://192.168.1.50:8081", false) is Validacion.Direccion.Invalida)
        // Con https, cualquier servidor.
        assertEquals(
            Validacion.Direccion.Valida("https://cecom.example.pe"),
            Validacion.direccionServidor("https://cecom.example.pe/", false),
        )
    }

    @Test
    fun direccionesMalEscritas() {
        for (mala in listOf(
            "",
            "http://",
            "ftp://192.168.1.50",
            "http://192.168.1.50:8081/api",
            "http://192.168.1.50:8081?x=1",
            "http://yo@192.168.1.50:8081",
            "http://192.168.1.50:99999",
            "http://192.168.1 .50",
        )) {
            assertTrue(mala, Validacion.direccionServidor(mala, true) is Validacion.Direccion.Invalida)
        }
    }

    @Test
    fun redesPrivadas() {
        assertTrue(Validacion.esIpv4Privada("10.1.2.3"))
        assertTrue(Validacion.esIpv4Privada("172.16.0.1"))
        assertTrue(Validacion.esIpv4Privada("172.31.255.255"))
        assertTrue(Validacion.esIpv4Privada("192.168.0.10"))
        assertFalse(Validacion.esIpv4Privada("172.15.0.1"))
        assertFalse(Validacion.esIpv4Privada("192.169.0.1"))
        assertFalse(Validacion.esIpv4Privada("127.0.0.1"))
        assertFalse(Validacion.esIpv4Privada("192.168.1.256"))
        assertFalse(Validacion.esIpv4Privada("192.168.1"))
        assertFalse(Validacion.esIpv4Privada("192.168.1.1.1"))
        assertFalse(Validacion.esIpv4Privada("192.168.01x.1"))
    }
}
