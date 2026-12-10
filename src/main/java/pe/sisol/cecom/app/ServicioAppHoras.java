package pe.sisol.cecom.app;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.tareo.ServicioTareo;
import pe.sisol.cecom.tareo.ServicioTareo.Celda;
import pe.sisol.cecom.tareo.ServicioTareo.DiaMes;
import pe.sisol.cecom.tareo.ServicioTareo.MesDelAgente;

/**
 * «Mis horas» (F2.5, D46): el mes en curso del agente, del día 1 a hoy y semana por semana (D209),
 * con el MISMO cálculo del tareo (ingreso, salida, faltas y días libres). Cada día trabajado cuenta
 * 12 horas normales (D210); las extras son las de sus dobles turnos autorizados, como en el tareo.
 * El tareo se puede corregir siempre (D124): lo que ve es lo de este momento.
 */
@Service
public class ServicioAppHoras {

  /** Horas normales de cada día trabajado: el turno completo (D210). */
  public static final int HORAS_POR_DIA = 12;

  /**
   * Un día del mes.
   *
   * @param estado el del tareo: TRABAJADO, RETEN, FALTA, EN_CURSO, PROGRAMADO, DESCANSO, PERMISO,
   *     DESCANSO_MEDICO, VACACIONES, FERIADO_LIBRE, DOBLE_TURNO o null (sin registro)
   * @param horasNormales 12 si trabajó (o estuvo de retén); si no, 0
   * @param horasExtras las de sus dobles turnos de ese día (null si no hubo)
   * @param corregido si el centro de control corrigió ese día (no dice quién ni por qué)
   */
  public record DiaHoras(
      String fecha,
      String estado,
      String texto,
      String turno,
      String sede,
      String ingreso,
      String salida,
      boolean salidaEstimada,
      int horasNormales,
      Integer horasExtras,
      String sedeExtra,
      String feriado,
      boolean corregido) {}

  public record SemanaHoras(
      String desde,
      String hasta,
      List<DiaHoras> dias,
      int trabajados,
      int horasNormales,
      int horasExtras) {}

  public record Totales(
      int trabajados,
      int horasNormales,
      int horasExtras,
      int faltas,
      int descansos,
      int permisos,
      int descansosMedicos,
      int vacaciones,
      int feriadosLibres,
      int feriadosTrabajados) {}

  /** Su mes, del día 1 a hoy. Las semanas van de lunes a domingo, la más reciente primero. */
  public record HorasVista(
      String mes, String hoy, int horasPorDia, List<SemanaHoras> semanas, Totales totales) {}

  private final ServicioTareo tareo;

  public ServicioAppHoras(ServicioTareo tareo) {
    this.tareo = tareo;
  }

  @Transactional(readOnly = true)
  public HorasVista horas(AgenteActual quien, Instant ahora) {
    MesDelAgente m = tareo.delAgente(quien.agenteId(), ahora).orElse(null);
    if (m == null) {
      LocalDate hoy = ahora.atZone(Turnos.LIMA).toLocalDate();
      return new HorasVista(
          YearMonth.from(hoy).toString(),
          hoy.toString(),
          HORAS_POR_DIA,
          List.of(),
          new Totales(0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
    }
    return vista(m);
  }

  /** Arma la vista del mes: del día 1 a hoy, en semanas de lunes a domingo. */
  static HorasVista vista(MesDelAgente m) {
    YearMonth mes = YearMonth.parse(m.mes());
    LocalDate hoy = m.hoy();
    List<SemanaHoras> semanas = new ArrayList<>();
    List<DiaHoras> semana = new ArrayList<>();
    int trabajados = 0;
    int extras = 0;
    int faltas = 0;
    int descansos = 0;
    int permisos = 0;
    int medicos = 0;
    int vacaciones = 0;
    int feriadosLibres = 0;
    int feriadosTrabajados = 0;
    for (int d = 1; d <= hoy.getDayOfMonth(); d++) {
      LocalDate f = mes.atDay(d);
      Celda c = m.fila().dias().get(d - 1);
      DiaMes dm = m.dias().get(d - 1);
      String estado = c.estado();
      boolean trabajo = "TRABAJADO".equals(estado) || "RETEN".equals(estado);
      int normales = trabajo ? HORAS_POR_DIA : 0;
      int extrasDia = c.horasExtra() == null ? 0 : c.horasExtra();
      if (trabajo) {
        trabajados++;
        if (c.feriado()) {
          feriadosTrabajados++;
        }
      }
      extras += extrasDia;
      if (estado != null) {
        switch (estado) {
          case "FALTA" -> faltas++;
          case "DESCANSO" -> descansos++;
          case "PERMISO" -> permisos++;
          case "DESCANSO_MEDICO" -> medicos++;
          case "VACACIONES" -> vacaciones++;
          case "FERIADO_LIBRE" -> feriadosLibres++;
          default -> {
            // trabajado, retén, programado, en curso o doble turno: ya contado arriba
          }
        }
      }
      semana.add(
          new DiaHoras(
              f.toString(),
              estado,
              ServicioTareo.nombreDelDia(estado),
              c.turno(),
              c.sede(),
              c.ingreso(),
              c.salida(),
              c.salidaEstimada(),
              normales,
              c.horasExtra(),
              c.sedeExtra(),
              dm.feriado(),
              c.corregido()));
      if (f.getDayOfWeek() == DayOfWeek.SUNDAY || d == hoy.getDayOfMonth()) {
        semanas.add(cerrar(semana));
        semana = new ArrayList<>();
      }
    }
    // La semana de hoy primero: es la que más mira.
    List<SemanaHoras> recientes = new ArrayList<>(semanas);
    Collections.reverse(recientes);
    return new HorasVista(
        mes.toString(),
        hoy.toString(),
        HORAS_POR_DIA,
        List.copyOf(recientes),
        new Totales(
            trabajados,
            trabajados * HORAS_POR_DIA,
            extras,
            faltas,
            descansos,
            permisos,
            medicos,
            vacaciones,
            feriadosLibres,
            feriadosTrabajados));
  }

  private static SemanaHoras cerrar(List<DiaHoras> dias) {
    int trabajados = 0;
    int normales = 0;
    int extras = 0;
    for (DiaHoras d : dias) {
      if (d.horasNormales() > 0) {
        trabajados++;
      }
      normales += d.horasNormales();
      extras += d.horasExtras() == null ? 0 : d.horasExtras();
    }
    return new SemanaHoras(
        dias.get(0).fecha(),
        dias.get(dias.size() - 1).fecha(),
        List.copyOf(dias),
        trabajados,
        normales,
        extras);
  }
}
