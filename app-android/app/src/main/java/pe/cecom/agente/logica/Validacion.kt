package pe.cecom.agente.logica

import java.net.URI
import java.net.URISyntaxException

/**
 * Lo que el agente escribe en la app, revisado antes de enviarlo. Son las mismas reglas que aplica
 * el servidor (Secretos.java): la app solo evita enviar algo que con seguridad será rechazado.
 */
object Validacion {

    // D252: DNI (8 números) o carnet de extranjería (9 a 12 números).
    private val FORMATO_DNI = Regex("^[0-9]{8,12}$")

    // Sin las letras que se confunden (I, L, O) ni los números 0 y 1.
    private val FORMATO_CODIGO = Regex("^[A-HJKMNP-Z2-9]{8}$")

    private val FORMATO_SECRETO = Regex("^[A-Za-z0-9_-]{43}$")

    /** El DNI o el carnet de extranjería sin espacios; null si no son de 8 a 12 dígitos. */
    fun dni(texto: String): String? {
        val limpio = texto.trim()
        return if (FORMATO_DNI.matches(limpio)) limpio else null
    }

    /** El código sin espacios ni guiones y en mayúsculas; null si no tiene la forma de un código. */
    fun codigo(texto: String): String? {
        if (texto.length > 40) return null
        val limpio = texto.filterNot { it.isWhitespace() || it == '-' }.uppercase()
        return if (FORMATO_CODIGO.matches(limpio)) limpio else null
    }

    /** Lo que se deja escribir en el campo del DNI o carnet: solo números, hasta doce. */
    fun filtrarDni(texto: String): String = texto.filter { it in '0'..'9' }.take(12)

    /** Lo que se deja escribir en el campo del código: letras, números y el guion, en mayúsculas. */
    fun filtrarCodigo(texto: String): String =
        texto.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(9)

    /** El secreto que entrega el servidor al activar: 43 caracteres (256 bits al azar). */
    fun pareceSecreto(texto: String): Boolean = FORMATO_SECRETO.matches(texto)

    /** Resultado de revisar la dirección del servidor. */
    sealed interface Direccion {
        /** Dirección lista para usar: esquema, servidor y puerto, sin nada más. */
        data class Valida(val base: String) : Direccion

        data class Invalida(val motivo: String) : Direccion
    }

    /**
     * Revisa la dirección del servidor que se escribe en la versión de pruebas.
     *
     * Con https se acepta cualquier servidor. Sin cifrado (http) solo una dirección de la red local
     * (10.x, 172.16.x a 172.31.x, 192.168.x), y solo si [redLocalPermitida]: es la PC de pruebas
     * con el modo Wi-Fi encendido (D165). La app real nunca acepta http.
     */
    fun direccionServidor(texto: String, redLocalPermitida: Boolean): Direccion {
        var t = texto.trim()
        if (t.isEmpty() || t == "http://" || t == "https://") {
            return Direccion.Invalida("Escribe la dirección del servidor.")
        }
        if (!t.contains("://")) t = "http://$t"
        val uri = try {
            URI(t)
        } catch (e: URISyntaxException) {
            return Direccion.Invalida("Esa dirección no es válida. Revisa que no tenga espacios.")
        }
        val esquema = uri.scheme?.lowercase()
        if (esquema != "http" && esquema != "https") {
            return Direccion.Invalida("La dirección debe empezar con http:// o https://.")
        }
        val servidor = uri.host?.lowercase()
        if (servidor.isNullOrEmpty()) {
            return Direccion.Invalida("Falta la dirección de la PC o del servidor.")
        }
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
            return Direccion.Invalida("Escribe solo la dirección, como http://192.168.1.50:8081.")
        }
        val ruta = uri.rawPath ?: ""
        if (ruta.isNotEmpty() && ruta != "/") {
            return Direccion.Invalida("Escribe solo la dirección, sin nada después del puerto.")
        }
        val puerto = uri.port
        if (puerto != -1 && puerto !in 1..65535) {
            return Direccion.Invalida("El número del puerto no es válido.")
        }
        if (esquema == "http") {
            if (!redLocalPermitida) {
                return Direccion.Invalida("La app solo se conecta a un servidor seguro (https://).")
            }
            if (!esIpv4Privada(servidor)) {
                return Direccion.Invalida(
                    "Sin https solo se acepta una dirección de tu red local, como " +
                        "http://192.168.1.50:8081.",
                )
            }
        }
        val base = esquema + "://" + servidor + (if (puerto != -1) ":$puerto" else "")
        return Direccion.Valida(base)
    }

    /** true si es una dirección IPv4 de una red local (10/8, 172.16/12, 192.168/16). */
    fun esIpv4Privada(servidor: String): Boolean {
        val partes = servidor.split('.')
        if (partes.size != 4) return false
        val numeros = ArrayList<Int>(4)
        for (p in partes) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return false
            val n = p.toInt()
            if (n > 255) return false
            numeros.add(n)
        }
        val a = numeros[0]
        val b = numeros[1]
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }
}
