package pe.sisol.cecom.operacion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.EstadoGps;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.MotivoSinUbicacion;
import pe.sisol.cecom.dominio.ReglasGps;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Cómo se ve la ubicación de un agente en el mapa y en «Sedes y relevos» (hallazgos 223, 224 y
 * 227). Aquí solo se decide qué dibujar: las lecturas no se tocan (regla 2).
 */
class UbicacionEnPantallaTest {

  // Sede ATE del catálogo, radio 80 m (tránsito hasta 240 m).
  static final double LAT = -12.0265;
  static final double LON = -76.9182;
  static final int RADIO = 80;
  static final Instant AHORA = Instant.parse("2026-12-03T15:00:00Z");
  final ReglasGps reglas = new ReglasGps(ReglasGps.Parametros.porDefecto());
  final double factor = ReglasGps.Parametros.porDefecto().factorTransito();

  /** Una lectura del GPS a «metros» al norte del punto de la sede, tomada hace «edad» segundos. */
  static OperacionRepositorio.Lectura delGps(double metros, double precision, long edad) {
    return lectura(metros, precision, edad, false, false, "gps");
  }

  /** Una lectura imprecisa de la red (Wi-Fi o antenas): el servidor la marcó de baja confianza. */
  static OperacionRepositorio.Lectura imprecisa(double metros, double precision, long edad) {
    return lectura(metros, precision, edad, true, false, "network");
  }

  static OperacionRepositorio.Lectura lectura(
      double metros,
      double precision,
      long edad,
      boolean bajaConfianza,
      boolean simulada,
      String proveedor) {
    return new OperacionRepositorio.Lectura(
        1,
        LAT + Math.toDegrees(metros / Geo.RADIO_TIERRA_M),
        LON,
        precision,
        AHORA.minusSeconds(edad),
        bajaConfianza,
        false,
        false,
        edad,
        simulada,
        proveedor);
  }

  ServicioTablero.Vista ver(
      OperacionRepositorio.Lectura ultima, OperacionRepositorio.Lectura confiable) {
    return ServicioTablero.ver(ultima, confiable, LAT, LON, RADIO, null, reglas, factor, AHORA);
  }

  ServicioTablero.Gps gps(
      OperacionRepositorio.Lectura ultima, OperacionRepositorio.Lectura confiable) {
    return ServicioTablero.calcularGps(
        ultima, confiable, LAT, LON, RADIO, null, reglas, factor, AHORA);
  }

  /** El estado con una sola lectura confiable del GPS. */
  String estado(double metros, double precision) {
    OperacionRepositorio.Lectura l = delGps(metros, precision, 20);
    return gps(l, l).estado();
  }

  @Test
  @DisplayName(
      "Hallazgo 224: el color descuenta el margen de error, igual que la alerta: a 85 m con ±45 m"
          + " (radio 80 m) no es «en tránsito», es «por confirmar»")
  void elColorDescuentaElMargenDeError() {
    // Puede estar dentro: la lectura no prueba nada. Antes salía «en tránsito» (ámbar).
    assertEquals("POR_CONFIRMAR", estado(85, 45));
    assertEquals("POR_CONFIRMAR", estado(120, 45));
    // Fuera con certeza (ni restándole su margen entra): ámbar o rojo, como siempre.
    assertEquals("EN_TRANSITO", estado(140, 15));
    assertEquals("EN_TRANSITO", estado(85, 3));
    assertEquals("FUERA_RANGO", estado(400, 8));
    assertEquals("FUERA_RANGO", estado(300, 45));
    // Dentro vale como siempre, con la precisión que sea.
    assertEquals("EN_PUESTO", estado(60, 15));
    assertEquals("EN_PUESTO", estado(60, 45));
    // La lectura se muestra tal como llegó: misma distancia y misma precisión.
    OperacionRepositorio.Lectura borde = delGps(85, 45, 20);
    ServicioTablero.Gps g = gps(borde, borde);
    assertEquals(85.0, g.distanciaM(), 0.2);
    assertEquals(45.0, g.precisionM());
    assertTrue(g.confiable());
    assertNull(g.reciente());
    assertNull(g.precisaHaceMin());
    // El estado nuevo es solo de pantalla: no existe entre los que se guardan en la base.
    assertEquals("POR_CONFIRMAR", ServicioTablero.POR_CONFIRMAR);
    for (EstadoGps e : EstadoGps.values()) {
      assertFalse(e.name().equals(ServicioTablero.POR_CONFIRMAR));
    }
  }

