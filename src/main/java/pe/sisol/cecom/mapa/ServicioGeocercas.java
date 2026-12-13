package pe.sisol.cecom.mapa;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.Geo;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Geocercas de las sedes (F1.4, D83): ver el punto y el radio en el mapa, moverlos con un motivo
 * escrito y volver a cualquier versión anterior o al punto original. Edita el ADMIN (todas las
 * sedes) y el SUPERVISOR (solo las de su zona). Cada cambio queda en el historial (que nunca se
 * borra) y en la bitácora. La base de datos vuelve a revisar todo (V8).
 */
@Service
public class ServicioGeocercas {

  public static final int RADIO_MIN = 40;
  public static final int RADIO_MAX = 300;

  /** Un pin adicional queda a esta distancia o menos del punto principal de su sede (D91). */
  public static final int PIN_DISTANCIA_MAX_M = 500;

  /** Pines adicionales que admite una sede. */
  public static final int PINES_MAX = 5;

  /** Un pin adicional de la sede (otra puerta, otro acceso). */
  public record PinVista(
      long id,
      String nombre,
      double latitud,
      double longitud,
      int radioM,
      double distanciaAlPrincipalM,
      String creadoPor,
      String creadoHora) {}

  /** Una sede en el mapa. */
  public record SedeMapa(
      short id,
      String codigo,
      String nombre,
      String zona,
      double latitud,
      double longitud,
      int radioM,
      double latitudOriginal,
      double longitudOriginal,
      int radioOriginal,
      boolean enOriginal,
      boolean verificadoEnCampo,
      int version,
      boolean puedoEditar,
      List<PinVista> pines,
      boolean conAgentesProgramados,
      int turnosFuturos) {}

  public record Mapa(
      List<SedeMapa> sedes,
      boolean puedoEditar,
      int radioMin,
      int radioMax,
      boolean puedoGestionarSedes,
      List<GeocercaRepositorio.SedeDeBaja> deBaja,
      int pinDistanciaMaxM,
      int pinesMax) {}

  /** Un cambio del historial tal como se muestra. */
  public record CambioVista(
      long id,
      String tipo,
      String hora,
      String usuario,
      double latitudAntes,
      double longitudAntes,
      int radioAntes,
      double latitudNueva,
      double longitudNueva,
      int radioNuevo,
      double movidoM,
      String motivo,
      Long restauraA,
      boolean esActual) {}

  private final GeocercaRepositorio repo;
  private final Bitacora bitacora;

  public ServicioGeocercas(GeocercaRepositorio repo, Bitacora bitacora) {
    this.repo = repo;
    this.bitacora = bitacora;
  }

  // ------------------------------------------------------------------ ver

  static boolean esDeSuZona(UsuarioActual quien, short zonaId) {
    return quien.esDeSuZona(zonaId);
  }

  private static boolean puedeEditar(UsuarioActual quien, GeocercaRepositorio.Sede s) {
    return quien.puede("GEOCERCA_EDITAR") && esDeSuZona(quien, s.zonaId());
  }

  @Transactional(readOnly = true)
  public Mapa mapa(UsuarioActual quien) {
    Map<Short, List<GeocercaRepositorio.Pin>> pines = new java.util.HashMap<>();
    for (GeocercaRepositorio.Pin p : repo.pines(null)) {
      pines.computeIfAbsent(p.sedeId(), k -> new ArrayList<>()).add(p);
    }
    boolean gestiona = quien.puede("SEDES_GESTIONAR");
    // Para avisar ANTES de intentar una baja: si la sede tiene un turno en curso (no se puede) y
    // cuántos turnos futuros saldrían de la programación.
    java.util.Set<Short> ocupadas = gestiona ? repo.sedesConPuestosVigentes() : java.util.Set.of();
    Map<Short, Integer> futuros = gestiona ? repo.turnosFuturosPorSede() : Map.of();
    List<SedeMapa> sedes = new ArrayList<>();
    for (GeocercaRepositorio.Sede s : repo.sedes(null)) {
      sedes.add(
          vista(
              quien,
              s,
              pines.getOrDefault(s.id(), List.of()),
              ocupadas.contains(s.id()),
              futuros.getOrDefault(s.id(), 0)));
    }
    return new Mapa(
        sedes,
        quien.puede("GEOCERCA_EDITAR"),
        RADIO_MIN,
        RADIO_MAX,
        gestiona,
        gestiona ? repo.sedesDeBaja() : List.of(),
        PIN_DISTANCIA_MAX_M,
        PINES_MAX);
  }

