package pe.sisol.cecom.ocurrencias;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.acceso.UsuarioActual;
import pe.sisol.cecom.dominio.TextoSeguro;
import pe.sisol.cecom.dominio.Turnos;
import pe.sisol.cecom.emergencia.EmergenciaRepositorio;
import pe.sisol.cecom.ocurrencias.OcurrenciaRepositorio.Fila;
import pe.sisol.cecom.ocurrencias.OcurrenciaRepositorio.Foto;
import pe.sisol.cecom.operacion.OperacionRepositorio;
import pe.sisol.cecom.operacion.ServicioUbicacion;
import pe.sisol.cecom.registro.Bitacora;

/**
 * Ocurrencias con foto (F1.8, D58). El agente reporta algo que pasó, con un texto y hasta 3 fotos.
 * El centro de control las ve y las atiende con una respuesta. Las fotos pueden mostrar a otras
 * personas: solo las abre quien tiene el permiso, cada apertura queda en la bitácora y la imagen se
 * vacía sola al cumplir su tiempo de retención.
 */
@Service
public class ServicioOcurrencias {

  static final String CLAVE_FOTOS = "ocurrencia.fotos_max";
  static final String CLAVE_RETENCION = "ocurrencia.retencion_fotos_dias";
  private static final Duration HISTORIA = Duration.ofDays(7);
  private static final Duration FOTOS_SIN_OCURRENCIA = Duration.ofHours(24);
  private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

  public record Ocurrencia(
      long id,
      String agente,
      String sede,
      String zona,
      String texto,
      String hora,
      int fotos,
      int fotosVigentes,
      boolean atendida,
      String atendidaPor,
      String atendidaHora,
      String respuesta) {}

  public record Lista(
      List<Ocurrencia> ocurrencias, int sinAtender, int retencionDias, boolean puedoAtender) {}

  /** Una foto lista para mostrarse. datos es null si la imagen ya se vació por antigüedad. */
  public record FotoVista(int orden, String datos) {}

  public record Resultado(long id, String mensaje) {}

  private final OcurrenciaRepositorio repo;
  private final EmergenciaRepositorio agentes;
  private final ServicioUbicacion ubicacion;
  private final Bitacora bitacora;
  private final Clock reloj;

  public ServicioOcurrencias(
      OcurrenciaRepositorio repo,
      EmergenciaRepositorio agentes,
      ServicioUbicacion ubicacion,
      Bitacora bitacora,
      Clock reloj) {
    this.repo = repo;
    this.agentes = agentes;
    this.ubicacion = ubicacion;
    this.bitacora = bitacora;
    this.reloj = reloj;
  }

  private static String hora(Instant i) {
    return HORA.format(i.atZone(Turnos.LIMA));
  }

  /**
   * Registra la ocurrencia de un agente. Las fotos se comprueban y se reescriben antes de guardar.
   */
  @Transactional
  public Resultado registrar(
      long agenteId, UUID uuid, String texto, List<byte[]> fotos, Instant horaCelular) {
    Instant ahora = reloj.instant();
    EmergenciaRepositorio.Agente a = agente(agenteId);
    String t = textoValido(texto);
    List<byte[]> recibidas = fotos == null ? List.of() : fotos;
    exigirMaximo(recibidas.size());
    List<Fotos.Imagen> limpias = new ArrayList<>();
    for (int i = 0; i < recibidas.size(); i++) {
      try {
        limpias.add(Fotos.normalizar(recibidas.get(i)));
      } catch (Fotos.FotoInvalida e) {
        throw ErrorDeNegocio.invalido("Foto " + (i + 1) + ": " + e.getMessage());
      } catch (Fotos.Ocupado e) {
        throw new ErrorDeNegocio(
            503, "El servidor está recibiendo muchas fotos. Intenta de nuevo en un momento.");
      }
    }
    return guardar(a, uuid, t, limpias, horaCelular, ahora, false);
  }

  /**
   * La ocurrencia que llega desde la app (F2.4): sus fotos ya se comprobaron y se reescribieron
   * cuando llegaron, una por envío (hallazgo 47).
   */
  @Transactional
  public Resultado registrarDesdeApp(
      long agenteId, UUID uuid, String texto, List<Fotos.Imagen> fotos, Instant horaCelular) {
    Instant ahora = reloj.instant();
    EmergenciaRepositorio.Agente a = agente(agenteId);
    String t = textoValido(texto);
    exigirMaximo(fotos.size());
    return guardar(a, uuid, t, fotos, horaCelular, ahora, true);
  }

