package pe.sisol.cecom.personal;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.personal.PersonalRepositorio.Agente;
import pe.sisol.cecom.personal.PersonalRepositorio.Dotacion;
import pe.sisol.cecom.personal.PersonalRepositorio.Feriado;
import pe.sisol.cecom.personal.PersonalRepositorio.SedeCorta;
import pe.sisol.cecom.personal.PersonalRepositorio.Supervisor;
import pe.sisol.cecom.programacion.ProgramacionRepositorio.Persona;
import pe.sisol.cecom.programacion.ServicioProgramacion;
import pe.sisol.cecom.programacion.ServicioProgramacion.Ajuste;
import pe.sisol.cecom.programacion.ServicioProgramacion.AjusteHecho;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Personal y datos de la programación (F1.5, primera parte): agentes (titulares y descanseros),
 * agentes que pide cada sede por turno, lista de supervisores y feriados. Solo el ADMIN los ve y
 * los cambia (permiso PERSONAL_GESTIONAR). Nada se borra: se da de baja o se quita, y cada cambio
 * queda en la bitácora. La base de datos vuelve a revisar todo (V10).
 *
 * <p>Datos personales (Ley 29733): el DNI y el celular solo los ve quien administra el personal. En
 * la bitácora, que también leen operadores y supervisores, el DNI aparece solo por sus tres últimos
 * dígitos y el celular nunca.
 */
@Service
public class ServicioPersonal {

  /** Tope de agentes que una sede puede pedir en un turno. */
  public static final int DOTACION_MAX = 50;

  private static final ZoneId LIMA = ZoneId.of("America/Lima");
  private static final Pattern DNI = Pattern.compile("[0-9]{8}");
  private static final Pattern CARNET = Pattern.compile("[0-9]{9,12}");

  /** Documento del agente (D252): DNI o CE, carnet de extranjería. */
  public static final String DOC_DNI = "DNI";

  public static final String DOC_CARNET = "CE";
  private static final Pattern CELULAR = Pattern.compile("9[0-9]{8}");
  private static final Pattern NOMBRE = Pattern.compile("\\p{L}[\\p{L} .'\\-]*");
  private static final List<String> ZONAS = List.of("NORTE", "SUR", "ESTE", "CENTRO");
  private static final List<String> NOMBRE_ZONA = List.of("Norte", "Sur", "Este", "Centro");
  private static final List<String> DIAS =
      List.of("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo");
  private static final DateTimeFormatter DIA_MES_ANIO = DateTimeFormatter.ofPattern("dd/MM/yyyy");
  private static final String OTRA_PERSONA =
      "Otra persona cambió este registro un instante antes. Actualiza la pantalla y repite el"
          + " cambio.";

  /** Datos de un agente tal como llegan de la pantalla. */
  public record AgenteDatos(
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String tipo,
      Short sedeId,
      String turno,
      String zona,
      Boolean conArma,
      List<Integer> descansos,
      Integer version,
      String documento) {}

  /** Datos de un supervisor tal como llegan de la pantalla. */
  public record SupervisorDatos(
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String turno,
      List<String> zonas,
      List<Integer> descansos,
      Integer version) {}

  /** Un supervisor tal como se muestra (las zonas, por su código). */
  public record SupervisorVista(
      long id,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String turno,
      List<String> zonas,
      List<Short> descansos,
      boolean activo,
      String bajaHora,
      String bajaMotivo,
      int version) {}

  /** Todo lo que muestra la pantalla «Programación» en esta primera parte. */
  public record Panel(
      List<Agente> agentes,
      List<Dotacion> sedes,
      List<SupervisorVista> supervisores,
      List<Feriado> feriados,
      int dotacionMax) {}

  private record AgenteLimpio(
      String documento,
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String tipo,
      Short sedeId,
      String sede,
      String turno,
      short zonaId,
      String zona,
      boolean conArma,
      List<Short> descansos) {}

  private record SupervisorLimpio(
      String dni,
      String nombres,
      String apellidos,
      String celular,
      String turno,
      List<Short> zonas,
      List<Short> descansos) {}

  private final PersonalRepositorio repo;
  private final Bitacora bitacora;
  private final ServicioProgramacion programacion;

