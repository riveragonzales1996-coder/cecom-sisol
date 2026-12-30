package pe.sisol.cecom.configuracion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Pantalla de configuración (F1.8): los valores con los que trabaja el sistema, en un solo lugar.
 * Solo el administrador los cambia, uno por uno, escribiendo el motivo; cada cambio queda en la
 * bitácora. Desde aquí solo se cambian los valores que no dependen de otro: los que van en pareja
 * (minutos de los reportes, tiempos de la asistencia) se cambian en su propia pantalla, que
 * comprueba que tengan sentido juntos. La base vuelve a comprobar los límites de cada valor.
 */
@Service
public class ServicioConfiguracion {

  /** El único valor de texto que se cambia aquí: el teléfono de la central (D208). */
  static final String CLAVE_TELEFONO = "app.telefono_central";

  /** Un teléfono: dígitos y espacios, con «+» al inicio si se quiere; de 6 a 20 caracteres. */
  private static final Pattern TELEFONO = Pattern.compile("\\+?[0-9][0-9 ]{4,18}[0-9]");

  /** Dónde se cambia un valor que no se edita en esta pantalla (o por qué no se cambia). */
  private static final Map<String, String> EN_OTRA_PANTALLA = new LinkedHashMap<>();

  /** Los valores que sí se editan aquí, con su grupo. */
  private static final Map<String, String> EDITABLES = new LinkedHashMap<>();

  static {
    String relevos = "Relevos y solicitudes";
    EDITABLES.put("relevo.lectura_max_edad_min", relevos);
    EDITABLES.put("autorizacion.urgente_min", relevos);
    EDITABLES.put("cambio_sede.otra_zona", relevos);
    String gps = "Ubicación del celular";
    EDITABLES.put("gps.intervalo_envio_seg", gps);
    EDITABLES.put("gps.precision_max_m", gps);
    EDITABLES.put("gps.sin_senal_min", gps);
    EDITABLES.put("gps.sin_ubicacion_alerta_min", gps);
    EDITABLES.put("gps.lecturas_fuera_alerta", gps);
    EDITABLES.put("gps.fuera_ventana_min", gps);
    EDITABLES.put("gps.factor_transito", gps);
    EDITABLES.put("gps.lectura_tardia_min", gps);
    EDITABLES.put("gps.hora_futura_max_min", gps);
    EDITABLES.put("gps.velocidad_max_kmh", gps);
    String reportes = "Reportes y ocurrencias";
    EDITABLES.put("pulso.lectura_max_edad_min", reportes);
    EDITABLES.put("ocurrencia.fotos_max", reportes);
    EDITABLES.put("ocurrencia.retencion_fotos_dias", reportes);
    String ingreso = "Seguridad del ingreso";
    EDITABLES.put("seguridad.intentos_bloqueo", ingreso);
    EDITABLES.put("seguridad.bloqueo_min", ingreso);
    EDITABLES.put("seguridad.clave_temporal_min", ingreso);
    String app = "App del agente";
    EDITABLES.put("app.codigo_vigencia_min", app);
    EDITABLES.put("app.sesion_inactividad_dias", app);
    EDITABLES.put(CLAVE_TELEFONO, app);

    String enReportes = "Se cambia en «Reportes y alertas» → «Cambiar los minutos…».";
    EN_OTRA_PANTALLA.put("reporte.intervalo_dia_min", enReportes);
    EN_OTRA_PANTALLA.put("reporte.intervalo_noche_min", enReportes);
    EN_OTRA_PANTALLA.put("pulso.tolerancia_min", enReportes);
    EN_OTRA_PANTALLA.put(
        "reporte.activo", "Se activa o desactiva en «Reportes y alertas» (1: activados; 0: no).");
    String enAsistencia = "Se cambia en «Reportes y alertas» → «Cambiar los tiempos…».";
    EN_OTRA_PANTALLA.put("asistencia.confirmar_antes_min", enAsistencia);
    EN_OTRA_PANTALLA.put("asistencia.alerta_antes_min", enAsistencia);
    String enProgramacion = "Se cambia en «Programación» → «Supervisores».";
    EN_OTRA_PANTALLA.put("servicios.supervisores_dia", enProgramacion);
    EN_OTRA_PANTALLA.put("servicios.supervisores_noche", enProgramacion);
    String fijo = "Fijo por ahora: cambiarlo necesita una actualización del sistema.";
    String enHorario = "Se cambia abajo, en «Horario de los turnos» (vale desde mañana, D219).";
    EN_OTRA_PANTALLA.put("turno.diurno.inicio", enHorario);
    EN_OTRA_PANTALLA.put("turno.nocturno.inicio", enHorario);
    EN_OTRA_PANTALLA.put("geocerca.radio_defecto_m", fijo);
    EN_OTRA_PANTALLA.put(
        "seguridad.inactividad_min",
        "La consola no se cierra sola (D215): solo con «Salir». Bloquea la PC al alejarte.");
    EN_OTRA_PANTALLA.put(
        "datos.retencion_ubicacion_dias",
        "Fijo en 90 días (Ley 29733 y texto de consentimiento). Una vez por hora el sistema borra"
            + " solo las ubicaciones que ya los cumplieron; la base no deja bajar de 90.");
  }

