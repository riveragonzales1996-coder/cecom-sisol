package pe.sisol.cecom.app;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.sisol.cecom.acceso.ErrorDeNegocio;
import pe.sisol.cecom.ocurrencias.Fotos;
import pe.sisol.cecom.ocurrencias.OcurrenciaRepositorio;
import pe.sisol.cecom.ocurrencias.ServicioOcurrencias;

/**
 * La ocurrencia desde la app (F2.4): un texto y hasta 3 fotos de la cámara (D58, D156). Cada foto
 * llega en un envío aparte (hallazgo 47): el servidor la comprueba y la reescribe al llegar (sin
 * los datos ocultos de la cámara) y la guarda hasta que llega la ocurrencia, que las junta en una
 * sola operación. No usa la ubicación, así que funciona aunque el agente no haya aceptado el aviso
 * (D173). El agente ve en su celular cuando la reciben y la respuesta del centro de control (D205).
 */
@Service
public class ServicioAppOcurrencias {

  /** Fotos que un agente puede tener esperando a la vez (de otras ocurrencias sin enviar). */
  static final int SUBIDAS_MAX = 9;

  /** Lo que la app le muestra: sus ocurrencias de los últimos 7 días, hasta 5. */
  static final Duration MOSTRAR = Duration.ofDays(7);

  static final int MOSTRAR_MAX = 5;

  /**
   * Tope de ocurrencias por agente: 10 en una hora. Una más se rechaza (la app la guarda y la
   * vuelve a enviar después): así nadie llena la consola de ocurrencias.
   */
  static final int MAXIMO_POR_HORA = 10;

  /**
   * Una ocurrencia del agente, como la ve en su celular (D205).
   *
   * @param estado RECIBIDA o ATENDIDA
   * @param respuesta lo que escribió el centro de control al atenderla
   */
  public record OcurrenciaVista(
      String uuid,
      String recibida,
      String texto,
      int fotos,
      String estado,
      String atendida,
      String respuesta) {}

  /**
   * @param codigo FOTO_RECIBIDA o YA_REGISTRADA (la ocurrencia ya llegó entera)
   */
  public record ResultadoFoto(String codigo, String mensaje, int orden) {}

  /**
   * @param codigo RECIBIDA, YA_REGISTRADA o FALTAN_FOTOS (la app vuelve a enviar las de [faltan])
   */
  public record ResultadoOcurrencia(
      String codigo, String mensaje, List<Integer> faltan, List<OcurrenciaVista> ocurrencias) {}

  private final ServicioOcurrencias ocurrencias;
  private final OcurrenciaRepositorio repo;

  public ServicioAppOcurrencias(ServicioOcurrencias ocurrencias, OcurrenciaRepositorio repo) {
    this.ocurrencias = ocurrencias;
    this.repo = repo;
  }

  private static UUID numero(String texto) {
    try {
      return UUID.fromString(texto);
    } catch (RuntimeException e) {
      throw new ErrorDeApp(
          400, "DATOS_INCOMPLETOS", "Faltan datos de la ocurrencia. Actualiza la app.");
    }
  }

  /**
   * Llega una foto de la ocurrencia [uuidTexto] (la número [orden]).
   *
   * <p>Sin transacción a propósito (auditoría del 13/12, hallazgo 148): abrir la foto tarda y puede
   * esperar su turno; mientras tanto no debe ocupar una conexión a la base. Cada paso que toca la
   * base es una sola operación.
   */
  public ResultadoFoto subirFoto(
      AgenteActual quien, String uuidTexto, int orden, byte[] cuerpo, Instant ahora) {
    UUID uuid = numero(uuidTexto);
    int maximo = ocurrencias.fotosMaximas();
    if (orden < 1 || orden > maximo) {
      throw new ErrorDeApp(
          400, "FOTOS_DE_MAS", "Una ocurrencia lleva como máximo " + maximo + " fotos.");
    }
    if (repo.existe(uuid)) {
      return new ResultadoFoto("YA_REGISTRADA", "Esa ocurrencia ya llegó con sus fotos.", orden);
    }
    if (repo.subidasEsperando(quien.agenteId(), uuid) >= SUBIDAS_MAX) {
      throw new ErrorDeApp(
          429,
          "DEMASIADAS_FOTOS",
          "Tienes muchas fotos sin enviar su ocurrencia. Espera a que se envíen las anteriores.");
    }
    Fotos.Imagen limpia;
    try {
      limpia = Fotos.normalizar(cuerpo, Fotos.LADO_MAXIMO_APP);
    } catch (Fotos.FotoInvalida e) {
      throw new ErrorDeApp(400, "FOTO_INVALIDA", "Foto " + orden + ": " + e.getMessage());
    } catch (Fotos.Ocupado e) {
      // La app guarda la foto y la vuelve a enviar sola (trata un 503 como «más tarde»).
      throw new ErrorDeApp(
          503,
          "SERVIDOR_OCUPADO",
          "El servidor está recibiendo muchas fotos: la tuya se enviará de nuevo en un momento.");
    }
    if (!repo.guardarSubida(quien.agenteId(), uuid, orden, limpia, ahora)) {
      throw new ErrorDeApp(
          409, "FOTO_AJENA", "Esa foto no se pudo guardar. Vuelve a escribir la ocurrencia.");
    }
    return new ResultadoFoto("FOTO_RECIBIDA", "Foto " + orden + " recibida.", orden);
  }

