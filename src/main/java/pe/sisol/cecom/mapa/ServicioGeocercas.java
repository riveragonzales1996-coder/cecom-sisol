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
      boolean puedoEditar) {}

  public record Mapa(List<SedeMapa> sedes, boolean puedoEditar, int radioMin, int radioMax) {}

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
    Short z = quien.zonaLimitada();
    return z == null || z.shortValue() == zonaId;
  }

  private static boolean puedeEditar(UsuarioActual quien, GeocercaRepositorio.Sede s) {
    return quien.puede("GEOCERCA_EDITAR") && esDeSuZona(quien, s.zonaId());
  }

  @Transactional(readOnly = true)
  public Mapa mapa(UsuarioActual quien) {
    List<SedeMapa> sedes = new ArrayList<>();
    for (GeocercaRepositorio.Sede s : repo.sedes(quien.zonaLimitada())) {
      sedes.add(vista(quien, s));
    }
    return new Mapa(sedes, quien.puede("GEOCERCA_EDITAR"), RADIO_MIN, RADIO_MAX);
  }

  private static SedeMapa vista(UsuarioActual quien, GeocercaRepositorio.Sede s) {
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
        puedeEditar(quien, s));
  }

  /** La sede, si existe y es de la zona de quien la pide (el supervisor solo ve la suya). */
  private GeocercaRepositorio.Sede cargar(UsuarioActual quien, short sedeId, boolean bloquear) {
    GeocercaRepositorio.Sede s =
        (bloquear ? repo.sedeParaCambiar(sedeId) : repo.sede(sedeId))
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Esa sede no existe."));
    if (!esDeSuZona(quien, s.zonaId())) {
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
    String m = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (m.codePointCount(0, m.length()) < 10) {
      throw ErrorDeNegocio.invalido(
          "Escribe por qué cambias la geocerca (mínimo 10 letras). Por ejemplo: «punto verificado"
              + " en la puerta principal».");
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
}
