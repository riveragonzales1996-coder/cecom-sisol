package pe.sisol.cecom.operacion;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.registro.Bitacora;

/**
 * SOLO EN LA PC DE PRUEBAS (perfiles dev y test). En producción esta pieza no existe: el sistema se
 * niega a arrancar si alguien la activa (ver VerificacionArranque).
 *
 * <p>Mientras no exista la app del celular (fase F2), sirve para probar relevos: crea los puestos
 * del turno con los agentes ficticios y envía lecturas ficticias por la MISMA puerta que usará la
 * app (ServicioUbicacion), marcadas con origen SIMULADOR. No modifica lecturas existentes.
 */
@RestController
@ConditionalOnProperty(prefix = "cecom.simulador", name = "habilitado", havingValue = "true")
@PreAuthorize("hasAuthority('ASIGNACIONES_EDITAR')")
public class SimuladorController {

  public record Pedido(Long agenteId, String modo) {}

  public record AgenteSimulado(long agenteId, String agente, String papel, String sede) {}

  private static final String DNI_TITULAR = "^7[0-3][0-9][12][0-9]{2}00$";
  private static final String DNI_RETEN = "^79[1-4][12]0000$";

  private final JdbcClient jdbc;
  private final Turnos turnos;
  private final Clock reloj;
  private final ServicioUbicacion ubicacion;
  private final Bitacora bitacora;

  public SimuladorController(
      JdbcClient jdbc, Turnos turnos, Clock reloj, ServicioUbicacion ubicacion, Bitacora bitacora) {
    this.jdbc = jdbc;
    this.turnos = turnos;
    this.reloj = reloj;
    this.ubicacion = ubicacion;
    this.bitacora = bitacora;
  }

  private Turnos.TurnoOperativo actual() {
    return turnos.propuesto(reloj.instant());
  }

  @GetMapping("/api/v1/simulador/estado")
  public Map<String, Object> estado() {
    Turnos.TurnoOperativo t = actual();
    long puestos =
        jdbc.sql(
                "SELECT count(*) FROM asignacion WHERE fecha_operativa = :f AND turno = :t"
                    + " AND tipo = 'TITULAR'")
            .param("f", t.fechaOperativa())
            .param("t", t.turno().name())
            .query(Long.class)
            .single();
    return Map.of(
        "fechaOperativa", t.fechaOperativa().toString(),
        "turno", t.turno().name(),
        "puestos", puestos);
  }

  /** Crea los puestos del turno actual (y del anterior, para tener a quién pedir doble turno). */
  @PostMapping("/api/v1/simulador/turno")
  @Transactional
  public Map<String, String> generarTurno(@AuthenticationPrincipal UsuarioActual quien) {
    Turnos.TurnoOperativo t = actual();
    // El turno en curso, el anterior (para los dobles turnos) y el que viene (para poder probar la
    // confirmación de asistencia, F1.7).
    Turnos.TurnoOperativo siguiente =
        t.turno() == Turnos.Turno.DIURNO
            ? new Turnos.TurnoOperativo(t.fechaOperativa(), Turnos.Turno.NOCTURNO)
            : new Turnos.TurnoOperativo(t.fechaOperativa().plusDays(1), Turnos.Turno.DIURNO);
    int creados =
        programar(t, quien.id(), true)
            + programar(Turnos.anterior(t), quien.id(), false)
            + programar(siguiente, quien.id(), true);
    jdbc.sql(
            """
            INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno)
            SELECT a.id, a.sede_id, a.fecha_operativa, a.turno FROM asignacion a
             WHERE a.tipo = 'TITULAR' AND a.fecha_operativa = :f AND a.turno = :t
            ON CONFLICT (asignacion_id) DO NOTHING
            """)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .update();
    bitacora.delSistema(
        "SIMULADOR_TURNO",
        Map.of(
            "turno",
            t.turno().name() + " " + t.fechaOperativa(),
            "asignaciones",
            String.valueOf(creados),
            "por",
            quien.usuario()));
    return Map.of(
        "mensaje",
        "Turno de prueba listo: "
            + creados
            + " asignaciones nuevas (agentes ficticios). Ya puedes simular lecturas.");
  }