  /**
   * Llega la ocurrencia: junta las [fotos] que ya subió y la registra. Si falta alguna foto, no
   * registra nada y dice cuáles faltan.
   */
  @Transactional
  public ResultadoOcurrencia registrar(
      AgenteActual quien,
      String uuidTexto,
      String texto,
      Integer fotos,
      String horaCelularTexto,
      Instant ahora) {
    UUID uuid = numero(uuidTexto);
    Instant horaCelular;
    try {
      horaCelular = Instant.parse(horaCelularTexto);
    } catch (RuntimeException e) {
      throw new ErrorDeApp(
          400, "DATOS_INCOMPLETOS", "Faltan datos de la ocurrencia. Actualiza la app.");
    }
    int cuantas = fotos == null ? 0 : fotos;
    int maximo = ocurrencias.fotosMaximas();
    if (cuantas < 0 || cuantas > maximo) {
      throw new ErrorDeApp(
          400, "FOTOS_DE_MAS", "Una ocurrencia lleva como máximo " + maximo + " fotos.");
    }
    if (repo.existe(uuid)) {
      return new ResultadoOcurrencia(
          "YA_REGISTRADA",
          "Esa ocurrencia ya había llegado al centro de control.",
          List.of(),
          vistas(quien.agenteId(), ahora));
    }
    if (repo.ocurrenciasDesde(quien.agenteId(), ahora.minus(Duration.ofHours(1)))
        >= MAXIMO_POR_HORA) {
      throw new ErrorDeApp(
          429,
          "DEMASIADAS_OCURRENCIAS",
          "Enviaste muchas ocurrencias en la última hora: esta se enviará sola más tarde. Si es"
              + " urgente, llama a la central.");
    }
    Map<Integer, Fotos.Imagen> subidas = new TreeMap<>();
    for (OcurrenciaRepositorio.Subida s : repo.subidas(quien.agenteId(), uuid)) {
      subidas.put(s.orden(), s.imagen());
    }
    List<Integer> faltan = new ArrayList<>();
    List<Fotos.Imagen> juntas = new ArrayList<>();
    for (int i = 1; i <= cuantas; i++) {
      Fotos.Imagen f = subidas.get(i);
      if (f == null) {
        faltan.add(i);
      } else {
        juntas.add(f);
      }
    }
    if (!faltan.isEmpty()) {
      return new ResultadoOcurrencia(
          "FALTAN_FOTOS", "Faltan fotos de la ocurrencia: se vuelven a enviar.", faltan, List.of());
    }
    ServicioOcurrencias.Resultado r;
    try {
      r = ocurrencias.registrarDesdeApp(quien.agenteId(), uuid, texto, juntas, horaCelular);
    } catch (ErrorDeNegocio e) {
      throw new ErrorDeApp(e.estadoHttp(), "OCURRENCIA_INVALIDA", e.getMessage());
    }
    // Las que sobraban (el agente quitó una foto antes de enviar) también se quitan.
    repo.borrarSubidas(quien.agenteId(), uuid);
    return new ResultadoOcurrencia(
        r.id() == 0 ? "YA_REGISTRADA" : "RECIBIDA",
        r.id() == 0
            ? "Esa ocurrencia ya había llegado al centro de control."
            : "Tu ocurrencia llegó al centro de control.",
        List.of(),
        vistas(quien.agenteId(), ahora));
  }

  /** Sus ocurrencias recientes, la más nueva primero (D205). */
  @Transactional(readOnly = true)
  public List<OcurrenciaVista> vistas(long agenteId, Instant ahora) {
    return repo.delAgente(agenteId, ahora.minus(MOSTRAR), MOSTRAR_MAX).stream()
        .map(
            o ->
                new OcurrenciaVista(
                    o.uuid().toString(),
                    o.recibida().toString(),
                    o.texto(),
                    o.fotos(),
                    o.atendida() == null ? "RECIBIDA" : "ATENDIDA",
                    o.atendida() == null ? null : o.atendida().toString(),
                    o.respuesta()))
        .toList();
  }
}
