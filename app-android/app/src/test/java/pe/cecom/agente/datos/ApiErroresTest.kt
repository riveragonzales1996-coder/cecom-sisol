package pe.cecom.agente.datos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import pe.cecom.agente.celular.ConexionFalsa

/**
 * Hallazgo 262: al conectarse, Android puede lanzar errores que no son de red (por ejemplo,
 * SecurityException si el sistema le niega la red a la app). Antes no se atrapaban y cerraban la app
 * desde la pantalla, también en plena emergencia. Ahora cuentan como «sin conexión». Sin red: la
 * conexión es de mentira y lanza el error que la prueba le pide.
 */
class ApiErroresTest {

    private val base = "http://prueba.invalid"
    private val negada = SecurityException("Permission denied (missing INTERNET permission?)")

    @Test
    fun unErrorDeAndroidAlAbrirLaConexionCuentaComoSinConexion() {
        val api = Api(base, "secreto", abrir = { throw negada })
        assertEquals(Api.Respuesta.SinConexion("SecurityException"), api.get("/api/app/v1/inicio"))
        assertEquals(Api.Respuesta.SinConexion("SecurityException"), api.post("/api/app/v1/emergencias", JSONObject()))
    }

    @Test
    fun unErrorDeAndroidAlConectarOAlEnviarCuentaComoSinConexion() {
        val api = Api(base, "secreto", abrir = { ConexionFalsa(200, "{}", falla = negada) })
        // Al pedir la respuesta (GET) y al escribir el cuerpo (POST).
        assertEquals(Api.Respuesta.SinConexion("SecurityException"), api.get("/api/app/v1/inicio"))
        assertEquals(Api.Respuesta.SinConexion("SecurityException"), api.post("/api/app/v1/emergencias", JSONObject()))
        assertEquals(
            Api.Respuesta.SinConexion("SecurityException"),
            api.postArchivo("/api/app/v1/ocurrencias/x/fotos/1", byteArrayOf(1, 2, 3), "image/jpeg"),
        )
    }

    @Test
    fun cualquierOtroErrorInesperadoTampocoCierraLaApp() {
        val api = Api(base, null, abrir = { ConexionFalsa(200, "{}", falla = IllegalStateException("inesperado")) })
        assertEquals(Api.Respuesta.SinConexion("IllegalStateException"), api.get("/api/app/v1/version"))
    }

    @Test
    fun conLaConexionDeMentiraUnaRespuestaNormalSeLeeComoSiempre() {
        val api = Api(base, "secreto", abrir = { ConexionFalsa(200, """{"minima":3}""") })
        val r = api.get("/api/app/v1/version") as Api.Respuesta.Bien
        assertEquals(3, r.cuerpo.getInt("minima"))
        val rechazo = Api(base, "secreto", abrir = { ConexionFalsa(422, """{"codigo":"DATOS_INVALIDOS","mensaje":"No vale."}""") })
            .post("/api/app/v1/reportes", JSONObject())
        assertEquals(Api.Respuesta.Rechazo(422, "DATOS_INVALIDOS", "No vale."), rechazo)
    }
}