  private int programar(Turnos.TurnoOperativo t, long usuarioId, boolean conRetenes) {
    String digito = t.turno() == Turnos.Turno.DIURNO ? "1" : "2";
    OffsetDateTime inicio = OffsetDateTime.ofInstant(turnos.inicio(t), ZoneOffset.UTC);
    OffsetDateTime fin = OffsetDateTime.ofInstant(turnos.fin(t), ZoneOffset.UTC);
    int n =
        jdbc.sql(
                """
                INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                        inicio, fin, creado_por)
                SELECT ag.id, 'TITULAR', s.id, s.zona_id, :f, :t, :ini, :fin, :u
                  FROM agente ag JOIN sede s ON s.codigo = 'S' || substr(ag.dni, 2, 2)
                 WHERE ag.activo AND s.activa AND ag.dni ~ :patron AND substr(ag.dni, 4, 1) = :d
                ON CONFLICT (agente_id, fecha_operativa, turno)
                  WHERE estado <> 'CANCELADA' AND termino_en IS NULL DO NOTHING
                """)
            .param("f", t.fechaOperativa())
            .param("t", t.turno().name())
            .param("ini", inicio)
            .param("fin", fin)
            .param("u", usuarioId)
            .param("patron", DNI_TITULAR)
            .param("d", digito)
            .update();
    if (conRetenes) {
      n +=
          jdbc.sql(
                  """
                  INSERT INTO asignacion (agente_id, tipo, zona_id, fecha_operativa, turno, inicio,
                                          fin, creado_por)
                  SELECT ag.id, 'RETEN', CAST(substr(ag.dni, 3, 1) AS smallint), :f, :t, :ini,
                         :fin, :u
                    FROM agente ag
                   WHERE ag.activo AND ag.dni ~ :patron AND substr(ag.dni, 4, 1) = :d
                  ON CONFLICT (agente_id, fecha_operativa, turno)
                    WHERE estado <> 'CANCELADA' AND termino_en IS NULL DO NOTHING
                  """)
              .param("f", t.fechaOperativa())
              .param("t", t.turno().name())
              .param("ini", inicio)
              .param("fin", fin)
              .param("u", usuarioId)
              .param("patron", DNI_RETEN)
              .param("d", digito)
              .update();
    }
    return n;
  }

  /** Agentes que trabajan en el turno actual (titulares, retenes y quienes cubren puestos). */
  @GetMapping("/api/v1/simulador/agentes")
  public List<AgenteSimulado> agentes() {
    Turnos.TurnoOperativo t = actual();
    return jdbc.sql(
            """
            SELECT ag.id, ag.apellidos || ', ' || ag.nombres AS agente,
                   CASE a.tipo WHEN 'RETEN' THEN 'Retén' ELSE 'Titular' END AS papel,
                   coalesce(s.nombre, 'Zona ' || z.nombre) AS sede
              FROM asignacion a JOIN agente ag ON ag.id = a.agente_id
              JOIN zona z ON z.id = a.zona_id
              LEFT JOIN sede s ON s.id = coalesce(a.sede_despacho_id, a.sede_id)
             WHERE a.fecha_operativa = :f AND a.turno = :t AND a.estado <> 'CANCELADA'
            UNION ALL
            SELECT ag.id, ag.apellidos || ', ' || ag.nombres,
                   CASE x.tipo WHEN 'DOBLE_TURNO' THEN 'Doble turno' ELSE 'Cambio de sede' END,
                   s.nombre
              FROM solicitud x JOIN agente ag ON ag.id = x.agente_id JOIN sede s ON s.id = x.sede_id
             WHERE x.fecha_operativa = :f AND x.turno = :t AND x.estado = 'AUTORIZADA'
             ORDER BY 4, 2
            """)
        .param("f", t.fechaOperativa())
        .param("t", t.turno().name())
        .query(
            (rs, n) ->
                new AgenteSimulado(
                    rs.getLong("id"),
                    rs.getString("agente"),
                    rs.getString("papel"),
                    rs.getString("sede")))
        .list();
  }