  private static double metrosEntre(
      BigDecimal lat1, BigDecimal lon1, BigDecimal lat2, BigDecimal lon2) {
    return Math.round(
            Geo.distanciaMetros(
                    lat1.doubleValue(), lon1.doubleValue(), lat2.doubleValue(), lon2.doubleValue())
                * 10)
        / 10.0;
  }

  private static SedeMapa vista(
      UsuarioActual quien,
      GeocercaRepositorio.Sede s,
      List<GeocercaRepositorio.Pin> pines,
      boolean conAgentesProgramados,
      int turnosFuturos) {
    List<PinVista> vistas = new ArrayList<>();
    for (GeocercaRepositorio.Pin p : pines) {
      vistas.add(
          new PinVista(
              p.id(),
              p.nombre(),
              p.latitud().doubleValue(),
              p.longitud().doubleValue(),
              p.radioM(),
              metrosEntre(s.latitud(), s.longitud(), p.latitud(), p.longitud()),
              p.creadoPor(),
              p.creadoHora()));
    }
    boolean enOriginal =
        s.latitud().compareTo(s.latitudOriginal()) == 0
            && s.longitud().compareTo(s.longitudOriginal()) == 0
            && s.radioM() == s.radioOriginal();
    return new SedeMapa(
        s.id(),
        s.codigo(),
        s.nombre(),
        s.zona(),
        s.latitud().doubleValue(),
        s.longitud().doubleValue(),
        s.radioM(),
        s.latitudOriginal().doubleValue(),
        s.longitudOriginal().doubleValue(),
        s.radioOriginal(),
        enOriginal,
        s.verificadoEnCampo(),
        s.version(),
        puedeEditar(quien, s),
        vistas,
        conAgentesProgramados,
        turnosFuturos);
  }

  /**
   * La sede, si existe. Para MIRAR (historial) vale cualquier sede (D134); para CAMBIARLA, además
   * tiene que ser de la zona de quien lo pide.
   */
  private GeocercaRepositorio.Sede cargar(UsuarioActual quien, short sedeId, boolean bloquear) {
    GeocercaRepositorio.Sede s =
        (bloquear ? repo.sedeParaCambiar(sedeId) : repo.sede(sedeId))
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Esa sede no existe."));
    if (bloquear && !esDeSuZona(quien, s.zonaId())) {
      throw new ErrorDeNegocio(403, "Esa sede no es de tu zona.");
    }
    return s;
  }

  @Transactional(readOnly = true)
  public List<CambioVista> historial(UsuarioActual quien, short sedeId) {
    GeocercaRepositorio.Sede s = cargar(quien, sedeId, false);
    List<CambioVista> lista = new ArrayList<>();
    for (GeocercaRepositorio.Cambio c : repo.historial(s.id(), 50)) {
      double movido =
          Math.round(
                  Geo.distanciaMetros(
                          c.latitudAntes().doubleValue(),
                          c.longitudAntes().doubleValue(),
                          c.latitudNueva().doubleValue(),
                          c.longitudNueva().doubleValue())
                      * 10)
              / 10.0;
      boolean actual =
          c.latitudNueva().compareTo(s.latitud()) == 0
              && c.longitudNueva().compareTo(s.longitud()) == 0
              && c.radioNuevo() == s.radioM();
      lista.add(
          new CambioVista(
              c.id(),
              c.tipo(),
              c.hora(),
              c.usuario(),
              c.latitudAntes().doubleValue(),
              c.longitudAntes().doubleValue(),
              c.radioAntes(),
              c.latitudNueva().doubleValue(),
              c.longitudNueva().doubleValue(),
              c.radioNuevo(),
              movido,
              c.motivo(),
              c.restauraA(),
              actual));
    }
    return lista;
  }

  // ------------------------------------------------------------------ cambiar

  /** Coordenada con 6 decimales (unos 11 cm), como la guarda la base. */
  static BigDecimal coordenada(Double valor, String nombre) {
    if (valor == null || !Double.isFinite(valor)) {
      throw ErrorDeNegocio.invalido("Falta la " + nombre + " del punto, o no es un número.");
    }
    return BigDecimal.valueOf(valor).setScale(6, RoundingMode.HALF_UP);
  }

