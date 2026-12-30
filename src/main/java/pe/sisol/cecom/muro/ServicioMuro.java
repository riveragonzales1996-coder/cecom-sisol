package pe.sisol.cecom.muro;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.NombreCorto;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.programacion.ServicioTurnosSinNadie;
import pe.sisol.cecom.programacion.ServicioTurnosSinNadie.TurnoSinNadie;

/**
 * El muro de Inicio (D231): lo que mandan los agentes, como en un grupo de mensajes. Ocurrencias
 * (con sus fotos), emergencias y reportes de ronda de las últimas 24 horas, con la sede bien a la
 * vista. Lo ven quienes ven las ocurrencias (PULSO_VER); las fotos se abren aparte y solo con
 * OCURRENCIA_ATENDER (administrador, operador y supervisores, D155), igual que en la pestaña
 * Ocurrencias (cada apertura queda en la bitácora).
 *
 * <p>Arriba avisa los turnos sin nadie programado (D283).
 */
@Service
public class ServicioMuro {

  static final Duration VENTANA = Duration.ofHours(24);
  static final int MAXIMO_MENSAJES = 150;
  static final int MAXIMO_REPORTES = 600;
  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");
  private static final DateTimeFormatter DIA_HORA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

  /**
   * Una ocurrencia o una emergencia.
   *
   * @param tipo OCURRENCIA o EMERGENCIA
   * @param estado SIN_ATENDER o ATENDIDA
   */
  public record Mensaje(
      String clave,
      String tipo,
      long id,
      String hora,
      String horaTexto,
      String agente,
      String sedeCodigo,
      String sedeCorta,
      String sedeNombre,
      String zona,
      String texto,
      int fotos,
      int fotosVigentes,
      String estado,
      String atendidaPor,
      String atendidaHora,
      String respuesta) {}

  /** Un reporte de ronda, en una línea. */
  public record Reporte(
      String clave,
      String hora,
      String horaTexto,
      String agente,
      String sedeCodigo,
      String sedeCorta,
      String zona,
      String ronda,
      boolean valido,
      String motivo,
      boolean simulador) {}

  public record Resumen(
      int ocurrencias,
      int ocurrenciasSinAtender,
      int emergencias,
      int emergenciasSinAtender,
      int reportes,
      int reportesNoValidos) {}

  public record Muro(
      String ahora,
      int horas,
      boolean puedoVerFotos,
      boolean puedoAtender,
      Resumen resumen,
      List<Mensaje> mensajes,
      List<Reporte> reportes,
      List<TurnoSinNadie> turnosSinNadie) {}

  private record Ordenable(Instant hora, Mensaje mensaje) {}

  private final MuroRepositorio repo;
  private final ServicioTurnosSinNadie sinNadie;
  private final Clock reloj;

  public ServicioMuro(MuroRepositorio repo, ServicioTurnosSinNadie sinNadie, Clock reloj) {
    this.repo = repo;
    this.sinNadie = sinNadie;
    this.reloj = reloj;
  }

  private static String hora(Instant i, Instant ahora) {
    var dia = i.atZone(Turnos.LIMA);
    boolean hoy = dia.toLocalDate().equals(ahora.atZone(Turnos.LIMA).toLocalDate());
    return (hoy ? HORA : DIA_HORA).format(dia);
  }

  private static String corta(String nombre) {
    return nombre == null ? "Sin sede" : NombreCorto.deSede(nombre);
  }

  @Transactional(readOnly = true)
  public Muro muro(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver el muro.");
    }
    Instant ahora = reloj.instant();
    Instant desde = ahora.minus(VENTANA);
    List<Ordenable> todos = new ArrayList<>();
    int ocurrencias = 0;
    int ocuSinAtender = 0;
    for (MuroRepositorio.Mensaje m : repo.ocurrencias(desde, MAXIMO_MENSAJES)) {
      ocurrencias++;
      if (m.atendidaEn() == null) {
        ocuSinAtender++;
      }
      todos.add(new Ordenable(m.hora(), mensaje("OCURRENCIA", "O", m, ahora)));
    }
    int emergencias = 0;
    int emeSinAtender = 0;
    for (MuroRepositorio.Mensaje m : repo.emergencias(desde, MAXIMO_MENSAJES)) {
      emergencias++;
      if (m.atendidaEn() == null) {
        emeSinAtender++;
      }
      todos.add(new Ordenable(m.hora(), mensaje("EMERGENCIA", "E", m, ahora)));
    }
    // Lo más nuevo arriba (se ordena por la hora, no por su texto).
    todos.sort(Comparator.comparing(Ordenable::hora).reversed());
    List<Mensaje> mensajes = todos.stream().map(Ordenable::mensaje).toList();

    List<Reporte> reportes = new ArrayList<>();
    int noValidos = 0;
    for (MuroRepositorio.Reporte r : repo.reportes(desde, MAXIMO_REPORTES)) {
      if (!r.aceptado()) {
        noValidos++;
      }
      reportes.add(
          new Reporte(
              "R" + r.id(),
              r.hora().toString(),
              hora(r.hora(), ahora),
              r.agente(),
              r.sedeCodigo(),
              corta(r.sedeNombre()),
              r.zona(),
              r.ronda() == null ? null : HORA.format(r.ronda()),
              r.aceptado(),
              r.motivo(),
              r.simulador()));
    }
    return new Muro(
        ahora.toString(),
        (int) VENTANA.toHours(),
        quien.puede("OCURRENCIA_ATENDER"),
        quien.puede("OCURRENCIA_ATENDER"),
        new Resumen(
            ocurrencias, ocuSinAtender, emergencias, emeSinAtender, reportes.size(), noValidos),
        mensajes,
        reportes,
        sinNadie.mirar(ahora));
  }

  private static Mensaje mensaje(
      String tipo, String prefijo, MuroRepositorio.Mensaje m, Instant ahora) {
    boolean atendida = m.atendidaEn() != null;
    return new Mensaje(
        prefijo + m.id(),
        tipo,
        m.id(),
        m.hora().toString(),
        hora(m.hora(), ahora),
        m.agente(),
        m.sedeCodigo(),
        corta(m.sedeNombre()),
        m.sedeNombre(),
        m.zona(),
        m.texto(),
        m.fotos(),
        m.fotosVigentes(),
        atendida ? "ATENDIDA" : "SIN_ATENDER",
        m.atendidaPor(),
        atendida ? hora(m.atendidaEn(), ahora) : null,
        m.respuesta());
  }
}