  public record Valor(
      String clave,
      String descripcion,
      String valor,
      String tipo,
      String minimo,
      String maximo,
      int version,
      boolean editable,
      String nota) {}

  public record Grupo(String nombre, List<Valor> valores) {}

  public record Permiso(String codigo, String descripcion, List<String> roles) {}

  /**
   * @param version la versión instalada en este servidor (D284), o null si no se sabe
   */
  public record Pantalla(
      VersionInstalada.Version version,
      List<Grupo> grupos,
      List<Valor> otros,
      List<String> roles,
      List<Permiso> permisos) {}

  public record Cambio(String clave, String valor, String motivo, Integer version) {}

  private record Fila(
      String clave,
      String valor,
      String tipo,
      BigDecimal minimo,
      BigDecimal maximo,
      String descripcion,
      int version) {}

  private final JdbcClient jdbc;
  private final Bitacora bitacora;
  private final VersionInstalada version;

  public ServicioConfiguracion(JdbcClient jdbc, Bitacora bitacora, VersionInstalada version) {
    this.jdbc = jdbc;
    this.bitacora = bitacora;
    this.version = version;
  }

  private static void exigir(UsuarioActual quien) {
    if (!quien.puede("CONFIG_EDITAR")) {
      throw new ErrorDeNegocio(403, "Solo el administrador ve y cambia la configuración.");
    }
  }

  private List<Fila> filas() {
    return jdbc.sql(
            """
            SELECT clave, valor, tipo, minimo, maximo, descripcion, version
              FROM configuracion ORDER BY clave
            """)
        .query(
            (rs, n) ->
                new Fila(
                    rs.getString("clave"),
                    rs.getString("valor"),
                    rs.getString("tipo"),
                    rs.getBigDecimal("minimo"),
                    rs.getBigDecimal("maximo"),
                    rs.getString("descripcion"),
                    rs.getInt("version")))
        .list();
  }

  /** El valor numérico ya comprobado (dentro de sus límites), como se guarda. */
  private static String numeroValido(Fila f, String valor) {
    String texto = valor == null ? "" : valor.trim().replace(',', '.');
    boolean entero = "ENTERO".equals(f.tipo());
    if (!texto.matches(entero ? "\\d{1,6}" : "\\d{1,6}(\\.\\d{1,2})?")) {
      throw ErrorDeNegocio.invalido(
          entero
              ? "El valor debe ser un número entero, sin letras."
              : "El valor debe ser un número (puede llevar hasta dos decimales).");
    }
    BigDecimal n = new BigDecimal(texto);
    if ((f.minimo() != null && n.compareTo(f.minimo()) < 0)
        || (f.maximo() != null && n.compareTo(f.maximo()) > 0)) {
      throw ErrorDeNegocio.invalido(
          "El valor debe estar entre " + numero(f.minimo()) + " y " + numero(f.maximo()) + ".");
    }
    return entero ? String.valueOf(n.intValueExact()) : n.stripTrailingZeros().toPlainString();
  }

  /** El teléfono de la central, sin espacios repetidos; vacío para quitar el botón (D208). */
  private static String telefono(String valor) {
    String t = valor == null ? "" : valor.trim().replaceAll("\\s+", " ");
    if (!t.isEmpty() && !TELEFONO.matcher(t).matches()) {
      throw ErrorDeNegocio.invalido(
          "Escribe solo el número, con o sin +51 (por ejemplo: 01 234 5678 o 987 654 321). Para"
              + " quitar el botón, deja el campo vacío.");
    }
    return t;
  }

  private static String mostrar(String valor) {
    return valor == null || valor.isEmpty() ? "(vacío)" : valor;
  }

  private static String numero(BigDecimal n) {
    return n == null ? null : n.stripTrailingZeros().toPlainString();
  }