  @Test
  @DisplayName(
      "Hallazgo 223: una lectura imprecisa más nueva (±180 m, a 260 m) no mueve el punto ni lo pone"
          + " rojo: el punto sigue en la última confiable y la nueva va aparte, como área")
  void elPuntoVaEnLaUltimaConfiable() {
    OperacionRepositorio.Lectura confiable = delGps(10, 8, 60);
    OperacionRepositorio.Lectura nueva = imprecisa(260, 180, 5);

    ServicioTablero.Vista v = ver(nueva, confiable);
    // Antes: «fuera de rango» (260 m > 240 m) con el punto en la lectura imprecisa.
    assertEquals("EN_PUESTO", v.estado());
    assertSame(confiable, v.punto());
    assertSame(nueva, v.reciente());
    assertNull(v.precisa());

    ServicioTablero.Gps g = v.gps();
    assertEquals(10.0, g.distanciaM(), 0.2);
    assertEquals(8.0, g.precisionM());
    assertEquals(1L, g.minutos()); // su hora real: la de la lectura confiable, no la de la nueva
    assertTrue(g.confiable());
    assertFalse(g.aproximada());
    assertEquals(180.0, g.reciente().precisionM());
    assertEquals(0L, g.reciente().minutos());
    assertTrue(g.reciente().aproximada());
    assertNull(g.precisaHaceMin());

    // Si la más nueva es confiable, manda ella, como siempre.
    OperacionRepositorio.Lectura lejos = delGps(400, 8, 5);
    v = ver(lejos, lejos);
    assertEquals("FUERA_RANGO", v.estado());
    assertSame(lejos, v.punto());
    assertNull(v.reciente());
  }

  @Test
  @DisplayName(
      "Hallazgo 223: si no hay una lectura confiable que todavía valga, la imprecisa se muestra"
          + " sola, «por confirmar» (nunca roja ni ámbar), y se dice desde cuándo no hay una precisa")
  void soloImprecisaEsPorConfirmar() {
    OperacionRepositorio.Lectura nueva = imprecisa(260, 180, 5);

    // Su última confiable es de hace 10 minutos: ya no dice dónde está ahora.
    ServicioTablero.Vista v = ver(nueva, delGps(10, 8, 600));
    assertEquals("POR_CONFIRMAR", v.estado());
    assertSame(nueva, v.punto());
    assertNull(v.reciente());
    ServicioTablero.Gps g = v.gps();
    assertFalse(g.confiable());
    assertTrue(g.aproximada());
    assertEquals(180.0, g.precisionM());
    assertEquals(10L, g.precisaHaceMin());

    // Nunca tuvo una confiable en el turno.
    g = gps(nueva, null);
    assertEquals("POR_CONFIRMAR", g.estado());
    assertNull(g.precisaHaceMin());
    // Imprecisa pero «dentro»: tampoco prueba que esté en su puesto.
    assertEquals("POR_CONFIRMAR", gps(imprecisa(10, 180, 5), null).estado());
  }

  @Test
  @DisplayName(
      "Hallazgo 223: «sin señal» se decide con la lectura más nueva de cualquier calidad y los"
          + " mismos 5 minutos: un celular que solo da lecturas imprecisas no está apagado")
  void sinSenalConLaMasNuevaDeCualquierCalidad() {
    // Sin ninguna lectura en el turno.
    ServicioTablero.Gps g = gps(null, null);
    assertEquals("SIN_SENAL", g.estado());
    assertNull(g.minutos());
    assertNull(g.distanciaM());

    // La más nueva (imprecisa) tiene 5 min y 1 s: sin señal, aunque haya una confiable anterior.
    g = gps(imprecisa(260, 180, 301), delGps(10, 8, 400));
    assertEquals("SIN_SENAL", g.estado());
    assertNull(g.distanciaM());
    assertEquals(5L, g.minutos());
    assertNull(g.reciente());
    // Con 5 minutos justos todavía se muestra.
    assertEquals("EN_PUESTO", estadoConEdad(300));
    assertEquals("SIN_SENAL", estadoConEdad(301));

    // La confiable es vieja (10 min) pero acaba de llegar una imprecisa: NO es «sin señal».
    g = gps(imprecisa(260, 180, 20), delGps(10, 8, 600));
    assertEquals("POR_CONFIRMAR", g.estado());
  }

