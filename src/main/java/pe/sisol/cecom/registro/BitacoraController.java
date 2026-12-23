package pe.sisol.cecom.registro;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;

/**
 * Bitácora en la consola: leer el día, escribir una nota y anular un registro. Anular NO borra ni
 * edita: crea un registro nuevo con el motivo, que apunta al original (regla 5). El supervisor solo
 * ve los registros de las sedes de su zona.
 */
@RestController
public class BitacoraController {

  public record Registro(
      long id,
      String hora,
      String usuario,
      String rol,
      String sede,
      String accion,
      String detalle,
      Long anulaA,
      String motivoAnulacion,
      Long anuladoPor) {}

  public record Nota(String texto, Short sedeId) {}

  public record Anulacion(String motivo) {}

  private final JdbcClient jdbc;
  private final Bitacora bitacora;
  private final Clock reloj;

  public BitacoraController(JdbcClient jdbc, Bitacora bitacora, Clock reloj) {
    this.jdbc = jdbc;
    this.bitacora = bitacora;
    this.reloj = reloj;
  }

  @GetMapping("/api/v1/bitacora")
  @PreAuthorize("hasAuthority('BITACORA_VER')")
  @Transactional(readOnly = true)
  public List<Registro> dia(
      @AuthenticationPrincipal UsuarioActual quien, @RequestParam(required = false) String fecha) {
    LocalDate dia;
    try {
      dia =
          fecha == null || fecha.isBlank()
              ? LocalDate.ofInstant(reloj.instant(), Turnos.LIMA)
              : LocalDate.parse(fecha);
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("La fecha debe tener el formato AAAA-MM-DD.");
    }
    // El supervisor ve la bitácora de las sedes de TODAS las zonas (D137), pero no los registros
    // de administración (los que no son de ninguna sede: usuarios, personal, importaciones).
    boolean soloSedes = quien.zonaLimitada() != null;
    return jdbc.sql(
            """
            SELECT b.id, to_char(b.hora_servidor AT TIME ZONE 'America/Lima', 'HH24:MI:SS') AS hora,
                   b.usuario_nombre, b.rol, s.nombre AS sede, b.accion, b.detalle::text AS detalle,
                   b.anula_a, b.motivo_anulacion,
                   (SELECT a.id FROM bitacora a WHERE a.anula_a = b.id) AS anulado_por
              FROM bitacora b LEFT JOIN sede s ON s.id = b.sede_id
             WHERE b.hora_servidor >= (CAST(:d AS date)::timestamp AT TIME ZONE 'America/Lima')
               AND b.hora_servidor < ((CAST(:d AS date) + 1)::timestamp AT TIME ZONE 'America/Lima')
               AND (NOT :soloSedes OR b.sede_id IS NOT NULL
                    OR (b.anula_a IS NOT NULL AND EXISTS (
                          SELECT 1 FROM bitacora o WHERE o.id = b.anula_a
                             AND o.sede_id IS NOT NULL)))
             ORDER BY b.id DESC LIMIT 500
            """)
        .param("d", dia)
        .param("soloSedes", soloSedes)
        .query(
            (rs, n) -> {
              long anula = rs.getLong("anula_a");
              Long anulaA = rs.wasNull() ? null : anula;
              long por = rs.getLong("anulado_por");
              Long anuladoPor = rs.wasNull() ? null : por;
              return new Registro(
                  rs.getLong("id"),
                  rs.getString("hora"),
                  rs.getString("usuario_nombre"),
                  rs.getString("rol"),
                  rs.getString("sede"),
                  rs.getString("accion"),
                  rs.getString("detalle"),
                  anulaA,
                  rs.getString("motivo_anulacion"),
                  anuladoPor);
            })
        .list();
  }

  @PostMapping("/api/v1/bitacora/notas")
  @PreAuthorize("hasAuthority('BITACORA_ESCRIBIR')")
  @Transactional
  public Map<String, String> nota(
      @AuthenticationPrincipal UsuarioActual quien, @RequestBody Nota n) {
    String texto = TextoSeguro.limpiar(n.texto() == null ? "" : n.texto(), 1000);
    if (texto.codePointCount(0, texto.length()) < 3) {
      throw ErrorDeNegocio.invalido("Escribe la nota (al menos 3 letras).");
    }
    Short sede = n.sedeId();
    if (sede != null) {
      Short zonaSede =
          jdbc.sql("SELECT zona_id FROM sede WHERE id = :s")
              .param("s", sede)
              .query(Short.class)
              .optional()
              .orElseThrow(() -> ErrorDeNegocio.invalido("Esa sede no existe."));
      if (!quien.esDeSuZona(zonaSede)) {
        throw new ErrorDeNegocio(403, "Esa sede no es de tu zona.");
      }
    }
    long id = bitacora.deUsuario(quien, sede, "NOTA_MANUAL", Map.of("nota", texto));
    return Map.of("mensaje", "Nota guardada con el número " + id + ".");
  }

