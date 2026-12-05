package pe.sisol.cecom.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Tope al tamaño de lo que se envía al servidor. Corre ANTES que todo lo demás (incluida la
 * seguridad): una petición gigante se rechaza sin gastar memoria ni tiempo en leerla.
 *
 * <p>Hoy ninguna pantalla envía más que textos cortos. Cuando exista la subida de fotos de
 * ocurrencias (decisión D58), esa ruta tendrá su propio tope, declarado aquí de forma explícita.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class LimiteDeCuerpoFiltro extends OncePerRequestFilter {

  /** 1 MiB: sobra para cualquier formulario o reporte de texto del sistema. */
  static final long MAXIMO_BYTES = 1_048_576L;

  /** Código HTTP 413: "lo enviado es demasiado grande". */
  static final int DEMASIADO_GRANDE = 413;

  @Override
  protected void doFilterInternal(
      HttpServletRequest pedido, HttpServletResponse respuesta, FilterChain cadena)
      throws ServletException, IOException {
    // 1) Si el cliente declara un tamaño mayor al tope, ni siquiera se empieza a leer.
    if (pedido.getContentLengthLong() > MAXIMO_BYTES) {
      respuesta.setStatus(DEMASIADO_GRANDE);
      return;
    }
    // 2) Si no declara tamaño (envío "por partes"), se cuenta mientras se lee y se corta al pasar.
    cadena.doFilter(new PedidoConTope(pedido), respuesta);
  }

  /** Envuelve la petición para que toda lectura del cuerpo pase por el contador. */
  private static final class PedidoConTope extends HttpServletRequestWrapper {

    PedidoConTope(HttpServletRequest pedido) {
      super(pedido);
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
      return new FlujoConTope(super.getInputStream());
    }

    @Override
    public BufferedReader getReader() throws IOException {
      String codificacion = getCharacterEncoding();
      return new BufferedReader(
          new InputStreamReader(
              getInputStream(),
              codificacion != null ? codificacion : StandardCharsets.UTF_8.name()));
    }
  }

  /** Lee del flujo original y falla en cuanto se supera el tope. */
  private static final class FlujoConTope extends ServletInputStream {

    private final ServletInputStream origen;
    private long leidos;

    FlujoConTope(ServletInputStream origen) {
      this.origen = origen;
    }

    private void contar(long cuantos) throws IOException {
      leidos += cuantos;
      if (leidos > MAXIMO_BYTES) {
        throw new IOException("Cuerpo de la petición demasiado grande");
      }
    }

    @Override
    public int read() throws IOException {
      int dato = origen.read();
      if (dato >= 0) {
        contar(1);
      }
      return dato;
    }

    @Override
    public int read(byte[] destino, int desde, int cuantos) throws IOException {
      int n = origen.read(destino, desde, cuantos);
      if (n > 0) {
        contar(n);
      }
      return n;
    }

    @Override
    public boolean isFinished() {
      return origen.isFinished();
    }

    @Override
    public boolean isReady() {
      return origen.isReady();
    }

    @Override
    public void setReadListener(ReadListener oyente) {
      origen.setReadListener(oyente);
    }
  }
}