  String estadoConEdad(long edad) {
    OperacionRepositorio.Lectura l = delGps(10, 8, edad);
    return gps(l, l).estado();
  }

  @Test
  @DisplayName(
      "D247: una ubicación simulada (GPS falso) sigue mandando en pantalla, pero ya no tiene color"
          + " de estado: no prueba que esté dentro ni fuera")
  void laSimuladaNoTieneEstado() {
    OperacionRepositorio.Lectura falsa = lectura(10, 8, 5, false, true, "gps");
    ServicioTablero.Vista v = ver(falsa, delGps(300, 8, 60));
    assertEquals("POR_CONFIRMAR", v.estado());
    assertSame(falsa, v.punto());
    assertNull(v.reciente());
    assertTrue(v.gps().simulada());
    assertFalse(v.gps().confiable());
  }

  /** Un agente del turno, con sede (titular) o sin ella (retén en espera). */
  static OperacionRepositorio.AgenteEnTurno enTurno(
      String nombre,
      boolean conSede,
      OperacionRepositorio.Lectura ultima,
      OperacionRepositorio.Lectura confiable) {
    return enTurno(nombre, conSede ? "S06" : null, ultima, confiable, SIN_APP);
  }

  /** Quien nunca tuvo código ni celular. */
  static final MotivoSinUbicacion.SuApp SIN_APP =
      new MotivoSinUbicacion.SuApp(false, null, null, null, null, null, null, null, AHORA);

  static OperacionRepositorio.AgenteEnTurno enTurno(
      String nombre,
      String sede,
      OperacionRepositorio.Lectura ultima,
      OperacionRepositorio.Lectura confiable,
      MotivoSinUbicacion.SuApp app) {
    boolean conSede = sede != null;
    return new OperacionRepositorio.AgenteEnTurno(
        nombre.hashCode(),
        nombre,
        conSede ? "TITULAR" : "RETEN",
        "ESTE",
        conSede ? Short.valueOf(sede.substring(1)) : null,
        sede,
        conSede ? "Sede de prueba" : null,
        conSede ? LAT : null,
        conSede ? LON : null,
        conSede ? RADIO : null,
        ultima,
        confiable,
        app,
        nombre.startsWith("Cubierto"));
  }

  @Test
  @DisplayName(
      "Hallazgo 223: el mapa recibe las dos lecturas tal como llegaron (sin moverlas ni mezclarlas):"
          + " el punto en la confiable y la imprecisa aparte")
  void elMapaRecibeLasDosSinMoverlas() {
    OperacionRepositorio.Lectura confiable = delGps(10, 8, 60);
    OperacionRepositorio.Lectura nueva = imprecisa(260, 180, 5);
    ServicioMapaAgentes.AgenteVista a =
        ServicioMapaAgentes.vista(
            enTurno("Uno, Prueba", true, nueva, confiable), null, reglas, factor, AHORA);

    assertEquals("EN_PUESTO", a.estado());
    assertEquals(confiable.latitud(), a.latitud());
    assertEquals(confiable.longitud(), a.longitud());
    assertEquals(8.0, a.precisionM());
    assertEquals(1L, a.minutos());
    assertEquals(10.0, a.distanciaM(), 0.2);
    assertTrue(a.confiable());
    assertEquals(nueva.latitud(), a.reciente().latitud());
    assertEquals(nueva.longitud(), a.reciente().longitud());
    assertEquals(180.0, a.reciente().precisionM());
    assertEquals(0L, a.reciente().minutos());
    assertTrue(a.reciente().aproximada());
    assertNull(a.precisaHaceMin());
    assertEquals("S06 · Sede de prueba", a.sede());

    // Solo la imprecisa: va ella, marcada como no confiable (el mapa la dibuja como área).
    a =
        ServicioMapaAgentes.vista(
            enTurno("Uno, Prueba", true, nueva, null), null, reglas, 3, AHORA);
    assertEquals("POR_CONFIRMAR", a.estado());
    assertEquals(nueva.latitud(), a.latitud());
    assertFalse(a.confiable());
    assertNull(a.reciente());
  }

