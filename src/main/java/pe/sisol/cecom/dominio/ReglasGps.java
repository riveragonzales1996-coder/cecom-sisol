package pe.sisol.cecom.dominio;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Reglas de ubicación. Ninguna función de esta clase (ni del sistema) modifica la ubicación de un
 * agente: solo la clasifica.
 */
public final class ReglasGps {

  /** Parámetros configurables (tabla configuracion). */
  public record Parametros(
      double factorTransito,
      int sinSenalMin,
      double precisionMaxM,
      int lecturasFueraParaAlerta,
      double velocidadMaxKmh,
      int horaFuturaMaxMin,
      int lecturaTardiaMin) {

    public static Parametros porDefecto() {
      return new Parametros(3.0, 5, 50.0, 2, 200.0, 2, 5);
    }
  }

  public record Geocerca(double latitud, double longitud, int radioM) {
    public Geocerca {
      Geo.validar(latitud, longitud);
      if (radioM < 40 || radioM > 300) {
        throw new IllegalArgumentException("El radio debe estar entre 40 y 300 m");
      }
    }
  }

  public record Lectura(double latitud, double longitud, double precisionM, Instant horaCelular) {
    public Lectura {
      Geo.validar(latitud, longitud);
      Objects.requireNonNull(horaCelular, "horaCelular");
      if (!Double.isFinite(precisionM) || precisionM < 0) {
        throw new IllegalArgumentException("Precisión inválida");
      }
    }
  }

  /** Resultado de clasificar una lectura. */
  public record Resultado(
      double distanciaM,
      EstadoGps estado,
      boolean bajaConfianza,
      boolean saltoImposible,
      boolean horaFutura,
      boolean tardia) {

    /** Una lectura sirve para validar relevo, pulso o alertas solo si es confiable. */
    public boolean confiable() {
      return !bajaConfianza && !saltoImposible && !horaFutura;
    }
  }

  private final Parametros p;

  public ReglasGps(Parametros p) {
    this.p = Objects.requireNonNull(p);
  }

  /**
   * Clasifica una lectura.
   *
   * @param anterior última lectura confiable del mismo agente (puede ser null)
   * @param horaRecepcion hora del servidor al recibirla
   */
  public Resultado clasificar(Geocerca g, Lectura l, Lectura anterior, Instant horaRecepcion) {
    // Se redondea a decímetros (como se guarda y se muestra) ANTES de comparar: así un agente
    // a "80,0 m" nunca queda fuera por un error de decimales del cálculo.
    double d =
        Math.round(Geo.distanciaMetros(g.latitud(), g.longitud(), l.latitud(), l.longitud()) * 10)
            / 10.0;
    EstadoGps estado;
    if (d <= g.radioM()) {
      estado = EstadoGps.EN_PUESTO; // el borde exacto cuenta como dentro
    } else if (d <= g.radioM() * p.factorTransito()) {
      estado = EstadoGps.EN_TRANSITO;
    } else {
      estado = EstadoGps.FUERA_RANGO;
    }
    boolean bajaConfianza = l.precisionM() > p.precisionMaxM();
    boolean horaFutura =
        l.horaCelular().isAfter(horaRecepcion.plus(Duration.ofMinutes(p.horaFuturaMaxMin())));
    boolean tardia =
        Duration.between(l.horaCelular(), horaRecepcion)
                .compareTo(Duration.ofMinutes(p.lecturaTardiaMin()))
            > 0;
    boolean salto = anterior != null && esSaltoImposible(anterior, l);
    return new Resultado(d, estado, bajaConfianza, salto, horaFutura, tardia);
  }

  /**
   * Velocidad entre dos lecturas mayor al límite = salto imposible (ubicación falsa o error).
   *
   * <p>Se descuenta el margen de error que el propio celular declara en cada lectura: dos lecturas
   * tomadas con 1 s de diferencia y ±45 m de precisión pueden "verse" a 80 m sin que el agente se
   * haya movido. Sin este descuento, un agente quieto quedaría marcado como sospechoso.
   */
  boolean esSaltoImposible(Lectura a, Lectura b) {
    double metros =
        Math.max(
            0.0,
            Geo.distanciaMetros(a.latitud(), a.longitud(), b.latitud(), b.longitud())
                - a.precisionM()
                - b.precisionM());
    long ms = Math.abs(Duration.between(a.horaCelular(), b.horaCelular()).toMillis());
    if (ms == 0) {
      return metros > 1.0; // dos lugares distintos en el mismo instante
    }
    double kmh = (metros / 1000.0) / (ms / 3_600_000.0);
    return kmh > p.velocidadMaxKmh();
  }

  /** Estado que se muestra: si el último dato es viejo, el agente está SIN_SEÑAL. */
  public EstadoGps estadoVisible(EstadoGps ultimoEstado, Instant horaUltimaLectura, Instant ahora) {
    if (horaUltimaLectura == null || ultimoEstado == null) {
      return EstadoGps.SIN_SENAL;
    }
    Duration edad = Duration.between(horaUltimaLectura, ahora);
    return edad.compareTo(Duration.ofMinutes(p.sinSenalMin())) > 0
        ? EstadoGps.SIN_SENAL
        : ultimoEstado;
  }

