package pe.sisol.cecom.programacion;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.NombreCorto;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.excel.LibroExcel;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Libre;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Persona;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sede;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Sup;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.SupDia;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Turno;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Excel de la programación de un mes (D242): una fila por agente y una columna por día, con su
 * turno y su sede; además lo programado por sede, los supervisores y el detalle de coberturas. Solo
 * el administrador; queda en la bitácora. Se descarga desde Configuración.
 */
@Service
public class ExcelProgramacion {

  /** Desde qué mes se puede pedir (igual que el tareo). */
  static final YearMonth PRIMER_MES = YearMonth.of(2024, 1);

  private static final String[] LETRAS = {"L", "M", "M", "J", "V", "S", "D"};
  private static final List<String> NOMBRE_ZONA = List.of("Norte", "Sur", "Este", "Centro");
  private static final String[] MESES = {
    "enero",
    "febrero",
    "marzo",
    "abril",
    "mayo",
    "junio",
    "julio",
    "agosto",
    "septiembre",
    "octubre",
    "noviembre",
    "diciembre"
  };
  private static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final DateTimeFormatter DIA_Y_HORA =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

  /** Un archivo para descargar. */
  public record Archivo(String nombre, byte[] contenido) {
    public Archivo {
      contenido = contenido.clone();
    }

    @Override
    public byte[] contenido() {
      return contenido.clone();
    }
  }

  private final ProgramacionRepositorio repo;
  private final Bitacora bitacora;
  private final Clock reloj;