  /** Cuántas fotos puede llevar una ocurrencia (configuración). */
  public int fotosMaximas() {
    return repo.configEntero(CLAVE_FOTOS, 3);
  }

  private EmergenciaRepositorio.Agente agente(long agenteId) {
    return agentes
        .agente(agenteId)
        .orElseThrow(() -> ErrorDeNegocio.noExiste("Ese agente no existe."));
  }

  private static String textoValido(String texto) {
    String t = TextoSeguro.limpiar(texto == null ? "" : texto, 1000);
    if (t.codePointCount(0, t.length()) < 5) {
      throw ErrorDeNegocio.invalido("Escribe qué pasó (al menos 5 letras).");
    }
    return t;
  }

  private void exigirMaximo(int cuantas) {
    int maximo = fotosMaximas();
    if (cuantas > maximo) {
      throw ErrorDeNegocio.invalido("Una ocurrencia lleva como máximo " + maximo + " fotos.");
    }
  }

  private Resultado guardar(
      EmergenciaRepositorio.Agente a,
      UUID uuid,
      String t,
      List<Fotos.Imagen> limpias,
      Instant horaCelular,
      Instant ahora,
      boolean desdeApp) {
    Short sedeId =
        ubicacion
            .objetivo(a.id(), ahora)
            .or(() -> ubicacion.doblePorMarcar(a.id(), ahora)) // D273: igual que la emergencia
            .map(OperacionRepositorio.Objetivo::sedeId)
            .orElse(a.sedeId());
    Long id = repo.guardar(uuid, a.id(), sedeId, t, horaCelular, ahora).orElse(null);
    if (id == null) {
      return new Resultado(0, "Esa ocurrencia ya estaba registrada.");
    }
    for (int i = 0; i < limpias.size(); i++) {
      repo.guardarFoto(id, i + 1, limpias.get(i), ahora);
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("ocurrencia", String.valueOf(id));
    d.put("agente", a.nombre());
    d.put("fotos", String.valueOf(limpias.size()));
    if (desdeApp) {
      d.put("origen", "APP");
    }
    bitacora.delSistema(sedeId, "OCURRENCIA_RECIBIDA", d);
    return new Resultado(id, "Ocurrencia enviada al centro de control.");
  }

  /** Las ocurrencias sin atender (todas) y las atendidas en los últimos 7 días. Sin fotos. */
  @Transactional(readOnly = true)
  public Lista lista(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver las ocurrencias.");
    }
    List<Ocurrencia> r = new ArrayList<>();
    int sinAtender = 0;
    for (Fila f : repo.recientes(reloj.instant().minus(HISTORIA))) {
      boolean atendida = f.atendidaEn() != null;
      if (!atendida) {
        sinAtender++;
      }
      r.add(
          new Ocurrencia(
              f.id(),
              f.agente(),
              f.sede(),
              f.zona(),
              f.texto(),
              hora(f.hora()),
              f.fotos(),
              f.fotosVigentes(),
              atendida,
              f.atendidaPor(),
              atendida ? hora(f.atendidaEn()) : null,
              f.respuesta()));
    }
    return new Lista(
        r, sinAtender, repo.configEntero(CLAVE_RETENCION, 90), quien.puede("OCURRENCIA_ATENDER"));
  }

  @Transactional(readOnly = true)
  public int sinAtender(UsuarioActual quien) {
    if (!quien.puede("PULSO_VER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver las ocurrencias.");
    }
    return repo.sinAtender();
  }

  /** Abre las fotos de una ocurrencia. Cada apertura queda en la bitácora, con quién las abrió. */
  @Transactional
  public List<FotoVista> fotos(UsuarioActual quien, long id) {
    return fotos(quien, id, null);
  }

  /** Lados que se aceptan para la copia liviana del muro (D231). */
  static final int LADO_MURO_MINIMO = 200;