  private static Valor vista(Fila f, boolean editable, String nota) {
    return new Valor(
        f.clave(),
        f.descripcion(),
        f.valor(),
        f.tipo(),
        numero(f.minimo()),
        numero(f.maximo()),
        f.version(),
        editable,
        nota);
  }

  @Transactional(readOnly = true)
  public Pantalla pantalla(UsuarioActual quien) {
    exigir(quien);
    Map<String, Fila> porClave = new LinkedHashMap<>();
    for (Fila f : filas()) {
      porClave.put(f.clave(), f);
    }
    Map<String, Grupo> grupos = new LinkedHashMap<>();
    for (Map.Entry<String, String> e : EDITABLES.entrySet()) {
      Fila f = porClave.remove(e.getKey());
      if (f != null) {
        grupos
            .computeIfAbsent(e.getValue(), k -> new Grupo(k, new ArrayList<>()))
            .valores()
            .add(vista(f, true, null));
      }
    }
    List<Valor> otros = new ArrayList<>();
    for (Fila f : porClave.values()) {
      otros.add(
          vista(
              f,
              false,
              EN_OTRA_PANTALLA.getOrDefault(f.clave(), "No se cambia desde esta pantalla.")));
    }
    List<String> roles = jdbc.sql("SELECT codigo FROM rol ORDER BY id").query(String.class).list();
    List<Permiso> permisos =
        jdbc.sql(
                """
                SELECT p.codigo, p.descripcion,
                       coalesce(string_agg(r.codigo, ',' ORDER BY r.id), '') AS roles
                  FROM permiso p
                  LEFT JOIN rol_permiso rp ON rp.permiso_id = p.id
                  LEFT JOIN rol r ON r.id = rp.rol_id
                 GROUP BY p.id, p.codigo, p.descripcion
                 ORDER BY p.id
                """)
            .query(
                (rs, n) -> {
                  String texto = rs.getString("roles");
                  return new Permiso(
                      rs.getString("codigo"),
                      rs.getString("descripcion"),
                      texto.isEmpty() ? List.of() : List.of(texto.split(",")));
                })
            .list();
    return new Pantalla(version.ver(), new ArrayList<>(grupos.values()), otros, roles, permisos);
  }

  /** Cambia UN valor, con el motivo escrito. Queda en la bitácora con el valor de antes. */
  @Transactional
  public String cambiar(UsuarioActual quien, Cambio c) {
    exigir(quien);
    String clave = c.clave() == null ? "" : c.clave().trim();
    Fila f =
        filas().stream()
            .filter(x -> x.clave().equals(clave))
            .findFirst()
            .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese valor de configuración no existe."));
    if (!EDITABLES.containsKey(clave)) {
      throw ErrorDeNegocio.invalido(
          EN_OTRA_PANTALLA.getOrDefault(clave, "Ese valor no se cambia desde esta pantalla."));
    }
    String motivo = TextoSeguro.limpiar(c.motivo() == null ? "" : c.motivo(), 300);
    if (motivo.codePointCount(0, motivo.length()) < 10) {
      throw ErrorDeNegocio.invalido("Escribe el motivo del cambio (al menos 10 letras).");
    }
    String nuevo = "TEXTO".equals(f.tipo()) ? telefono(c.valor()) : numeroValido(f, c.valor());
    if (nuevo.equals(f.valor())) {
      throw ErrorDeNegocio.invalido("Ese es el valor que ya está guardado.");
    }
    int cambiadas =
        jdbc.sql(
                """
                UPDATE configuracion SET valor = :v, actualizado_por = :u, actualizado_en = now(),
                       version = version + 1
                 WHERE clave = :c AND version = :ver
                """)
            .param("v", nuevo)
            .param("u", quien.id())
            .param("c", clave)
            .param("ver", c.version() == null ? -1 : c.version())
            .update();
    if (cambiadas == 0) {
      throw ErrorDeNegocio.conflicto(
          "Otra persona cambió ese valor mientras lo mirabas. Actualiza la pantalla.");
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("valor", f.descripcion());
    d.put("cambio", mostrar(f.valor()) + " > " + mostrar(nuevo));
    d.put("motivo", motivo);
    bitacora.deUsuario(quien, "CONFIGURACION_CAMBIADA", d);
    return "Guardado: «"
        + f.descripcion()
        + "» pasó de "
        + mostrar(f.valor())
        + " a "
        + mostrar(nuevo)
        + ". Vale desde ahora.";
  }
}