  public ExcelProgramacion(ProgramacionRepositorio repo, Bitacora bitacora, Clock reloj) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.reloj = reloj;
  }

  /** Cuenta lo de una persona en el mes. */
  private static final class Cuenta {
    int dia;
    int noche;
    int retenes;
    int descansos;
    int permisos;
    int medicos;
    int vacaciones;
    int feriados;
    int dobles;
    int sinProgramar;
  }

  @Transactional
  public Archivo excel(UsuarioActual quien, String mesTexto) {
    if (!quien.puede("ASIGNACIONES_EDITAR") || !quien.puede("EXPORTAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador descarga el Excel de la programación.");
    }
    LocalDate hoy = reloj.instant().atZone(Turnos.LIMA).toLocalDate();
    YearMonth mes = mes(mesTexto, hoy);
    LocalDate desde = mes.atDay(1);
    LocalDate hasta = mes.atEndOfMonth();
    int n = mes.lengthOfMonth();
    Map<LocalDate, String> feriados = repo.feriados(desde, hasta);

    Map<String, List<Turno>> turnosDe = new HashMap<>();
    List<Turno> turnos = repo.turnos(desde, hasta);
    for (Turno t : turnos) {
      turnosDe.computeIfAbsent(t.agenteId() + "|" + t.fecha(), k -> new ArrayList<>()).add(t);
    }
    Map<String, Libre> libreDe = new HashMap<>();
    List<Libre> libres = repo.libres(desde, hasta);
    for (Libre l : libres) {
      libreDe.put(l.agenteId() + "|" + l.fecha(), l);
    }

    // Personas: las vigentes y, al final, las que ya no están pero tuvieron algo en el mes.
    List<Persona> personas = new ArrayList<>(repo.personas());
    Set<Long> vigentes = new HashSet<>();
    for (Persona p : personas) {
      vigentes.add(p.id());
    }
    Set<Long> deBaja = new HashSet<>();
    for (Turno t : turnos) {
      if (!vigentes.contains(t.agenteId())) {
        deBaja.add(t.agenteId());
      }
    }
    for (Libre l : libres) {
      if (!vigentes.contains(l.agenteId())) {
        deBaja.add(l.agenteId());
      }
    }
    if (!deBaja.isEmpty()) {
      personas.addAll(repo.personasPorId(deBaja));
    }
    Map<Long, String> nombreDe = new HashMap<>();
    Map<Short, String> nombreSede = new HashMap<>();
    for (Persona p : personas) {
      nombreDe.put(p.id(), p.nombre());
    }
    List<Sede> sedes = repo.sedes();
    for (Sede s : sedes) {
      nombreSede.put(s.id(), NombreCorto.deSede(s.nombre()));
    }

    // ---- Hoja 1: una fila por persona.
    List<Object> cab =
        new ArrayList<>(
            List.of("N°", "Apellidos y nombres", "Tipo", "Sede habitual", "Turno", "Zona"));
    for (int d = 1; d <= n; d++) {
      LocalDate f = mes.atDay(d);
      cab.add(
          LETRAS[f.getDayOfWeek().getValue() - 1]
              + " "
              + d
              + (feriados.containsKey(f) ? " (fer.)" : ""));
    }
    cab.addAll(
        List.of(
            "Días de día",
            "Días de noche",
            "Retenes",
            "Descansos",
            "Permisos",
            "Desc. médicos",
            "Vacaciones",
            "Feriados libres",
            "Dobles turnos",
            "Sin programar"));
    List<List<Object>> hoja = new ArrayList<>();
    hoja.add(cab);
    List<List<Object>> detalle = new ArrayList<>();
    detalle.add(
        List.of(
            "Fecha", "Apellidos y nombres", "Turno", "Tipo", "Sede o zona", "Cubre a", "Motivo"));
    int numero = 0;
    for (Persona p : personas) {
      Cuenta c = new Cuenta();
      List<Object> fila = new ArrayList<>();
      fila.add(++numero);
      fila.add(p.nombre());
      String tipo = "DESCANSERO".equals(p.tipo()) ? "Descansero" : "Titular";
      fila.add(vigentes.contains(p.id()) ? tipo : tipo + " (de baja)");
      fila.add(p.sedeId() == null ? null : nombreSede.get(p.sedeId()));
      fila.add(turno(p.turno()));
      fila.add(zona(p.zonaId()));
      for (int d = 1; d <= n; d++) {
        LocalDate f = mes.atDay(d);
        List<Turno> ts = turnosDe.getOrDefault(p.id() + "|" + f, List.of());
        Libre l = libreDe.get(p.id() + "|" + f);
        fila.add(celda(ts, l, c, nombreSede));
        if (ts.isEmpty() && l == null && "TITULAR".equals(p.tipo()) && p.sedeId() != null) {
          c.sinProgramar++;
        }
        for (Turno t : ts) {
          if (t.cubreA() != null || (t.motivo() != null && !t.motivo().isBlank())) {
            List<Object> x = new ArrayList<>();
            x.add(DIA_MES_ANIO.format(f));
            x.add(p.nombre());
            x.add(turno(t.turno()));
            x.add("RETEN".equals(t.tipo()) ? "Retén" : "Titular");
            x.add(lugar(t, nombreSede));
            x.add(t.cubreA() == null ? null : nombreDe.getOrDefault(t.cubreA(), "#" + t.cubreA()));
            x.add(t.motivo());
            detalle.add(x);
          }
        }
      }
      fila.addAll(
          List.of(
              c.dia,
              c.noche,
              c.retenes,
              c.descansos,
              c.permisos,
              c.medicos,
              c.vacaciones,
              c.feriados,
              c.dobles,
              c.sinProgramar));
      hoja.add(fila);
    }
    List<Integer> anchos = new ArrayList<>(List.of(5, 34, 12, 20, 7, 8));
    for (int d = 1; d <= n; d++) {
      anchos.add(18);
    }
    for (int i = 0; i < 10; i++) {
      anchos.add(10);
    }

    // ---- Hoja 2: cuántos titulares hay programados en cada sede, cada día y turno.
    Map<String, Integer> ocupadas = new HashMap<>();
    for (Turno t : turnos) {
      if ("TITULAR".equals(t.tipo()) && t.sedeId() != null && !t.terminado()) {
        ocupadas.merge(t.sedeId() + "|" + t.fecha() + "|" + t.turno(), 1, Integer::sum);
      }
    }
    List<Object> cabSede = new ArrayList<>(List.of("Código", "Sede", "Zona", "Turno", "Pide"));
    for (int d = 1; d <= n; d++) {
      cabSede.add(cab.get(5 + d));
    }
    List<List<Object>> porSede = new ArrayList<>();
    porSede.add(cabSede);
    for (Sede s : sedes) {
      for (String t : List.of("DIURNO", "NOCTURNO")) {
        List<Object> fila = new ArrayList<>();
        fila.add(s.codigo());
        fila.add(nombreSede.get(s.id()));
        fila.add(zona(s.zonaId()));
        fila.add(turno(t));
        fila.add(s.pide(t));
        for (int d = 1; d <= n; d++) {
          fila.add(ocupadas.getOrDefault(s.id() + "|" + mes.atDay(d) + "|" + t, 0));
        }
        porSede.add(fila);
      }
    }
    List<Integer> anchosSede = new ArrayList<>(List.of(8, 22, 8, 7, 6));
    for (int d = 1; d <= n; d++) {
      anchosSede.add(9);
    }

    // ---- Hoja 3: supervisores (trabaja o descansa cada día).
    Map<String, Boolean> anotado = new HashMap<>();
    for (SupDia d : repo.supervisorDias(desde, hasta)) {
      anotado.put(d.supervisorId() + "|" + d.fecha(), d.trabaja());
    }
    List<Object> cabSup = new ArrayList<>(List.of("Apellidos y nombres", "Turno", "Zonas"));
    for (int d = 1; d <= n; d++) {
      cabSup.add(cab.get(5 + d));
    }
    cabSup.add("Días que trabaja");
    List<List<Object>> supervisores = new ArrayList<>();
    supervisores.add(cabSup);
    for (Sup s : repo.supervisores()) {
      List<Object> fila = new ArrayList<>();
      fila.add(s.nombre());
      fila.add(turno(s.turno()));
      List<String> zonas = new ArrayList<>();
      for (Short z : s.zonas()) {
        zonas.add(zona(z));
      }
      fila.add(String.join(", ", zonas));
      int trabaja = 0;
      for (int d = 1; d <= n; d++) {
        LocalDate f = mes.atDay(d);
        Boolean a = anotado.get(s.id() + "|" + f);
        boolean si = a == null ? !s.descansos().contains((short) f.getDayOfWeek().getValue()) : a;
        fila.add(si ? "T" : "X");
        if (si) {
          trabaja++;
        }
      }
      fila.add(trabaja);
      supervisores.add(fila);
    }
    List<Integer> anchosSup = new ArrayList<>(List.of(34, 7, 24));
    for (int d = 1; d <= n; d++) {
      anchosSup.add(9);
    }
    anchosSup.add(10);

    // ---- Leyenda.
    String generado =
        "Generado el "
            + DIA_Y_HORA.format(reloj.instant().atZone(Turnos.LIMA))
            + " por "
            + quien.nombre()
            + ". Programación de "
            + MESES[mes.getMonthValue() - 1]
            + " de "
            + mes.getYear()
            + ". Contiene datos del personal: guárdalo en un lugar seguro.";
    List<List<Object>> leyenda = new ArrayList<>();
    leyenda.add(List.of("Código", "Significado"));
    leyenda.add(List.of("D · sede", "Turno de día en esa sede"));
    leyenda.add(List.of("N · sede", "Turno de noche en esa sede"));
    leyenda.add(List.of("RD · zona", "Retén de día en esa zona (o en la sede a la que se envió)"));
    leyenda.add(
        List.of("RN · zona", "Retén de noche en esa zona (o en la sede a la que se envió)"));
    leyenda.add(List.of("… + …", "Doble turno: dos turnos el mismo día"));
    leyenda.add(List.of("X", "Descanso"));
    leyenda.add(List.of("P", "Permiso"));
    leyenda.add(List.of("M", "Descanso médico"));
    leyenda.add(List.of("V", "Vacaciones"));
    leyenda.add(List.of("FL", "Feriado libre"));
    leyenda.add(List.of("(vacío)", "Sin programar"));
    leyenda.add(List.of("(fer.)", "Feriado"));
    leyenda.add(
        List.of(
            "Por sede", "Cuántos titulares hay programados; «Pide» es lo que necesita la sede"));
    leyenda.add(List.of("Supervisores", "T: trabaja · X: descansa"));
    leyenda.add(
        List.of("Detalle", "Turnos con un motivo anotado o que cubren el puesto de otra persona"));
    leyenda.add(List.of("", generado));

    byte[] bytes =
        new LibroExcel()
            .hoja("Programación " + mes, hoja, anchos, 1, 2)
            .hoja("Por sede", porSede, anchosSede, 1, 2)
            .hoja("Supervisores", supervisores, anchosSup, 1, 1)
            .hoja("Detalle", detalle, List.of(12, 34, 7, 8, 22, 34, 60), 1, 0)
            .hoja("Leyenda", leyenda, List.of(14, 100), 1, 0)
            .bytes();
    Map<String, String> det = new LinkedHashMap<>();
    det.put("mes", mes.toString());
    det.put("personas", String.valueOf(personas.size()));
    bitacora.deUsuario(quien, "PROGRAMACION_EXPORTADA", det);
    return new Archivo("programacion-" + mes + ".xlsx", bytes);
  }

  /** Lo que va en la celda de un día: los turnos (unidos con «+») o el día libre. */
  private static String celda(List<Turno> ts, Libre l, Cuenta c, Map<Short, String> nombreSede) {
    if (!ts.isEmpty()) {
      List<String> partes = new ArrayList<>();
      Set<String> distintos = new HashSet<>();
      for (Turno t : ts) {
        boolean reten = "RETEN".equals(t.tipo());
        boolean noche = "NOCTURNO".equals(t.turno());
        // Cubrir por horas dos veces en el mismo turno (D273) es un solo día.
        if (distintos.add(t.turno())) {
          if (reten) {
            c.retenes++;
          } else if (noche) {
            c.noche++;
          } else {
            c.dia++;
          }
        }
        partes.add((reten ? "R" : "") + (noche ? "N" : "D") + " · " + lugar(t, nombreSede));
      }
      if (distintos.size() > 1) {
        c.dobles++;
      }
      return String.join(" + ", partes);
    }
    if (l == null) {
      return null;
    }
    return switch (l.tipo()) {
      case "DESCANSO" -> {
        c.descansos++;
        yield "X";
      }
      case "PERMISO" -> {
        c.permisos++;
        yield "P";
      }
      case "DESCANSO_MEDICO" -> {
        c.medicos++;
        yield "M";
      }
      case "VACACIONES" -> {
        c.vacaciones++;
        yield "V";
      }
      case "FERIADO" -> {
        c.feriados++;
        yield "FL";
      }
      default -> l.tipo();
    };
  }

  /** La sede abreviada del turno o, si es un retén sin sede, su zona. */
  private static String lugar(Turno t, Map<Short, String> nombreSede) {
    if (t.sedeId() == null) {
      return zona(t.zonaId());
    }
    String corta = nombreSede.get(t.sedeId());
    if (corta != null) {
      return corta;
    }
    // Sede que ya no está vigente: «S07 · NOMBRE» → nombre abreviado.
    String s = t.sede() == null ? "" : t.sede();
    int i = s.indexOf(" · ");
    return NombreCorto.deSede(i >= 0 ? s.substring(i + 3) : s);
  }

  private static String turno(String t) {
    if (t == null) {
      return null;
    }
    return "NOCTURNO".equals(t) ? "Noche" : "Día";
  }

  private static String zona(short zonaId) {
    return zonaId >= 1 && zonaId <= NOMBRE_ZONA.size() ? NOMBRE_ZONA.get(zonaId - 1) : null;
  }

  static YearMonth mes(String texto, LocalDate hoy) {
    YearMonth actual = YearMonth.from(hoy);
    if (texto == null || texto.isBlank()) {
      return actual;
    }
    YearMonth m;
    try {
      m = YearMonth.parse(texto.strip());
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Elige un mes válido.");
    }
    if (m.isBefore(PRIMER_MES) || m.isAfter(actual.plusMonths(2))) {
      throw ErrorDeNegocio.invalido(
          "La programación se puede descargar desde 2024 hasta dos meses adelante.");
    }
    return m;
  }
}