  public ServicioPersonal(
      PersonalRepositorio repo, Bitacora bitacora, ServicioProgramacion programacion) {
    this.repo = repo;
    this.bitacora = bitacora;
    this.programacion = programacion;
  }

  @Transactional(readOnly = true)
  public Panel panel(UsuarioActual quien) {
    exigir(quien);
    List<SupervisorVista> sup = new ArrayList<>();
    for (Supervisor s : repo.supervisores()) {
      sup.add(vista(s));
    }
    LocalDate desde = LocalDate.now(LIMA).withDayOfYear(1);
    return new Panel(repo.agentes(), repo.dotaciones(), sup, repo.feriados(desde), DOTACION_MAX);
  }

  // ------------------------------------------------------------------ agentes

  @Transactional
  public String crearAgente(UsuarioActual quien, AgenteDatos d) {
    exigir(quien);
    AgenteLimpio a = limpiar(d);
    repo.agentePorDni(a.dni())
        .ifPresent(
            x -> {
              throw ErrorDeNegocio.conflicto(
                  x.activo()
                      ? "Ya hay un agente con ese "
                          + nombreDoc(a.documento())
                          + ": "
                          + persona(x.apellidos(), x.nombres())
                          + "."
                      : "Ese "
                          + nombreDoc(a.documento())
                          + " es de "
                          + persona(x.apellidos(), x.nombres())
                          + ", que está de baja. Búscalo en «Ver los de baja» y reactívalo.");
            });
    repo.crearAgente(
        a.documento(),
        a.dni(),
        a.nombres(),
        a.apellidos(),
        a.celular(),
        a.tipo(),
        a.sedeId(),
        a.turno(),
        a.zonaId(),
        a.conArma(),
        a.descansos(),
        quien.id());
    Map<String, String> det = new LinkedHashMap<>();
    det.put("agente", persona(a.apellidos(), a.nombres()));
    det.put(claveDoc(a.documento()), dniCorto(a.dni()));
    det.put("tipo", tipo(a.tipo()));
    det.put("puesto", puesto(a.sede(), a.turno(), a.zona()));
    bitacora.deUsuario(quien, a.sedeId(), "AGENTE_CREADO", det);
    return persona(a.apellidos(), a.nombres())
        + " quedó registrado como "
        + tipo(a.tipo()).toLowerCase(java.util.Locale.ROOT)
        + " ("
        + puesto(a.sede(), a.turno(), a.zona())
        + ").";
  }

  /**
   * Para la importación desde Excel: revisa los datos como si fueran un alta, sin guardar nada.
   * Devuelve null si están bien, o el motivo por el que no se aceptarían.
   */
  @Transactional(readOnly = true)
  public String revisar(AgenteDatos d) {
    try {
      limpiar(d);
      return null;
    } catch (ErrorDeNegocio e) {
      return e.getMessage();
    }
  }

  /**
   * Antes de guardar (D277): qué días ya programados cambiarían con esta sede, este turno, este
   * tipo o estos descansos. No guarda nada.
   */
  @Transactional(readOnly = true)
  public Ajuste revisarProgramacion(UsuarioActual quien, long id, AgenteDatos d) {
    exigir(quien);
    Agente antes = vigente(id);
    return programacion.revisarAjuste(quien, comoPersona(antes), comoPersona(id, limpiar(d)));
  }

