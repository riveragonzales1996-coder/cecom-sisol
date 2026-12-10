package pe.sisol.cecom.app;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.EquiposDelRelevo;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Relevo de equipos desde la app (D51, D54, D70): al llegar, el agente marca lo que recibe. Lo que
 * no marca es faltante: queda registrado, la base lo ve en el tablero y en la bitácora, y el relevo
 * sigue su curso. Solo lo registra quien llegó a ese puesto, después de su llegada.
 */
@Service
public class ServicioAppEquipos {

  /** Respuesta para la app. */
  public record Registro(String codigo, List<String> faltantes, String mensaje) {}

  private final AppRepositorio repo;
  private final OperacionRepositorio operacion;
  private final Turnos turnos;
  private final Bitacora bitacora;

  public ServicioAppEquipos(
      AppRepositorio repo, OperacionRepositorio operacion, Turnos turnos, Bitacora bitacora) {
    this.repo = repo;
    this.operacion = operacion;
    this.turnos = turnos;
    this.bitacora = bitacora;
  }

  @Transactional
  public Registro registrar(
      AgenteActual quien,
      String uuidTexto,
      List<String> recibidos,
      Boolean arma,
      List<String> armaRecibidos,
      String comentario,
      String horaCelularTexto,
      Instant ahora) {
    UUID uuid;
    Instant horaCelular;
    try {
      uuid = UUID.fromString(uuidTexto);
      horaCelular = Instant.parse(horaCelularTexto);
    } catch (RuntimeException e) {
      throw incompleto();
    }
    if (arma == null) {
      throw incompleto();
    }
    List<String> rec = normalizar(recibidos, EquiposDelRelevo.EQUIPOS);
    List<String> armaRec = normalizar(armaRecibidos, EquiposDelRelevo.DEL_ARMA);
    if (!arma && !armaRec.isEmpty()) {
      throw incompleto();
    }
    String com = comentario == null ? "" : TextoSeguro.limpiar(comentario, 500).strip();

    // El mismo envío repetido (la app no supo si llegó): se responde lo mismo, sin duplicar.
    Optional<List<String>> repetido = repo.faltantesDe(uuid, quien.agenteId());
    if (repetido.isPresent()) {
      return new Registro("REGISTRADO", repetido.get(), mensaje(repetido.get()));
    }
    long relevoId =
        puestoOcupado(quien.agenteId(), ahora)
            .orElseThrow(
                () ->
                    new ErrorDeApp(
                        409,
                        "SIN_LLEGADA",
                        "Los equipos se registran cuando tu llegada ya está validada. Primero"
                            + " reporta tu llegada."));
    OperacionRepositorio.Relevo r =
        operacion
            .relevo(relevoId)
            .orElseThrow(() -> new ErrorDeApp(409, "SIN_LLEGADA", "Ese puesto ya no existe."));
    List<String> faltantes =
        repo.guardarEquipos(
                uuid,
                relevoId,
                quien.agenteId(),
                quien.celularId(),
                rec,
                arma,
                armaRec,
                com.isEmpty() ? null : com,
                horaCelular)
            .orElseGet(() -> repo.faltantesDe(uuid, quien.agenteId()).orElse(List.of()));
    Map<String, String> d = new LinkedHashMap<>();
    d.put("agente", quien.nombre());
    d.put("puesto_de", r.titular());
    d.put("recibidos", ninguno(EquiposDelRelevo.nombres(rec)));
    d.put("arma", arma ? "Sí" : "No");
    if (arma) {
      d.put("del_arma", ninguno(EquiposDelRelevo.nombres(armaRec)));
    }
    d.put("faltantes", ninguno(EquiposDelRelevo.nombres(faltantes)));
    if (!com.isEmpty()) {
      d.put("comentario", com);
    }
    bitacora.delSistema(r.sedeId(), "RELEVO_EQUIPOS", d);
    return new Registro("REGISTRADO", faltantes, mensaje(faltantes));
  }

  private Optional<Long> puestoOcupado(long agenteId, Instant ahora) {
    List<Turnos.TurnoOperativo> candidatos = new ArrayList<>();
    candidatos.add(turnos.de(ahora));
    Turnos.TurnoOperativo siguiente = turnos.propuesto(ahora);
    if (!candidatos.contains(siguiente)) {
      candidatos.add(siguiente);
    }
    for (Turnos.TurnoOperativo t : candidatos) {
      Optional<Long> id = operacion.puestoOcupado(agenteId, t.fechaOperativa(), t.turno().name());
      if (id.isPresent()) {
        return id;
      }
    }
    return Optional.empty();
  }

  /** Solo códigos de la lista fija, sin repetir y en el orden de la lista. */
  private static List<String> normalizar(List<String> valores, List<String> permitidos) {
    if (valores == null) {
      return List.of();
    }
    for (String v : valores) {
      if (v == null || !permitidos.contains(v)) {
        throw incompleto();
      }
    }
    return permitidos.stream().filter(valores::contains).toList();
  }

  private static String ninguno(String texto) {
    return texto == null ? "ninguno" : texto;
  }

  private static String mensaje(List<String> faltantes) {
    if (faltantes.isEmpty()) {
      return "Equipos registrados: recibiste todo. Buen turno.";
    }
    return "Equipos registrados. Falta: "
        + EquiposDelRelevo.nombres(faltantes)
        + ". La base ya lo sabe; el relevo sigue normal.";
  }

  private static ErrorDeApp incompleto() {
    return new ErrorDeApp(
        400, "DATOS_INCOMPLETOS", "Faltan datos del relevo de equipos o no son válidos.");
  }
}
