package pe.sisol.cecom.operacion;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Cambio de sede por fuerza mayor con el turno ya empezado (D226). Solo el administrador, con
 * motivo. El turno del agente pasa a la otra sede (aunque sea de otra zona); si ya había llegado,
 * debe volver a marcar su llegada allí. El puesto que deja queda sin asignar. Lo que había antes
 * queda en {@code cambio_fuerza_mayor} (la base solo deja abrir sus candados junto con esa
 * constancia) y el tareo cuenta el turno completo en la sede nueva, desde la llegada original.
 */
@Service
public class ServicioFuerzaMayor {

  private record Antes(
      long asignacionId,
      long agenteId,
      String estado,
      java.time.OffsetDateTime validadoEn,
      Long validadoPor,
      boolean validadoPorSistema,
      Long lecturaId,
      BigDecimal distancia,
      int version) {}

  private record Destino(short id, String codigo, String nombre, short zonaId) {}

  private final JdbcClient jdbc;
  private final Puestos puestos;
  private final Bitacora bitacora;

  public ServicioFuerzaMayor(JdbcClient jdbc, Puestos puestos, Bitacora bitacora) {
    this.jdbc = jdbc;
    this.puestos = puestos;
    this.bitacora = bitacora;
  }

  @Transactional
  public String cambiar(UsuarioActual quien, long relevoId, Short sedeDestinoId, String texto) {
    if (!"ADMIN".equals(quien.rol())) {
      throw new ErrorDeNegocio(403, "Solo el administrador cambia de sede por fuerza mayor.");
    }
    String motivo =
        Puestos.motivo(texto, "Escribe el motivo de fuerza mayor (al menos 10 letras).");
    if (sedeDestinoId == null) {
      throw ErrorDeNegocio.invalido("Elige la sede a la que va el agente.");
    }
    OperacionRepositorio.Relevo r = puestos.cargar(quien, relevoId);
    puestos.exigirVentana(r);
    if (r.sedeId() == sedeDestinoId) {
      throw ErrorDeNegocio.invalido("El agente ya está en esa sede: elige otra.");
    }
    Antes a =
        antes(relevoId)
            .orElseThrow(
                () -> ErrorDeNegocio.noExiste("Ese puesto no existe o no es de un titular."));
    if (!"PENDIENTE".equals(a.estado()) && !"VALIDADO".equals(a.estado())) {
      throw ErrorDeNegocio.conflicto(
          "Ese puesto ya se cubrió de otra forma (excepción, retén, doble turno o cambio de"
              + " sede): no se cambia por fuerza mayor.");
    }
    if (conActividad(relevoId)) {
      throw ErrorDeNegocio.conflicto(
          "Ese puesto tiene una solicitud, un retén en camino o un doble turno en curso."
              + " Resuélvelo primero.");
    }
    Destino d =
        destino(sedeDestinoId)
            .orElseThrow(() -> ErrorDeNegocio.invalido("Esa sede no existe o está dada de baja."));
    jdbc.sql(
            """
            INSERT INTO cambio_fuerza_mayor (relevo_id, asignacion_id, agente_id, fecha_operativa,
                   turno, sede_origen_id, sede_destino_id, estado_antes, validado_en_antes,
                   validado_por_antes, validado_por_sistema_antes, lectura_antes, distancia_antes,
                   motivo, autorizado_por)
            VALUES (:r, :a, :ag, :f, :t, :so, :sd, :e, :ve, :vp, :vs, :l, :di, :m, :u)
            """)
        .param("r", relevoId)
        .param("a", a.asignacionId())
        .param("ag", a.agenteId())
        .param("f", r.fechaOperativa())
        .param("t", r.turno())
        .param("so", r.sedeId())
        .param("sd", d.id())
        .param("e", a.estado())
        .param("ve", a.validadoEn(), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("vp", a.validadoPor(), Types.BIGINT)
        .param("vs", a.validadoPorSistema())
        .param("l", a.lecturaId(), Types.BIGINT)
        .param("di", a.distancia(), Types.NUMERIC)
        .param("m", motivo)
        .param("u", quien.id())
        .update();
    int asignacion =
        jdbc.sql(
                """
                UPDATE asignacion SET sede_id = :s, zona_id = :z, actualizado_por = :u,
                       version = version + 1
                 WHERE id = :a AND tipo = 'TITULAR' AND estado = 'PROGRAMADA'
                """)
            .param("s", d.id())
            .param("z", d.zonaId())
            .param("u", quien.id())
            .param("a", a.asignacionId())
            .update();
    int relevo =
        jdbc.sql(
                """
                UPDATE relevo SET sede_id = :s, estado = 'PENDIENTE', lectura_id = NULL,
                       distancia_m = NULL, fase_al_validar = NULL, validado_por = NULL,
                       validado_en = NULL, validado_por_sistema = false, version = version + 1
                 WHERE id = :r AND version = :v
                """)
            .param("s", d.id())
            .param("r", relevoId)
            .param("v", a.version())
            .update();
    if (asignacion != 1 || relevo != 1) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona cambió ese puesto en este momento. Actualiza la pantalla.");
    }
    String de = r.sedeCodigo() + " · " + r.sedeNombre();
    String a2 = d.codigo() + " · " + d.nombre();
    Map<String, String> det =
        ServicioRelevos.detalle(
            "agente",
            r.titular(),
            "de",
            de,
            "a",
            a2,
            "habia_llegado",
            "VALIDADO".equals(a.estado()) ? "sí" : "no",
            "motivo",
            motivo);
    bitacora.deUsuario(quien, r.sedeId(), "CAMBIO_SEDE_FUERZA_MAYOR", det);
    bitacora.deUsuario(quien, d.id(), "CAMBIO_SEDE_FUERZA_MAYOR", det);
    // D274: quien no tiene celular no puede marcarla; se la registra el operador.
    boolean sinCelular =
        jdbc.sql("SELECT sin_celular(:a)").param("a", r.titularId()).query(Boolean.class).single();
    return r.titular()
        + " pasa de "
        + de
        + " a "
        + a2
        + " por fuerza mayor. "
        + (sinCelular
            ? "No tiene celular: cuando llegue, el operador registra su ingreso a mano en "
            : "Debe marcar su llegada en ")
        + d.nombre()
        + ". El puesto que deja en "
        + r.sedeNombre()
        + " queda sin asignar.";
  }