  /** En vez de ir a la base, devuelve los agentes del turno que se le dan. */
  static class RepoDePrueba extends OperacionRepositorio {
    final List<AgenteEnTurno> enTurno;
    int consultasRegistradas;

    RepoDePrueba(List<AgenteEnTurno> enTurno) {
      super(null, null);
      this.enTurno = enTurno;
    }

    @Override
    public List<AgenteEnTurno> agentesEnTurno(Instant ahora) {
      return enTurno;
    }

    @Override
    public ReglasGps.Parametros parametrosGps() {
      return ReglasGps.Parametros.porDefecto();
    }

    @Override
    public Map<Short, List<Geo.Punto>> pinesAdicionalesPorSede() {
      return Map.of();
    }

    @Override
    public void registrarAccesoUbicacion(long usuarioId, String recurso, Short zonaId) {
      consultasRegistradas++;
    }
  }

  @Test
  @DisplayName(
      "Hallazgo 227: el retén en espera que no envía ubicación se cuenta aparte, no entre «los que"
          + " todavía no mandaron su ubicación»; y con una lectura vieja sigue «en espera», no"
          + " «sin señal»")
  void losRetenesEnEsperaSeCuentanAparte() {
    OperacionRepositorio.Lectura vieja = delGps(900, 15, 600);
    RepoDePrueba repo =
        new RepoDePrueba(
            List.of(
                enTurno("Titular Callado, Prueba", true, null, null),
                enTurno("Reten Uno, Prueba", false, null, null),
                enTurno("Reten Dos, Prueba", false, null, null),
                enTurno("Reten Con Lectura, Prueba", false, vieja, vieja)));
    ServicioMapaAgentes servicio = new ServicioMapaAgentes(repo, Clock.fixed(AHORA, Turnos.LIMA));
    UsuarioActual operador =
        new UsuarioActual(
            7, "operador", "Operador", "OPERADOR", null, null, false, Set.of("TELEMETRIA_VER"));

    ServicioMapaAgentes.MapaAgentes m = servicio.agentes(operador);

    // Antes: sinUbicacion = 3 (los dos retenes inflaban el aviso y tapaban al titular).
    assertEquals(1, m.sinUbicacion());
    assertEquals(2, m.retenesEnEspera());
    assertEquals(1, m.agentes().size());
    ServicioMapaAgentes.AgenteVista reten = m.agentes().get(0);
    assertEquals("Reten Con Lectura, Prueba", reten.agente());
    // Antes: «sin señal» a los 5 minutos, aunque no enviar es lo normal para un retén en espera.
    assertEquals("EN_ESPERA", reten.estado());
    assertEquals(10L, reten.minutos());
    assertNull(reten.distanciaM());
    assertNull(reten.sede());
    assertEquals(vieja.latitud(), reten.latitud());
    assertEquals(1, repo.consultasRegistradas); // la consulta sigue quedando registrada (regla 8)
  }

  /** La app activada y el aviso aceptado, con lo que informó su celular en este turno. */
  static MotivoSinUbicacion.SuApp activa(Boolean gps, String permiso, Instant contacto) {
    return new MotivoSinUbicacion.SuApp(
        true, null, null, true, gps, permiso, contacto, contacto, AHORA.minusSeconds(3_600));
  }