  /** Qué prueba una lectura para la alerta «salió de su puesto» (D246). */
  public enum Evidencia {
    /** Confiable y dentro de la geocerca. */
    EN_PUESTO,
    /** Confiable y fuera con certeza: ni restándole su margen de error entra en la geocerca. */
    FUERA,
    /** No prueba nada: es dudosa, o está tan cerca del borde que el agente podría estar dentro. */
    NINGUNA
  }

  /**
   * D246: lo que una lectura prueba para la alerta de salida. «Fuera» solo cuando es seguro: la
   * distancia menos el margen de error que declara el celular sigue siendo mayor que el radio. Un
   * agente a 85 m con ±45 m (radio 80 m) puede estar dentro: esa lectura no prueba nada. No cambia
   * la clasificación ni la lectura (regla 2), ni lo que vale para la llegada o el reporte (ahí hay
   * que estar dentro del radio).
   *
   * @param radioM radio del punto de geocerca contra el que se midió
   * @param precisionM margen de error que declaró el celular
   */
  public Evidencia evidencia(Resultado r, int radioM, double precisionM) {
    if (!r.confiable()) {
      return Evidencia.NINGUNA; // regla 3
    }
    if (r.estado() == EstadoGps.EN_PUESTO) {
      return Evidencia.EN_PUESTO;
    }
    return r.distanciaM() - precisionM > radioM ? Evidencia.FUERA : Evidencia.NINGUNA;
  }

  /**
   * Hallazgo 225: tope del contador de lecturas fuera. La base lo guarda en una columna pequeña
   * (hasta 32 767); sin tope, a un agente que nunca consigue una lectura confiable dentro (sede con
   * el punto corrido) se le acababa el espacio a los pocos meses y el servidor rechazaba todos sus
   * envíos. Mil está muy por encima de lo que hace falta para alertar (2 o 4).
   */
  public static final int CONTADOR_FUERA_MAX = 1000;

  /**
   * Cuenta lecturas fuera consecutivas. Solo suman las que prueban que está fuera; una dentro
   * reinicia; las que no prueban nada no suman ni reinician.
   *
   * @return el nuevo contador (nunca pasa de {@link #CONTADOR_FUERA_MAX})
   */
  public int actualizarContadorFuera(int contadorActual, Evidencia e) {
    return switch (e) {
      case EN_PUESTO -> 0;
      case FUERA -> Math.min(contadorActual + 1, CONTADOR_FUERA_MAX);
      case NINGUNA -> contadorActual;
    };
  }

  /**
   * Hallazgo 221: «seguidas» también en el tiempo (regla 3). Las lecturas que no prueban nada no
   * reinician la cuenta, así que dos lecturas «fuera» separadas por horas (un rebote de la señal a
   * las 08:10 y otro a las 11:40) contaban como dos seguidas y abrían la alerta. Si la lectura
   * «fuera» anterior es más vieja que la ventana, o no se sabe cuándo fue, la cuenta empieza otra
   * vez en 1. Se compara con la hora REAL de cada lectura, no con la de llegada al servidor: las
   * que el celular guardó sin señal llegan todas juntas.
   *
   * @param ultimaFuera hora real de la última lectura que probó «fuera» (null si no se sabe)
   * @param hora hora real de esta lectura
   * @param ventana tiempo máximo entre dos lecturas «fuera» para que cuenten como seguidas
   * @return el nuevo contador
   */
  public int actualizarContadorFuera(
      int contadorActual, Evidencia e, Instant ultimaFuera, Instant hora, Duration ventana) {
    if (e == Evidencia.FUERA
        && (ultimaFuera == null || Duration.between(ultimaFuera, hora).compareTo(ventana) > 0)) {
      return 1;
    }
    return actualizarContadorFuera(contadorActual, e);
  }

  /**
   * Hallazgo 221: la ventana en la que dos lecturas «fuera» cuentan como seguidas. Son los minutos
   * de Configuración, pero nunca menos de 3 veces el intervalo normal de envío: con una ventana más
   * corta que eso, un celular que envía espaciado no podría juntar dos lecturas seguidas y una
   * salida real no alertaría.
   */
  public static Duration ventanaFuera(int ventanaMin, int intervaloEnvioSeg) {
    Duration configurada = Duration.ofMinutes(ventanaMin);
    Duration minima = Duration.ofSeconds(3L * intervaloEnvioSeg);
    return configurada.compareTo(minima) >= 0 ? configurada : minima;
  }

  /**
   * ¿Se debe generar alerta de "fuera de geocerca" con este contador? D246: la ubicación de la red
   * (Wi-Fi o antenas, sin GPS) es aproximada y a veces se equivoca por mucho, así que por sí sola
   * necesita el doble de lecturas seguidas que la del GPS.
   *
   * @param delGps si la lectura que se acaba de recibir la tomó el GPS
   */
  public boolean debeAlertarFuera(int contador, boolean delGps) {
    return contador >= p.lecturasFueraParaAlerta() * (delGps ? 1 : 2);
  }
}