  private Optional<Antes> antes(long relevoId) {
    return jdbc.sql(
            """
            SELECT r.asignacion_id, a.agente_id, r.estado, r.validado_en, r.validado_por,
                   r.validado_por_sistema, r.lectura_id, r.distancia_m, r.version
              FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
             WHERE r.id = :r AND a.tipo = 'TITULAR' AND a.estado = 'PROGRAMADA'
            """)
        .param("r", relevoId)
        .query(
            (rs, n) ->
                new Antes(
                    rs.getLong("asignacion_id"),
                    rs.getLong("agente_id"),
                    rs.getString("estado"),
                    rs.getObject("validado_en", java.time.OffsetDateTime.class),
                    rs.getObject("validado_por", Long.class),
                    rs.getBoolean("validado_por_sistema"),
                    rs.getObject("lectura_id", Long.class),
                    rs.getBigDecimal("distancia_m"),
                    rs.getInt("version")))
        .optional();
  }

  private boolean conActividad(long relevoId) {
    return Boolean.TRUE.equals(
        jdbc.sql(
                """
                SELECT EXISTS (SELECT 1 FROM solicitud s
                                WHERE (s.relevo_id = :r OR s.relevo_origen_id = :r)
                                  AND s.estado IN ('PENDIENTE', 'AUTORIZADA'))
                    OR EXISTS (SELECT 1 FROM envio_reten e
                                WHERE e.relevo_id = :r AND e.estado = 'EN_CAMINO')
                    OR EXISTS (SELECT 1 FROM contingencia c WHERE c.relevo_id = :r)
                """)
            .param("r", relevoId)
            .query(Boolean.class)
            .single());
  }

  private Optional<Destino> destino(short sedeId) {
    return jdbc.sql("SELECT id, codigo, nombre, zona_id FROM sede WHERE id = :s AND activa")
        .param("s", sedeId)
        .query(
            (rs, n) ->
                new Destino(
                    rs.getShort("id"),
                    rs.getString("codigo"),
                    rs.getString("nombre"),
                    rs.getShort("zona_id")))
        .optional();
  }
}