  private Agente vigente(long id) {
    Agente a = repo.agente(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe."));
    if (!a.activo()) {
      throw ErrorDeNegocio.conflicto(
          "Ese agente está de baja. Reactívalo primero para cambiar sus datos.");
    }
    return a;
  }

  /** Lo que necesita la programación de una persona: sin documento ni celular. */
  private static Persona comoPersona(Agente a) {
    return new Persona(
        a.id(),
        persona(a.apellidos(), a.nombres()),
        a.tipo(),
        a.sedeId(),
        a.turno(),
        a.zonaId(),
        a.zona(),
        a.descansos());
  }

  private static Persona comoPersona(long id, AgenteLimpio a) {
    return new Persona(
        id,
        persona(a.apellidos(), a.nombres()),
        a.tipo(),
        a.sedeId(),
        a.turno(),
        a.zonaId(),
        a.zona(),
        a.descansos());
  }

  /**
   * Guarda los datos de un agente.
   *
   * @param huella la de los cambios de su programación que se aceptaron (D277); null deja la semana
   *     como está, y el mensaje lo dice
   */
  @Transactional
  public String editarAgente(UsuarioActual quien, long id, AgenteDatos d, String huella) {
    exigir(quien);
    int version = version(d.version());
    Agente antes = vigente(id);
    AgenteLimpio a = limpiar(d);
    if (!a.dni().equals(antes.dni())) {
      repo.agentePorDni(a.dni())
          .ifPresent(
              x -> {
                throw ErrorDeNegocio.conflicto(
                    "Ese "
                        + nombreDoc(a.documento())
                        + " ya es de otro agente: "
                        + persona(x.apellidos(), x.nombres())
                        + ".");
              });
    }
    Map<String, String> det = new LinkedHashMap<>();
    det.put("agente", persona(antes.apellidos(), antes.nombres()));
    String nombreAntes = persona(antes.apellidos(), antes.nombres());
    String nombreAhora = persona(a.apellidos(), a.nombres());
    cambio(det, "nombre", nombreAntes, nombreAhora);
    cambio(det, "documento", nombreDoc(antes.documento()), nombreDoc(a.documento()));
    if (!a.dni().equals(antes.dni())) {
      det.put(claveDoc(a.documento()), "cambiado (ahora " + dniCorto(a.dni()) + ")");
    }
    if (!Objects.equals(a.celular(), antes.celular())) {
      det.put("celular", a.celular() == null ? "quitado" : "cambiado");
    }
    cambio(det, "tipo", tipo(antes.tipo()), tipo(a.tipo()));
    cambio(
        det,
        "puesto",
        puesto(antes.sede(), antes.turno(), antes.zona()),
        puesto(a.sede(), a.turno(), a.zona()));
    cambio(det, "arma", arma(antes.conArma()), arma(a.conArma()));
    cambio(det, "descansa", dias(antes.descansos()), dias(a.descansos()));
    if (det.size() == 1) {
      throw ErrorDeNegocio.invalido("No cambiaste ningún dato de " + nombreAntes + ".");
    }
    if (repo.editarAgente(
            id,
            version,
            a.documento(),
            a.dni(),
            a.nombres(),
            a.apellidos(),
            a.celular(),
            a.tipo(),
            a.sedeId(),
            a.turno(),
            a.zonaId(),
            a.conArma(),
            a.descansos())
        != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    AjusteHecho semana =
        programacion.ajustar(quien, comoPersona(antes), comoPersona(id, a), huella);
    if (semana.cambiados() > 0) {
      det.put("dias_reprogramados", String.valueOf(semana.cambiados()));
    }
    bitacora.deUsuario(quien, a.sedeId(), "AGENTE_EDITADO", det);
    return "Datos de " + nombreAhora + " guardados." + textoSemana(semana);
  }

  private static String textoSemana(AjusteHecho s) {
    if (s.cambiados() > 0) {
      return s.cambiados() == 1
          ? " Se cambió 1 día de su programación."
          : " Se cambiaron " + s.cambiados() + " días de su programación.";
    }
    if (s.sinTocar() > 0) {
      return s.sinTocar() == 1
          ? " Ojo: 1 día de su programación sigue como estaba."
          : " Ojo: " + s.sinTocar() + " días de su programación siguen como estaban.";
    }
    return "";
  }

  @Transactional
  public String darDeBajaAgente(UsuarioActual quien, long id, String texto) {
    exigir(quien);
    String m = motivo(texto, "Escribe por qué das de baja al agente (mínimo 10 letras).");
    Agente a = repo.agente(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe."));
    String nombre = persona(a.apellidos(), a.nombres());
    if (!a.activo()) {
      throw ErrorDeNegocio.conflicto(nombre + " ya está de baja.");
    }
    // Sus turnos que aún no empiezan salen de la programación (quedan como puestos libres).
    int quitados =
        quien.puede("ASIGNACIONES_EDITAR") ? repo.quitarProgramacionFutura(id, quien.id()) : 0;
    if (repo.agenteConTurnos(id)) {
      throw ErrorDeNegocio.conflicto(
          "No se puede dar de baja a "
              + nombre
              + ": tiene un turno en curso o por empezar. Espera a que termine (o resuélvelo en"
              + " «Sedes y relevos») y vuelve a intentarlo.");
    }
    if (repo.darDeBajaAgente(id, quien.id(), m) != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    Map<String, String> det = new LinkedHashMap<>();
    det.put("agente", nombre);
    det.put(claveDoc(a.documento()), dniCorto(a.dni()));
    det.put("motivo", m);
    if (quitados > 0) {
      det.put("turnos_quitados", String.valueOf(quitados));
    }
    bitacora.deUsuario(quien, a.sedeId(), "AGENTE_BAJA", det);
    return nombre
        + " quedó de baja. Sus registros se conservan y se le puede reactivar."
        + (quitados == 1
            ? " Se quitó de la programación su turno futuro: ese puesto queda libre."
            : "")
        + (quitados > 1
            ? " Se quitaron de la programación sus "
                + quitados
                + " turnos futuros: esos puestos quedan libres."
            : "");
  }

  @Transactional
  public String reactivarAgente(UsuarioActual quien, long id) {
    exigir(quien);
    Agente a = repo.agente(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe."));
    String nombre = persona(a.apellidos(), a.nombres());
    if (a.activo()) {
      throw ErrorDeNegocio.conflicto(nombre + " ya está vigente.");
    }
    boolean conservar = a.sedeId() == null || repo.sedeVigente(a.sedeId()).isPresent();
    if (repo.reactivarAgente(id, conservar) != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    Map<String, String> det = new LinkedHashMap<>();
    det.put("agente", nombre);
    det.put(claveDoc(a.documento()), dniCorto(a.dni()));
    bitacora.deUsuario(quien, conservar ? a.sedeId() : null, "AGENTE_REACTIVADO", det);
    return nombre
        + " está vigente otra vez."
        + (conservar ? "" : " Su sede anterior ya no existe: asígnale una sede y un turno.");
  }

  // ------------------------------------------------------------------ agentes por sede y turno

  @Transactional
  public String cambiarDotacion(
      UsuarioActual quien, short sedeId, Integer diurno, Integer nocturno, Integer versionSede) {
    exigir(quien);
    int version = version(versionSede);
    int dia = cantidad(diurno, "de día");
    int noche = cantidad(nocturno, "de noche");
    Dotacion s =
        repo.dotacion(sedeId)
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Esa sede no existe o está dada de baja."));
    if (s.diurno() == dia && s.nocturno() == noche) {
      throw ErrorDeNegocio.invalido("La sede ya tiene esas cantidades.");
    }
    // «Con arma» es solo un dato informativo: se conserva hasta donde alcanza el nuevo total.
    int diaCon = Math.min(s.diurnoConArma(), dia);
    int nocheCon = Math.min(s.nocturnoConArma(), noche);
    if (repo.cambiarDotacion(sedeId, version, diaCon, dia - diaCon, nocheCon, noche - nocheCon)
        != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    Map<String, String> det = new LinkedHashMap<>();
    det.put("sede", s.codigo() + " · " + s.nombre());
    det.put("de_dia", s.diurno() + " → " + dia);
    det.put("de_noche", s.nocturno() + " → " + noche);
    bitacora.deUsuario(quien, sedeId, "DOTACION_CAMBIADA", det);
    return s.codigo()
        + " · "
        + s.nombre()
        + " ahora pide "
        + agentes(dia)
        + " de día y "
        + agentes(noche)
        + " de noche.";
  }

  // ------------------------------------------------------------------ supervisores

  @Transactional
  public String crearSupervisor(UsuarioActual quien, SupervisorDatos d) {
    exigir(quien);
    SupervisorLimpio s = limpiar(d);
    if (repo.dniDeSupervisorEnUso(s.dni(), -1)) {
      throw ErrorDeNegocio.conflicto("Ya hay un supervisor vigente con ese DNI.");
    }
    repo.crearSupervisor(
        s.dni(),
        s.nombres(),
        s.apellidos(),
        s.celular(),
        s.turno(),
        s.zonas(),
        s.descansos(),
        quien.id());
    Map<String, String> det = new LinkedHashMap<>();
    det.put("supervisor", persona(s.apellidos(), s.nombres()));
    det.put("dni", dniCorto(s.dni()));
    det.put("turno", turno(s.turno()));
    det.put("zonas", zonas(s.zonas()));
    det.put("descansa", dias(s.descansos()));
    bitacora.deUsuario(quien, "SUPERVISOR_CREADO", det);
    return persona(s.apellidos(), s.nombres())
        + " quedó en la lista de supervisores: turno "
        + turno(s.turno()).toLowerCase(java.util.Locale.ROOT)
        + ", "
        + zonas(s.zonas())
        + ".";
  }

  @Transactional
  public String editarSupervisor(UsuarioActual quien, long id, SupervisorDatos d) {
    exigir(quien);
    int version = version(d.version());
    Supervisor antes =
        repo.supervisor(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese supervisor no existe."));
    if (!antes.activo()) {
      throw ErrorDeNegocio.conflicto("Ese supervisor está de baja. Regístralo de nuevo.");
    }
    SupervisorLimpio s = limpiar(d);
    if (!s.dni().equals(antes.dni()) && repo.dniDeSupervisorEnUso(s.dni(), id)) {
      throw ErrorDeNegocio.conflicto("Ese DNI ya es de otro supervisor vigente.");
    }
    String nombreAntes = persona(antes.apellidos(), antes.nombres());
    String nombreAhora = persona(s.apellidos(), s.nombres());
    Map<String, String> det = new LinkedHashMap<>();
    det.put("supervisor", nombreAntes);
    cambio(det, "nombre", nombreAntes, nombreAhora);
    if (!s.dni().equals(antes.dni())) {
      det.put("dni", "cambiado (ahora " + dniCorto(s.dni()) + ")");
    }
    if (!Objects.equals(s.celular(), antes.celular())) {
      det.put("celular", s.celular() == null ? "quitado" : "cambiado");
    }
    cambio(det, "turno", turno(antes.turno()), turno(s.turno()));
    cambio(det, "zonas", zonas(antes.zonas()), zonas(s.zonas()));
    cambio(det, "descansa", dias(antes.descansos()), dias(s.descansos()));
    if (det.size() == 1) {
      throw ErrorDeNegocio.invalido("No cambiaste ningún dato de " + nombreAntes + ".");
    }
    if (repo.editarSupervisor(
            id,
            version,
            s.dni(),
            s.nombres(),
            s.apellidos(),
            s.celular(),
            s.turno(),
            s.zonas(),
            s.descansos())
        != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    bitacora.deUsuario(quien, "SUPERVISOR_EDITADO", det);
    return "Datos de " + nombreAhora + " guardados.";
  }

  @Transactional
  public String darDeBajaSupervisor(UsuarioActual quien, long id, String texto) {
    exigir(quien);
    String m =
        motivo(texto, "Escribe por qué quitas al supervisor de la lista (mínimo 10 letras).");
    Supervisor s =
        repo.supervisor(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese supervisor no existe."));
    String nombre = persona(s.apellidos(), s.nombres());
    if (!s.activo()) {
      throw ErrorDeNegocio.conflicto(nombre + " ya está de baja.");
    }
    if (repo.darDeBajaSupervisor(id, quien.id(), m) != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    Map<String, String> det = new LinkedHashMap<>();
    det.put("supervisor", nombre);
    det.put("dni", dniCorto(s.dni()));
    det.put("motivo", m);
    bitacora.deUsuario(quien, "SUPERVISOR_BAJA", det);
    return nombre + " salió de la lista de supervisores. Su registro se conserva.";
  }

  // ------------------------------------------------------------------ feriados

  @Transactional
  public String crearFeriado(UsuarioActual quien, String fechaTexto, String nombreTexto) {
    exigir(quien);
    LocalDate fecha = fecha(fechaTexto);
    String nombre = nombreFeriado(nombreTexto);
    if (repo.esFeriado(fecha)) {
      throw ErrorDeNegocio.conflicto("El " + DIA_MES_ANIO.format(fecha) + " ya es feriado.");
    }
    repo.crearFeriado(fecha, nombre, quien.id());
    Map<String, String> det = new LinkedHashMap<>();
    det.put("fecha", DIA_MES_ANIO.format(fecha));
    det.put("nombre", nombre);
    bitacora.deUsuario(quien, "FERIADO_AGREGADO", det);
    return "Feriado agregado: " + DIA_MES_ANIO.format(fecha) + " · " + nombre + ".";
  }

  @Transactional
  public String renombrarFeriado(
      UsuarioActual quien, long id, String nombreTexto, Integer versionFeriado) {
    exigir(quien);
    int version = version(versionFeriado);
    String nombre = nombreFeriado(nombreTexto);
    Feriado f =
        repo.feriado(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese feriado ya no existe."));
    if (f.nombre().equals(nombre)) {
      throw ErrorDeNegocio.invalido("El feriado ya tiene ese nombre.");
    }
    if (repo.renombrarFeriado(id, version, nombre, quien.id()) != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    Map<String, String> det = new LinkedHashMap<>();
    det.put("fecha", DIA_MES_ANIO.format(LocalDate.parse(f.fecha())));
    det.put("nombre", f.nombre() + " → " + nombre);
    bitacora.deUsuario(quien, "FERIADO_EDITADO", det);
    return "Nombre del feriado guardado.";
  }

  @Transactional
  public String quitarFeriado(UsuarioActual quien, long id, Integer versionFeriado) {
    exigir(quien);
    int version = version(versionFeriado);
    Feriado f =
        repo.feriado(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Ese feriado ya no existe."));
    if (repo.quitarFeriado(id, version, quien.id()) != 1) {
      throw ErrorDeNegocio.conflicto(OTRA_PERSONA);
    }
    String dia = DIA_MES_ANIO.format(LocalDate.parse(f.fecha()));
    Map<String, String> det = new LinkedHashMap<>();
    det.put("fecha", dia);
    det.put("nombre", f.nombre());
    bitacora.deUsuario(quien, "FERIADO_QUITADO", det);
    return "El " + dia + " (" + f.nombre() + ") ya no cuenta como feriado.";
  }

  // ------------------------------------------------------------------ validaciones

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("PERSONAL_GESTIONAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador ve y cambia los datos del personal.");
    }
  }

  private AgenteLimpio limpiar(AgenteDatos d) {
    String documento = documento(d.documento());
    String dni = numero(documento, d.dni());
    String nombres = nombre(d.nombres(), "Escribe los nombres");
    String apellidos = nombre(d.apellidos(), "Escribe los apellidos");
    String celular = celular(d.celular());
    boolean conArma = Boolean.TRUE.equals(d.conArma());
    List<Short> descansos = descansos(d.descansos());
    if ("TITULAR".equals(d.tipo())) {
      if (d.sedeId() == null) {
        throw ErrorDeNegocio.invalido("Elige la sede habitual del titular.");
      }
      SedeCorta s =
          repo.sedeVigente(d.sedeId())
              .orElseThrow(
                  () -> ErrorDeNegocio.invalido("Esa sede no existe o está dada de baja."));
      String turno = turnoValido(d.turno(), "Elige el turno habitual del titular: día o noche.");
      return new AgenteLimpio(
          documento,
          dni,
          nombres,
          apellidos,
          celular,
          "TITULAR",
          s.id(),
          s.codigo() + " · " + s.nombre(),
          turno,
          s.zonaId(),
          s.zona(),
          conArma,
          descansos);
    }
    if ("DESCANSERO".equals(d.tipo())) {
      String zona = d.zona() == null ? "" : d.zona();
      short zonaId =
          repo.zonaId(zona)
              .orElseThrow(
                  () ->
                      ErrorDeNegocio.invalido(
                          "Elige la zona del descansero: Norte, Sur, Este o Centro."));
      return new AgenteLimpio(
          documento,
          dni,
          nombres,
          apellidos,
          celular,
          "DESCANSERO",
          null,
          null,
          null,
          zonaId,
          zona,
          conArma,
          descansos);
    }
    throw ErrorDeNegocio.invalido("Elige si el agente es titular o descansero.");
  }

  private SupervisorLimpio limpiar(SupervisorDatos d) {
    String dni = dni(d.dni());
    String nombres = nombre(d.nombres(), "Escribe los nombres");
    String apellidos = nombre(d.apellidos(), "Escribe los apellidos");
    String celular = celular(d.celular());
    String turno = turnoValido(d.turno(), "Elige el turno del supervisor: día o noche.");
    TreeSet<Short> zonas = new TreeSet<>();
    for (String z : d.zonas() == null ? List.<String>of() : d.zonas()) {
      int i = ZONAS.indexOf(z);
      if (i < 0) {
        throw ErrorDeNegocio.invalido("Una de las zonas elegidas no existe.");
      }
      zonas.add((short) (i + 1));
    }
    if (zonas.isEmpty()) {
      throw ErrorDeNegocio.invalido("Marca al menos una zona a cargo del supervisor.");
    }
    return new SupervisorLimpio(
        dni, nombres, apellidos, celular, turno, List.copyOf(zonas), descansos(d.descansos()));
  }

  /** Días de descanso habituales: de 1 (lunes) a 7 (domingo), sin repetir y nunca los siete. */
  private static List<Short> descansos(List<Integer> dias) {
    TreeSet<Short> descansos = new TreeSet<>();
    for (Integer dia : dias == null ? List.<Integer>of() : dias) {
      if (dia == null || dia < 1 || dia > 7) {
        throw ErrorDeNegocio.invalido("Uno de los días de descanso no existe.");
      }
      descansos.add(dia.shortValue());
    }
    if (descansos.size() > 6) {
      throw ErrorDeNegocio.invalido("Nadie puede descansar los siete días de la semana.");
    }
    return List.copyOf(descansos);
  }

  private static SupervisorVista vista(Supervisor s) {
    List<String> zonas = new ArrayList<>();
    for (Short z : s.zonas()) {
      zonas.add(ZONAS.get(z - 1));
    }
    return new SupervisorVista(
        s.id(),
        s.dni(),
        s.nombres(),
        s.apellidos(),
        s.celular(),
        s.turno(),
        zonas,
        s.descansos(),
        s.activo(),
        s.bajaHora(),
        s.bajaMotivo(),
        s.version());
  }

  static String dni(String texto) {
    String d = texto == null ? "" : texto.strip();
    if (!DNI.matcher(d).matches()) {
      throw ErrorDeNegocio.invalido("El DNI tiene 8 números, sin espacios ni letras.");
    }
    return d;
  }

  /** Qué documento tiene el agente (D252). Si no se dice, es DNI. */
  static String documento(String texto) {
    String d = texto == null ? "" : texto.strip().toUpperCase(java.util.Locale.ROOT);
    if (d.isEmpty() || DOC_DNI.equals(d)) {
      return DOC_DNI;
    }
    if (DOC_CARNET.equals(d)) {
      return DOC_CARNET;
    }
    throw ErrorDeNegocio.invalido("Elige el documento del agente: DNI o carnet de extranjería.");
  }

  /** El número del documento del agente, según sea DNI o carnet de extranjería (D252). */
  static String numero(String documento, String texto) {
    if (DOC_DNI.equals(documento)) {
      return dni(texto);
    }
    String d = texto == null ? "" : texto.strip();
    if (!CARNET.matcher(d).matches()) {
      throw ErrorDeNegocio.invalido(
          "El carnet de extranjería tiene de 9 a 12 números, sin espacios ni letras.");
    }
    return d;
  }

  static String nombreDoc(String documento) {
    return DOC_CARNET.equals(documento) ? "carnet de extranjería" : "DNI";
  }

  /** Con qué nombre va el documento en la bitácora (siempre por sus tres últimos números). */
  private static String claveDoc(String documento) {
    return DOC_CARNET.equals(documento) ? "carnet_de_extranjeria" : "dni";
  }

  /** Nombres y apellidos: letras (con tildes y ñ), espacios, punto, apóstrofo y guion. */
  static String nombre(String texto, String queFalta) {
    String n = TextoSeguro.limpiar(texto == null ? "" : texto, 80).replaceAll("\\s+", " ");
    if (n.codePointCount(0, n.length()) < 2) {
      throw ErrorDeNegocio.invalido(queFalta + " (mínimo 2 letras).");
    }
    if (!NOMBRE.matcher(n).matches()) {
      throw ErrorDeNegocio.invalido(
          queFalta + " solo con letras, espacios, punto, apóstrofo o guion.");
    }
    return n;
  }

  /** Celular del Perú: 9 números y empieza con 9. Es opcional. */
  static String celular(String texto) {
    String c = texto == null ? "" : texto.replaceAll("[\\s-]", "");
    if (c.isEmpty()) {
      return null;
    }
    if (!CELULAR.matcher(c).matches()) {
      throw ErrorDeNegocio.invalido(
          "El celular tiene 9 números y empieza con 9. Si no lo sabes, déjalo vacío.");
    }
    return c;
  }

  private static String turnoValido(String turno, String queFalta) {
    if (!"DIURNO".equals(turno) && !"NOCTURNO".equals(turno)) {
      throw ErrorDeNegocio.invalido(queFalta);
    }
    return turno;
  }

  private static int version(Integer version) {
    if (version == null) {
      throw ErrorDeNegocio.invalido("Actualiza la pantalla y repite el cambio.");
    }
    return version;
  }

  private static int cantidad(Integer n, String cuando) {
    if (n == null || n < 0 || n > DOTACION_MAX) {
      throw ErrorDeNegocio.invalido(
          "Los agentes " + cuando + " van de 0 a " + DOTACION_MAX + " por sede.");
    }
    return n;
  }

  private static String motivo(String texto, String queFalta) {
    String m = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (m.codePointCount(0, m.length()) < 10) {
      throw ErrorDeNegocio.invalido(queFalta);
    }
    return m;
  }

  private static LocalDate fecha(String texto) {
    LocalDate f;
    try {
      f = LocalDate.parse(texto == null ? "" : texto.strip());
    } catch (DateTimeParseException e) {
      throw ErrorDeNegocio.invalido("Elige la fecha del feriado.");
    }
    if (f.getYear() < 2020 || f.getYear() > 2100) {
      throw ErrorDeNegocio.invalido("La fecha del feriado debe estar entre 2020 y 2100.");
    }
    return f;
  }

  private static String nombreFeriado(String texto) {
    String n = TextoSeguro.limpiar(texto == null ? "" : texto, 80).replaceAll("\\s+", " ");
    if (n.codePointCount(0, n.length()) < 3) {
      throw ErrorDeNegocio.invalido("Escribe el nombre del feriado (mínimo 3 letras).");
    }
    return n;
  }

  // ------------------------------------------------------------------ textos para la bitácora

  private static void cambio(Map<String, String> det, String que, String antes, String ahora) {
    if (!antes.equals(ahora)) {
      det.put(que, antes + " → " + ahora);
    }
  }

  static String persona(String apellidos, String nombres) {
    return apellidos + ", " + nombres;
  }

  /** En la bitácora el DNI nunca va completo. */
  static String dniCorto(String dni) {
    return "termina en " + dni.substring(dni.length() - 3);
  }

  private static String tipo(String tipo) {
    return "DESCANSERO".equals(tipo) ? "Descansero" : "Titular";
  }

  private static String turno(String turno) {
    return "NOCTURNO".equals(turno) ? "Noche" : "Día";
  }

  private static String arma(boolean conArma) {
    return conArma ? "con arma" : "sin arma";
  }

  private static String puesto(String sede, String turno, String zona) {
    String z = "zona " + NOMBRE_ZONA.get(Math.max(0, ZONAS.indexOf(zona)));
    return sede == null ? "sin sede fija, " + z : sede + ", turno " + turno(turno) + ", " + z;
  }

  private static String zonas(List<Short> zonas) {
    List<String> r = new ArrayList<>();
    for (Short z : zonas) {
      r.add(NOMBRE_ZONA.get(z - 1));
    }
    return (r.size() == 1 ? "zona " : "zonas ") + String.join(", ", r);
  }

  private static String dias(List<Short> dias) {
    if (dias.isEmpty()) {
      return "sin día fijo";
    }
    List<String> r = new ArrayList<>();
    for (Short d : dias) {
      r.add(DIAS.get(d - 1));
    }
    return String.join(", ", r);
  }

  private static String agentes(int n) {
    return n == 1 ? "1 agente" : n + " agentes";
  }
}