  static int radio(Integer valor) {
    if (valor == null || valor < RADIO_MIN || valor > RADIO_MAX) {
      throw ErrorDeNegocio.invalido(
          "El radio debe ser un número entero entre " + RADIO_MIN + " y " + RADIO_MAX + " metros.");
    }
    return valor;
  }

  static String motivo(String texto) {
    return motivo(
        texto,
        "Escribe por qué cambias la geocerca (mínimo 10 letras). Por ejemplo: «punto verificado"
            + " en la puerta principal».");
  }

  static String motivo(String texto, String queFalta) {
    String m = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (m.codePointCount(0, m.length()) < 10) {
      throw ErrorDeNegocio.invalido(queFalta);
    }
    return m;
  }

  private static String metros(double m) {
    return String.format(Locale.ROOT, "%.1f m", m);
  }

  private static String punto(BigDecimal lat, BigDecimal lon) {
    return lat.toPlainString() + ", " + lon.toPlainString();
  }

  @Transactional
  public String editar(
      UsuarioActual quien,
      short sedeId,
      Double latitud,
      Double longitud,
      Integer radioM,
      String texto,
      Integer version) {
    BigDecimal lat = coordenada(latitud, "latitud");
    BigDecimal lon = coordenada(longitud, "longitud");
    int r = radio(radioM);
    String m = motivo(texto);
    return aplicar(quien, sedeId, lat, lon, r, m, version, "EDICION", null);
  }

  @Transactional
  public String restaurar(
      UsuarioActual quien,
      short sedeId,
      Long historialId,
      boolean original,
      String texto,
      Integer version) {
    String m = motivo(texto);
    GeocercaRepositorio.Sede s = cargar(quien, sedeId, false);
    if (original) {
      return aplicar(
          quien,
          sedeId,
          s.latitudOriginal(),
          s.longitudOriginal(),
          s.radioOriginal(),
          m,
          version,
          "RESTAURAR_ORIGINAL",
          null);
    }
    if (historialId == null) {
      throw ErrorDeNegocio.invalido("Elige la versión del historial a la que quieres volver.");
    }
    GeocercaRepositorio.Cambio c =
        repo.cambio(historialId, s.id())
            .orElseThrow(
                () -> ErrorDeNegocio.noExiste("Esa versión no existe en el historial de la sede."));
    return aplicar(
        quien,
        sedeId,
        c.latitudNueva(),
        c.longitudNueva(),
        c.radioNuevo(),
        m,
        version,
        "RESTAURACION",
        c.id());
  }