  @PostMapping("/api/v1/bitacora/{id}/anular")
  @PreAuthorize("hasAuthority('BITACORA_ANULAR')")
  @Transactional
  public Map<String, String> anular(
      @AuthenticationPrincipal UsuarioActual quien,
      @PathVariable long id,
      @RequestBody Anulacion a) {
    String motivo = TextoSeguro.limpiar(a.motivo() == null ? "" : a.motivo(), 500);
    if (motivo.codePointCount(0, motivo.length()) < 10) {
      throw ErrorDeNegocio.invalido("El motivo de la anulación debe tener al menos 10 letras.");
    }
    List<Map<String, Object>> filas =
        jdbc.sql(
                """
                SELECT b.sede_id, s.zona_id, (b.anula_a IS NOT NULL) AS es_anulacion,
                       EXISTS (SELECT 1 FROM bitacora x WHERE x.anula_a = b.id) AS ya_anulado,
                       b.accion,
                       (SELECT 'N.º ' || o.id || ', del '
                               || to_char(o.hora_servidor AT TIME ZONE 'America/Lima', 'DD/MM')
                          FROM solicitud y JOIN bitacora o ON o.id = y.bitacora_id
                         WHERE b.accion = 'DOBLE_TURNO_A_MANO'
                           AND y.id::text = b.detalle ->> 'solicitud') AS autorizacion
                  FROM bitacora b LEFT JOIN sede s ON s.id = b.sede_id WHERE b.id = :id
                """)
            .param("id", id)
            .query()
            .listOfRows();
    if (filas.isEmpty()) {
      throw ErrorDeNegocio.noExiste("Ese registro no existe.");
    }
    Map<String, Object> original = filas.get(0);
    if (Boolean.TRUE.equals(original.get("es_anulacion"))) {
      throw ErrorDeNegocio.conflicto("Una anulación no se puede anular.");
    }
    if (Boolean.TRUE.equals(original.get("ya_anulado"))) {
      throw ErrorDeNegocio.conflicto("Ese registro ya fue anulado.");
    }
    Object zonaOriginal = original.get("zona_id");
    if (quien.limitadoASusZonas()
        && (zonaOriginal == null || !quien.esDeSuZona(((Number) zonaOriginal).shortValue()))) {
      throw new ErrorDeNegocio(403, "Ese registro no es de tu zona.");
    }
    seAnulaEnOtroLado(original);
    Object sedeOriginal = original.get("sede_id");
    Short sede = sedeOriginal == null ? null : ((Number) sedeOriginal).shortValue();
    long nuevo = bitacora.anular(quien, id, sede, motivo);
    return Map.of(
        "mensaje",
        "Registro " + id + " anulado con el registro " + nuevo + ". El original se conserva.");
  }

  /**
   * Lo que se registró a mano (D275) no se deshace anulando su registro aquí: el puesto seguiría
   * cubierto y las horas se seguirían pagando. En vez de aceptarlo sin que pase nada, dice dónde.
   */
  private static void seAnulaEnOtroLado(Map<String, Object> original) {
    switch ((String) original.get("accion")) {
      case "DOBLE_TURNO_A_MANO" ->
          throw ErrorDeNegocio.conflicto(
              "Anular este registro no quita esas horas. Anula el registro «Doble turno autorizado»"
                  + " ("
                  + original.get("autorizacion")
                  + ").");
      case "INGRESO_A_MANO", "INGRESO_A_MANO_CORREGIDO" ->
          throw ErrorDeNegocio.conflicto(
              "Anular este registro no cambia el puesto ni el tareo. Ese ingreso se anula en «Sedes y"
                  + " relevos», con «Anular el ingreso…».");
      default -> {
        // los demás se anulan aquí, como siempre
      }
    }
  }

  @GetMapping("/api/v1/bitacora/integridad")
  @PreAuthorize("hasAuthority('BITACORA_VER')")
  public Map<String, Object> integridad() {
    // 0 = íntegra (los números empiezan en 1); -1 = falta el final; otro = primer registro roto.
    long roto =
        jdbc.sql("SELECT coalesce(bitacora_verificar_cadena(), 0)").query(Long.class).single();
    if (roto == 0) {
      return Map.<String, Object>of(
          "integra", true, "mensaje", "La bitácora está íntegra: nada fue alterado.");
    }
    return Map.<String, Object>of(
        "integra",
        false,
        "mensaje",
        roto == -1
            ? "Falta el final de la bitácora: alguien borró registros. Avisa al responsable."
            : "El registro " + roto + " fue alterado. Avisa al responsable.");
  }
}