  /**
   * Envía una lectura ficticia de un agente (o de todos los titulares del turno si no se indica).
   * Modos: DENTRO, FUERA (cerca, en tránsito), LEJOS (a 3 km), IMPRECISA (mala precisión) y PIN
   * (dentro del primer pin adicional de la sede: otra puerta).
   */
  @PostMapping("/api/v1/simulador/lecturas")
  public Map<String, String> lecturas(@RequestBody Pedido p) {
    String modo = p.modo() == null ? "" : p.modo();
    if (!List.of("DENTRO", "FUERA", "LEJOS", "IMPRECISA", "PIN").contains(modo)) {
      throw ErrorDeNegocio.invalido("Modo desconocido: usa DENTRO, FUERA, LEJOS, IMPRECISA o PIN.");
    }
    if ("PIN".equals(modo) && p.agenteId() == null) {
      throw ErrorDeNegocio.invalido("La lectura «en un pin adicional» se envía a un solo agente.");
    }
    List<Long> ids = new ArrayList<>();
    if (p.agenteId() != null) {
      ids.add(p.agenteId());
    } else {
      Turnos.TurnoOperativo t = actual();
      ids.addAll(
          jdbc.sql(
                  "SELECT agente_id FROM asignacion WHERE fecha_operativa = :f AND turno = :t"
                      + " AND tipo = 'TITULAR' AND estado <> 'CANCELADA'")
              .param("f", t.fechaOperativa())
              .param("t", t.turno().name())
              .query(Long.class)
              .list());
    }
    int enviadas = 0;
    int sinPuesto = 0;
    String ultima = "";
    for (long id : ids) {
      Instant hora = reloj.instant().minusSeconds(3);
      Optional<OperacionRepositorio.Objetivo> o =
          ubicacion.objetivo(id, hora).or(() -> ubicacion.doblePorMarcar(id, hora)); // D273
      if (o.isEmpty()) {
        sinPuesto++;
        continue;
      }
      OperacionRepositorio.Objetivo g = o.get();
      ThreadLocalRandom azar = ThreadLocalRandom.current();
      // Centro de la lectura: el punto principal o, en modo PIN, el primer pin adicional (D91).
      double centroLat = g.latitud();
      double centroLon = g.longitud();
      int centroRadio = g.radioM();
      if ("PIN".equals(modo)) {
        double[] pin =
            jdbc.sql(
                    "SELECT latitud, longitud, radio_m FROM sede_punto WHERE sede_id = :s AND"
                        + " activo ORDER BY id LIMIT 1")
                .param("s", g.sedeId())
                .query(
                    (rs, n) ->
                        new double[] {
                          rs.getBigDecimal("latitud").doubleValue(),
                          rs.getBigDecimal("longitud").doubleValue(),
                          rs.getInt("radio_m")
                        })
                .optional()
                .orElseThrow(
                    () ->
                        ErrorDeNegocio.conflicto(
                            "La sede de ese agente ("
                                + g.sedeNombre()
                                + ") no tiene pines adicionales. Agrégale uno en la pestaña"
                                + " Mapa."));
        centroLat = pin[0];
        centroLon = pin[1];
        centroRadio = (int) pin[2];
      }
      double metros =
          switch (modo) {
            case "DENTRO", "PIN" -> centroRadio * azar.nextDouble(0.1, 0.6);
            case "FUERA" -> centroRadio * azar.nextDouble(1.3, 2.5);
            case "LEJOS" -> 3000.0;
            default -> centroRadio * 0.3;
          };
      double precision = "IMPRECISA".equals(modo) ? 120.0 : azar.nextDouble(5.0, 15.0);
      double rumbo = azar.nextDouble(0, 2 * Math.PI);
      double dLat = Math.toDegrees(metros * Math.cos(rumbo) / Geo.RADIO_TIERRA_M);
      double dLon =
          Math.toDegrees(
              metros
                  * Math.sin(rumbo)
                  / (Geo.RADIO_TIERRA_M * Math.cos(Math.toRadians(centroLat))));
      Optional<ServicioUbicacion.Registro> r =
          ubicacion.registrar(
              UUID.randomUUID(),
              id,
              centroLat + dLat,
              centroLon + dLon,
              precision,
              azar.nextInt(30, 100),
              hora,
              "SIMULADOR");
      if (r.isPresent()) {
        enviadas++;
        ultima =
            " Última: "
                + r.get().sede()
                + ", a "
                + Puestos.metros(r.get().distanciaM() == null ? 0.0 : r.get().distanciaM())
                + ".";
      }
    }
    if (enviadas == 0 && sinPuesto > 0) {
      throw ErrorDeNegocio.conflicto(
          "Ese agente no tiene puesto en este turno. Primero pulsa «Crear turno de prueba».");
    }
    return Map.of(
        "mensaje",
        "Lecturas ficticias enviadas: "
            + enviadas
            + (sinPuesto > 0 ? " (" + sinPuesto + " sin puesto en este turno)." : ".")
            + (ids.size() == 1 ? ultima : ""));
  }
}