  @Test
  @DisplayName(
      "Hallazgo 300: la lista de quienes todavía no mandaron su ubicación sale del mismo cálculo"
          + " que el número, por motivo y después por sede, sin los retenes en espera")
  void laListaYElNumeroSalenDelMismoCalculo() {
    OperacionRepositorio.Lectura l = delGps(10, 8, 20);
    Instant hace4 = AHORA.minusSeconds(250);
    Instant ayer = Instant.parse("2026-12-02T23:40:00Z"); // 18:40 en Lima
    RepoDePrueba repo =
        new RepoDePrueba(
            List.of(
                enTurno("Callada, Ana", "S01", null, null, activa(true, "PRECISA", hace4)),
                enTurno("Ausente, Beto", "S02", null, null, activa(false, "NINGUNO", ayer)),
                enTurno("Sin App, Zoe", "S09", null, null, SIN_APP),
                enTurno("Cubierto, Titular", "S09", null, null, SIN_APP),
                enTurno("Sin App, Yola", "S10", null, null, SIN_APP),
                enTurno("Sin App, Abel", "S10", null, null, SIN_APP),
                enTurno("Sin Gps, Caro", "S03", null, null, activa(false, "PRECISA", hace4)),
                enTurno("Ubicado, Dani", "S03", l, l, activa(true, "PRECISA", hace4)),
                enTurno("En Espera, Reten", false, null, null)));
    UsuarioActual operador =
        new UsuarioActual(
            7, "operador", "Operador", "OPERADOR", null, null, false, Set.of("TELEMETRIA_VER"));

    ServicioMapaAgentes.MapaAgentes m =
        new ServicioMapaAgentes(repo, Clock.fixed(AHORA, Turnos.LIMA)).agentes(operador);

    assertEquals(
        List.of(
            "SIN_APP S09 · Sede de prueba Sin App, Zoe",
            "SIN_APP S10 · Sede de prueba Sin App, Abel",
            "SIN_APP S10 · Sede de prueba Sin App, Yola",
            "GPS_APAGADO S03 · Sede de prueba Sin Gps, Caro",
            "APP_SIN_ABRIR S02 · Sede de prueba Ausente, Beto",
            "CONECTADA_SIN_UBICACION S01 · Sede de prueba Callada, Ana"),
        m.listaSinUbicacion().stream()
            .map(a -> a.motivo() + " " + a.sede() + " " + a.agente())
            .toList());
    assertEquals(m.listaSinUbicacion().size(), m.sinUbicacion());
    assertEquals(1, m.retenesEnEspera());
    assertEquals(1, m.puestosCubiertos(), "no vino y otro cubre: no hay que llamarlo");
    assertEquals(1, m.agentes().size());

    // De cuándo es lo que se dice de cada uno, con la hora real.
    ServicioMapaAgentes.AgenteSinUbicacion sinApp = m.listaSinUbicacion().get(0);
    assertNull(sinApp.minutos());
    assertNull(sinApp.ultimoContacto());
    assertEquals("ESTE", sinApp.zona());
    assertEquals(4L, m.listaSinUbicacion().get(3).minutos());
    assertEquals("02/12 18:40", m.listaSinUbicacion().get(4).ultimoContacto());
    assertNull(m.listaSinUbicacion().get(4).minutos());
    ServicioMapaAgentes.AgenteSinUbicacion callada = m.listaSinUbicacion().get(5);
    assertEquals(4L, callada.minutos());
    assertNull(callada.ultimoContacto());
  }

  @Test
  @DisplayName(
      "Hallazgo 213: al reportar la llegada, el mensaje dice de hace cuánto es la ubicación con la"
          + " que se midió")
  void laLlegadaDiceDeCuandoEsLaUbicacion() {
    assertEquals("medido con tu ubicación de hace menos de 1 min", ServicioLlegada.medidoHace(0));
    assertEquals("medido con tu ubicación de hace menos de 1 min", ServicioLlegada.medidoHace(59));
    assertEquals("medido con tu ubicación de hace 1 min", ServicioLlegada.medidoHace(60));
    assertEquals("medido con tu ubicación de hace 4 min", ServicioLlegada.medidoHace(240));
    assertEquals("medido con tu ubicación de hace 4 min", ServicioLlegada.medidoHace(299));
    // Un reloj algo corrido no da minutos negativos.
    assertEquals("medido con tu ubicación de hace menos de 1 min", ServicioLlegada.medidoHace(-30));
  }
}