  /**
   * Igual, y con lado no nulo devuelve copias más livianas (el muro de Inicio, D231). La apertura
   * queda en la bitácora igual que en la pestaña Ocurrencias, indicando que fue en el muro.
   */
  @Transactional
  public List<FotoVista> fotos(UsuarioActual quien, long id, Integer lado) {
    if (lado != null && (lado < LADO_MURO_MINIMO || lado > Fotos.LADO_MAXIMO_GUARDADO)) {
      throw ErrorDeNegocio.invalido("Tamaño de foto no válido.");
    }
    if (!quien.puede("OCURRENCIA_ATENDER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para ver las fotos.");
    }
    Fila f =
        repo.ocurrencia(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa ocurrencia no existe."));
    List<FotoVista> r = new ArrayList<>();
    for (Foto x : repo.fotos(id)) {
      byte[] jpeg = x.jpeg();
      if (jpeg != null && lado != null) {
        try {
          jpeg = Fotos.reducir(jpeg, lado);
        } catch (Fotos.FotoInvalida | Fotos.Ocupado e) {
          // Si no se pudo achicar (o el servidor está ocupado con otras fotos), va la guardada,
          // que ya se comprobó al llegar.
          jpeg = x.jpeg();
        }
      }
      r.add(
          new FotoVista(
              x.orden(),
              jpeg == null
                  ? null
                  : "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg)));
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("ocurrencia", String.valueOf(id));
    d.put("agente", f.agente());
    d.put("fotos", String.valueOf(r.size()));
    if (lado != null) {
      d.put("donde", "muro de Inicio");
    }
    if (f.sedeId() == null) {
      bitacora.deUsuario(quien, "OCURRENCIA_FOTOS_VISTAS", d);
    } else {
      bitacora.deUsuario(quien, f.sedeId(), "OCURRENCIA_FOTOS_VISTAS", d);
    }
    return r;
  }

  /** Atender es escribir la respuesta del centro de control. La ocurrencia no se borra. */
  @Transactional
  public String atender(UsuarioActual quien, long id, String texto) {
    if (!quien.puede("OCURRENCIA_ATENDER")) {
      throw new ErrorDeNegocio(403, "No tienes permiso para atender ocurrencias.");
    }
    String respuesta = TextoSeguro.limpiar(texto == null ? "" : texto, 500);
    if (respuesta.codePointCount(0, respuesta.length()) < 5) {
      throw ErrorDeNegocio.invalido("Escribe la respuesta o qué se hizo (al menos 5 letras).");
    }
    Fila f =
        repo.ocurrencia(id).orElseThrow(() -> ErrorDeNegocio.noExiste("Esa ocurrencia no existe."));
    if (f.atendidaEn() != null || repo.atender(id, quien.id(), respuesta, reloj.instant()) == 0) {
      throw ErrorDeNegocio.conflicto("Esa ocurrencia ya fue atendida.");
    }
    Map<String, String> d = new LinkedHashMap<>();
    d.put("ocurrencia", String.valueOf(id));
    d.put("agente", f.agente());
    d.put("respuesta", respuesta);
    if (f.sedeId() == null) {
      bitacora.deUsuario(quien, "OCURRENCIA_ATENDIDA", d);
    } else {
      bitacora.deUsuario(quien, f.sedeId(), "OCURRENCIA_ATENDIDA", d);
    }
    return "Ocurrencia atendida. Quedó anotado en la bitácora.";
  }

  /**
   * Vacía la imagen de las fotos que ya cumplieron su tiempo de retención. Lo llama el revisor
   * automático. La ocurrencia y su texto se conservan.
   */
  /**
   * Quita las fotos que llegaron desde la app y nadie juntó en 24 horas (por ejemplo, el agente
   * desinstaló la app antes de enviar su ocurrencia). Lo llama el revisor automático.
   */
  @Transactional
  public int borrarFotosSinOcurrencia(Instant ahora) {
    return repo.borrarSubidasAnterioresA(ahora.minus(FOTOS_SIN_OCURRENCIA));
  }

  @Transactional
  public int vaciarFotosVencidas(Instant ahora) {
    int dias = repo.configEntero(CLAVE_RETENCION, 90);
    int vaciadas = repo.vaciarFotosAnterioresA(ahora.minus(Duration.ofDays(dias)), ahora);
    if (vaciadas > 0) {
      bitacora.delSistema(
          "FOTOS_VACIADAS_POR_RETENCION",
          Map.of("fotos", String.valueOf(vaciadas), "dias", String.valueOf(dias)));
    }
    return vaciadas;
  }
}