  private String aplicar(
      UsuarioActual quien,
      short sedeId,
      BigDecimal lat,
      BigDecimal lon,
      int r,
      String motivo,
      Integer version,
      String tipo,
      Long restauraA) {
    if (!quien.puede("GEOCERCA_EDITAR")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para cambiar geocercas.");
    }
    if (version == null) {
      throw ErrorDeNegocio.invalido("Falta la versión de la sede. Actualiza la pantalla.");
    }
    if (!Geo.dentroDeLima(lat.doubleValue(), lon.doubleValue())) {
      throw ErrorDeNegocio.invalido(
          "El punto debe quedar en Lima Metropolitana. Revisa la latitud y la longitud (en Lima la"
              + " latitud va de -12.60 a -11.55 y la longitud de -77.25 a -76.55).");
    }
    GeocercaRepositorio.Sede s = cargar(quien, sedeId, true);
    if (s.version() != version) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona cambió esta geocerca mientras la editabas. Actualiza el mapa y vuelve a"
              + " intentarlo.");
    }
    if (s.latitud().compareTo(lat) == 0 && s.longitud().compareTo(lon) == 0 && s.radioM() == r) {
      throw ErrorDeNegocio.invalido("No hay cambios: el punto y el radio son los que ya tiene.");
    }
    for (GeocercaRepositorio.Pin p : repo.pinesDeSede(s.id())) {
      if (metrosEntre(lat, lon, p.latitud(), p.longitud()) > PIN_DISTANCIA_MAX_M) {
        throw ErrorDeNegocio.conflicto(
            "El pin adicional «"
                + p.nombre()
                + "» quedaría a más de "
                + PIN_DISTANCIA_MAX_M
                + " m del punto principal. Elimina ese pin antes de mover el punto.");
      }
    }
    repo.registrar(s, lat, lon, r, tipo, quien.id(), motivo, restauraA);
    if (repo.cambiarGeocerca(s.id(), lat, lon, r, version) != 1) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona cambió esta geocerca un instante antes. Actualiza el mapa.");
    }
    double movido =
        Math.round(
                Geo.distanciaMetros(
                        s.latitud().doubleValue(),
                        s.longitud().doubleValue(),
                        lat.doubleValue(),
                        lon.doubleValue())
                    * 10)
            / 10.0;
    Map<String, String> d = new java.util.LinkedHashMap<>();
    d.put("sede", s.codigo() + " · " + s.nombre());
    d.put(
        "tipo",
        switch (tipo) {
          case "RESTAURACION" -> "Vuelta a una versión anterior";
          case "RESTAURAR_ORIGINAL" -> "Vuelta al punto original";
          default -> "Edición";
        });
    d.put("punto_antes", punto(s.latitud(), s.longitud()));
    d.put("punto_nuevo", punto(lat, lon));
    d.put("movido", metros(movido));
    d.put("radio", s.radioM() + " m → " + r + " m");
    d.put("motivo", motivo);
    bitacora.deUsuario(quien, s.id(), "GEOCERCA_CAMBIADA", d);
    return "Geocerca de "
        + s.codigo()
        + " · "
        + s.nombre()
        + " guardada: radio "
        + r
        + " m"
        + (movido > 0 ? ", punto movido " + metros(movido) : ", mismo punto")
        + ". Quedó en el historial y en la bitácora.";
  }

  // ------------------------------------------------------------------ pines adicionales (D91)

  static String nombre(String texto, int max, String queEs) {
    String n = TextoSeguro.limpiar(texto == null ? "" : texto, max);
    if (n.codePointCount(0, n.length()) < 2) {
      throw ErrorDeNegocio.invalido("Escribe el nombre " + queEs + " (mínimo 2 letras).");
    }
    return n;
  }

  @Transactional
  public String agregarPin(
      UsuarioActual quien,
      short sedeId,
      String nombrePin,
      Double latitud,
      Double longitud,
      Integer radioM,
      String texto) {
    String n = nombre(nombrePin, 60, "del pin, por ejemplo «Puerta de emergencia»");
    BigDecimal lat = coordenada(latitud, "latitud");
    BigDecimal lon = coordenada(longitud, "longitud");
    int r = radio(radioM);
    String m =
        motivo(
            texto,
            "Escribe por qué agregas el pin (mínimo 10 letras). Por ejemplo: «el turno noche"
                + " ingresa por la puerta lateral».");
    if (!quien.puede("GEOCERCA_EDITAR")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para cambiar geocercas.");
    }
    GeocercaRepositorio.Sede s = cargar(quien, sedeId, true);
    List<GeocercaRepositorio.Pin> actuales = repo.pinesDeSede(s.id());
    if (actuales.size() >= PINES_MAX) {
      throw ErrorDeNegocio.conflicto(
          "Esta sede ya tiene " + PINES_MAX + " pines adicionales, que es el máximo.");
    }
    if (actuales.stream().anyMatch(p -> p.nombre().equalsIgnoreCase(n))) {
      throw ErrorDeNegocio.conflicto("Esta sede ya tiene un pin con ese nombre.");
    }
    double distancia = metrosEntre(s.latitud(), s.longitud(), lat, lon);
    if (distancia > PIN_DISTANCIA_MAX_M) {
      throw ErrorDeNegocio.invalido(
          "El pin queda a "
              + metros(distancia)
              + " del punto principal. Un pin adicional es otra puerta de la MISMA sede: debe"
              + " quedar a "
              + PIN_DISTANCIA_MAX_M
              + " m o menos. Si es otro local, crea una sede nueva.");
    }
    long id = repo.agregarPin(s.id(), n, lat, lon, r, m, quien.id());
    Map<String, String> d = new java.util.LinkedHashMap<>();
    d.put("sede", s.codigo() + " · " + s.nombre());
    d.put("pin", n);
    d.put("numero", String.valueOf(id));
    d.put("punto", punto(lat, lon));
    d.put("radio", r + " m");
    d.put("a_del_principal", metros(distancia));
    d.put("motivo", m);
    bitacora.deUsuario(quien, s.id(), "GEOCERCA_PIN_AGREGADO", d);
    return "Pin «"
        + n
        + "» agregado a "
        + s.codigo()
        + " · "
        + s.nombre()
        + ": radio "
        + r
        + " m, a "
        + metros(distancia)
        + " del punto principal. Quedó en la bitácora.";
  }

  @Transactional
  public String eliminarPin(UsuarioActual quien, short sedeId, long pinId, String texto) {
    String m = motivo(texto, "Escribe por qué eliminas el pin (mínimo 10 letras).");
    if (!quien.puede("GEOCERCA_EDITAR")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para cambiar geocercas.");
    }
    GeocercaRepositorio.Sede s = cargar(quien, sedeId, true);
    GeocercaRepositorio.Pin p =
        repo.pinesDeSede(s.id()).stream()
            .filter(x -> x.id() == pinId)
            .findFirst()
            .orElseThrow(
                () ->
                    ErrorDeNegocio.noExiste("Ese pin no existe en esta sede o ya fue eliminado."));
    if (repo.eliminarPin(p.id(), s.id(), quien.id(), m) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona eliminó ese pin un instante antes.");
    }
    Map<String, String> d = new java.util.LinkedHashMap<>();
    d.put("sede", s.codigo() + " · " + s.nombre());
    d.put("pin", p.nombre());
    d.put("numero", String.valueOf(p.id()));
    d.put("punto", punto(p.latitud(), p.longitud()));
    d.put("radio", p.radioM() + " m");
    d.put("motivo", m);
    bitacora.deUsuario(quien, s.id(), "GEOCERCA_PIN_ELIMINADO", d);
    return "Pin «"
        + p.nombre()
        + "» eliminado de "
        + s.codigo()
        + " · "
        + s.nombre()
        + ". Quedó en la bitácora.";
  }

  // ------------------------------------------------------------------ alta y baja de sedes (D90)

  private static void exigirGestion(UsuarioActual quien) {
    if (!quien.puede("SEDES_GESTIONAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador crea sedes o las da de baja.");
    }
  }

  /** Forma del código de una zona (NORTE, SUR, ESTE, CENTRO): solo letras mayúsculas. */
  private static final java.util.regex.Pattern CODIGO_DE_ZONA =
      java.util.regex.Pattern.compile("^[A-Z]{2,12}$");

  /** Los datos de una sede nueva, ya revisados y limpios. */
  public record SedeLimpia(
      String nombre,
      short zonaId,
      String direccion,
      BigDecimal latitud,
      BigDecimal longitud,
      int radioM) {}

  private SedeLimpia limpiarSede(
      String nombreSede,
      String zona,
      String direccion,
      Double latitud,
      Double longitud,
      Integer radioM) {
    String n = nombre(nombreSede, 80, "de la sede").toUpperCase(java.util.Locale.ROOT);
    // El código de la zona se comprueba ANTES de consultarlo en la base (auditoría del 13/12,
    // hallazgo 146): un texto con caracteres extraños llegaba hasta la base, que lo rechazaba.
    short zonaId =
        (zona != null && CODIGO_DE_ZONA.matcher(zona).matches()
                ? repo.zonaId(zona)
                : java.util.Optional.<Short>empty())
            .orElseThrow(
                () -> ErrorDeNegocio.invalido("Elige la zona: Norte, Sur, Este o Centro."));
    String dir = TextoSeguro.limpiar(direccion == null ? "" : direccion, 200);
    BigDecimal lat = coordenada(latitud, "latitud");
    BigDecimal lon = coordenada(longitud, "longitud");
    int r = radio(radioM);
    if (!Geo.dentroDeLima(lat.doubleValue(), lon.doubleValue())) {
      throw ErrorDeNegocio.invalido(
          "El punto debe quedar en Lima Metropolitana. Pulsa en el mapa donde está la sede.");
    }
    return new SedeLimpia(n, zonaId, dir, lat, lon, r);
  }

  /**
   * Revisa los datos de una sede nueva SIN guardarla (importar desde Excel, D138). Devuelve null si
   * están bien, o el motivo por el que no se aceptarían. No mira si el nombre ya existe.
   */
  @Transactional(readOnly = true)
  public String revisarSede(
      String nombreSede,
      String zona,
      String direccion,
      Double latitud,
      Double longitud,
      Integer radioM) {
    try {
      limpiarSede(nombreSede, zona, direccion, latitud, longitud, radioM);
      return null;
    } catch (ErrorDeNegocio e) {
      return e.getMessage();
    }
  }

  @Transactional
  public String crearSede(
      UsuarioActual quien,
      String nombreSede,
      String zona,
      String direccion,
      Double latitud,
      Double longitud,
      Integer radioM) {
    exigirGestion(quien);
    SedeLimpia s = limpiarSede(nombreSede, zona, direccion, latitud, longitud, radioM);
    if (repo.nombreEnUso(s.nombre())) {
      throw ErrorDeNegocio.conflicto("Ya existe una sede vigente con ese nombre.");
    }
    String n = s.nombre();
    String dir = s.direccion();
    BigDecimal lat = s.latitud();
    BigDecimal lon = s.longitud();
    int r = s.radioM();
    String codigo = repo.siguienteCodigo();
    short id =
        repo.crearSede(codigo, n, s.zonaId(), dir.isEmpty() ? null : dir, lat, lon, r, quien.id());
    Map<String, String> d = new java.util.LinkedHashMap<>();
    d.put("sede", codigo + " · " + n);
    d.put("zona", zona);
    d.put("punto", punto(lat, lon));
    d.put("radio", r + " m");
    if (!dir.isEmpty()) {
      d.put("direccion", dir);
    }
    bitacora.deUsuario(quien, id, "SEDE_CREADA", d);
    return "Sede "
        + codigo
        + " · "
        + n
        + " creada con una geocerca de "
        + r
        + " m. Sus agentes por turno se definen en la programación.";
  }

  @Transactional
  public String darDeBaja(UsuarioActual quien, short sedeId, String texto) {
    exigirGestion(quien);
    String m = motivo(texto, "Escribe por qué das de baja la sede (mínimo 10 letras).");
    GeocercaRepositorio.Sede s =
        repo.sedeCualquiera(sedeId)
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Esa sede no existe."));
    if (!repo.estaActiva(s.id())) {
      throw ErrorDeNegocio.conflicto("Esa sede ya está dada de baja.");
    }
    if (repo.tienePuestosVigentes(s.id())) {
      throw ErrorDeNegocio.conflicto(
          "No se puede dar de baja "
              + s.codigo()
              + " · "
              + s.nombre()
              + ": tiene agentes programados en un turno en curso o por empezar. Espera a que"
              + " termine ese turno.");
    }
    // Los turnos que aún no empiezan salen de la programación (quedan como historia).
    int quitados =
        quien.puede("ASIGNACIONES_EDITAR") ? repo.quitarTurnosFuturos(s.id(), quien.id()) : 0;
    if (repo.darDeBaja(s.id(), quien.id(), m) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona cambió esta sede un instante antes.");
    }
    Map<String, String> d = new java.util.LinkedHashMap<>();
    d.put("sede", s.codigo() + " · " + s.nombre());
    d.put("motivo", m);
    if (quitados > 0) {
      d.put("turnos_quitados", String.valueOf(quitados));
    }
    bitacora.deUsuario(quien, s.id(), "SEDE_BAJA", d);
    return "Sede "
        + s.codigo()
        + " · "
        + s.nombre()
        + " dada de baja. Ya no aparece en el mapa ni en el tablero; su historia se conserva y se"
        + " puede reactivar."
        + (quitados == 1 ? " Se quitó de la programación su turno futuro." : "")
        + (quitados > 1
            ? " Se quitaron de la programación sus " + quitados + " turnos futuros."
            : "");
  }

  @Transactional
  public String reactivar(UsuarioActual quien, short sedeId, String texto) {
    exigirGestion(quien);
    String m = motivo(texto, "Escribe por qué reactivas la sede (mínimo 10 letras).");
    GeocercaRepositorio.Sede s =
        repo.sedeCualquiera(sedeId)
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Esa sede no existe."));
    if (repo.estaActiva(s.id())) {
      throw ErrorDeNegocio.conflicto("Esa sede no está dada de baja.");
    }
    if (repo.nombreEnUso(s.nombre())) {
      throw ErrorDeNegocio.conflicto(
          "Ya hay otra sede vigente con el nombre " + s.nombre() + ": no se pueden tener dos.");
    }
    if (repo.reactivar(s.id()) != 1) {
      throw ErrorDeNegocio.conflicto("Otra persona cambió esta sede un instante antes.");
    }
    Map<String, String> d = new java.util.LinkedHashMap<>();
    d.put("sede", s.codigo() + " · " + s.nombre());
    d.put("motivo", m);
    bitacora.deUsuario(quien, s.id(), "SEDE_REACTIVADA", d);
    return "Sede " + s.codigo() + " · " + s.nombre() + " reactivada.";
  }
}
