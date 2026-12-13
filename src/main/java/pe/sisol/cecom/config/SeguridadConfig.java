package pe.sisol.cecom.config;

import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.CrossOriginOpenerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.security.SpringSessionBackedSessionRegistry;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import pe.sisol.cecom.acceso.FiltroUsuarioVigente;
import pe.sisol.cecom.acceso.UsuarioRepositorio;
import pe.sisol.cecom.app.FiltroAgenteApp;
import pe.sisol.cecom.app.LimiteDeFrecuencia;
import pe.sisol.cecom.app.ServicioAppSesion;
import pe.sisol.cecom.app.TopePorDireccion;

/**
 * Seguridad HTTP. Regla de oro: TODO está cerrado salvo lo que se abre aquí explícitamente. Cada
 * función declara además el permiso que exige (anotación PreAuthorize) y el servicio revisa la zona
 * cuando corresponde.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SeguridadConfig {

  /** Política CSP: solo recursos propios; sin scripts en línea; sin marcos; sin plugins. */
  static final String CSP =
      "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; "
          + "font-src 'self'; connect-src 'self'; media-src 'self'; object-src 'none'; "
          + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'";

  /** Peticiones por minuto que se le aceptan a un mismo celular. */
  static final int PETICIONES_POR_MINUTO_Y_CELULAR = 120;

  /** Secretos falsos por dirección de red en 10 minutos (hallazgo 131, D225). */
  static final int SECRETOS_FALSOS_POR_DIRECCION = 30;

  /**
   * Rutas del celular ({@code /api/app/**}), separadas de la consola. No usan cookies ni sesión: en
   * cada petición el celular presenta su secreto y {@link FiltroAgenteApp} lo comprueba contra la
   * base. Por eso aquí no hace falta la ficha contra falsificación de peticiones (CSRF), que
   * protege a las sesiones de navegador. Una sesión de consola no vale en estas rutas, y el secreto
   * de un celular no vale en la consola.
   */
  @Bean
  @Order(1)
  SecurityFilterChain cadenaDeLaApp(HttpSecurity http, ServicioAppSesion sesiones, Clock reloj)
      throws Exception {
    http.securityMatcher("/api/app/**")
        .authorizeHttpRequests(
            a ->
                a.requestMatchers(HttpMethod.POST, "/api/app/v1/activar")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/app/v1/version")
                    .permitAll()
                    .anyRequest()
                    .hasRole("AGENTE_APP"))
        .csrf(c -> c.disable())
        .cors(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(r -> r.disable())
        .headers(
            h ->
                h.frameOptions(f -> f.deny())
                    .httpStrictTransportSecurity(
                        t -> t.includeSubDomains(true).maxAgeInSeconds(31_536_000)))
        .exceptionHandling(
            e ->
                e.authenticationEntryPoint((pedido, respuesta, error) -> respuesta.setStatus(401))
                    .accessDeniedHandler((pedido, respuesta, error) -> respuesta.setStatus(403)))
        .formLogin(f -> f.disable())
        .httpBasic(b -> b.disable())
        .logout(l -> l.disable())
        .addFilterBefore(
            new FiltroAgenteApp(
                sesiones,
                new LimiteDeFrecuencia(PETICIONES_POR_MINUTO_Y_CELULAR),
                new TopePorDireccion(SECRETOS_FALSOS_POR_DIRECCION),
                reloj),
            AuthorizationFilter.class);
    return http.build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain cadena(
      HttpSecurity http,
      SessionRegistry registroSesiones,
      UsuarioRepositorio usuarios,
      @Value("${server.servlet.session.cookie.secure:true}") boolean cookiesSoloHttps)
      throws Exception {
    CookieCsrfTokenRepository csrfRepo = CookieCsrfTokenRepository.withHttpOnlyFalse();
    // Igual que la cookie de sesión: siempre "solo HTTPS", salvo en la PC de pruebas (perfil dev),
    // donde no hay HTTPS y el navegador la descartaría.
    csrfRepo.setCookieCustomizer(c -> c.secure(cookiesSoloHttps).sameSite("Strict"));
    http.authorizeHttpRequests(
            a ->
                // Auditoría del 13/12 (hallazgo 141): cuando una petición falla (dato mal formado,
                // ruta que no existe, error interno), el servidor arma la respuesta de error en un
                // segundo paso interno. Ese paso se cerraba por «sin sesión» y TODO error salía
                // como 401. Para un celular registrado, 401 significa «ya no estás registrado»:
                // la app borraba su registro por un error que no era suyo. El paso interno solo
                // entrega el código real y un texto fijo, nunca datos; la petición original sigue
                // pasando por los permisos de abajo (sin sesión, la API sigue respondiendo 401).
                a.dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(
                        "/ingreso",
                        "/ingreso.html",
                        "/css/**",
                        "/js/ingreso.js",
                        "/js/comun.js",
                        "/vendor/**",
                        "/favicon.ico")
                    .permitAll()
                    .requestMatchers("/actuator/health", "/actuator/health/**")
                    .permitAll()
                    // Lo único de la API que funciona sin sesión: pedir la ficha y entrar.
                    .requestMatchers("/api/v1/sesion/csrf", "/api/v1/sesion/ingresar")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        // CSRF: el JavaScript lee la ficha de la cookie y la envía en la cabecera X-XSRF-TOKEN.
        .csrf(
            c ->
                c.csrfTokenRepository(csrfRepo)
                    .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
        // CORS cerrado: la consola y la API viven en el mismo dominio.
        .cors(c -> c.disable())
        // Revisión 12/12 (hallazgo 134): sin sesión, una petición rechazada NO crea una sesión para
        // «recordar a dónde volver» (la consola siempre vuelve al inicio). Antes cada visita
        // anónima dejaba una fila en la base por 30 días (D215): un abuso podía llenar el disco.
        .requestCache(r -> r.disable())
        .sessionManagement(
            s ->
                s.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                    .sessionFixation(f -> f.changeSessionId())
                    // Máximo 3 sesiones por usuario, contadas en la BASE (no en la memoria de un
                    // servidor).
                    .maximumSessions(3)
                    .sessionRegistry(registroSesiones))
        .headers(
            h ->
                h.contentSecurityPolicy(c -> c.policyDirectives(CSP))
                    .frameOptions(f -> f.deny())
                    .referrerPolicy(
                        r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                    .httpStrictTransportSecurity(
                        t -> t.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                    .permissionsPolicyHeader(
                        p -> p.policy("geolocation=(), camera=(), microphone=(), payment=()"))
                    // Aislamiento entre sitios: otra página abierta en el navegador no puede
                    // tocar la ventana de la consola ni cargar sus recursos.
                    .crossOriginOpenerPolicy(
                        o ->
                            o.policy(
                                CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy
                                    .SAME_ORIGIN))
                    .crossOriginResourcePolicy(
                        o ->
                            o.policy(
                                CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy
                                    .SAME_ORIGIN))
                    .addHeaderWriter(
                        new StaticHeadersWriter("X-Permitted-Cross-Domain-Policies", "none")))
        // Sin sesión: la API responde 401 (nunca revela si la ruta existe); una página del
        // navegador se envía a la pantalla de ingreso.
        .exceptionHandling(e -> e.authenticationEntryPoint(sinSesion()))
        .formLogin(f -> f.disable())
        .httpBasic(b -> b.disable())
        .logout(
            l ->
                l.logoutUrl("/api/v1/sesion/salir")
                    .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler())
                    .deleteCookies("__Host-CECOM", "CECOM_DEV"))
        // Después de leer la sesión y antes de revisar permisos: ¿esta persona sigue activa?
        .addFilterBefore(new FiltroUsuarioVigente(usuarios), AuthorizationFilter.class);
    return http.build();
  }

  static AuthenticationEntryPoint sinSesion() {
    return (pedido, respuesta, error) -> {
      String acepta = pedido.getHeader("Accept");
      String ruta = pedido.getRequestURI();
      boolean esPagina =
          "GET".equals(pedido.getMethod())
              && acepta != null
              && acepta.contains("text/html")
              && !ruta.startsWith("/api/")
              && !ruta.startsWith("/actuator/");
      if (esPagina) {
        respuesta.sendRedirect("/ingreso.html");
      } else {
        respuesta.setStatus(401);
      }
    };
  }

  /**
   * Registro de sesiones respaldado por la base (Spring Session JDBC). El registro en memoria que
   * Spring usa por defecto no se entera cuando una sesión vence en la base, crece sin límite y no
   * sirve con más de un servidor. Este mismo registro permitirá en F1.2 cerrar al instante todas
   * las sesiones de un usuario bloqueado (decisión D8).
   */
  @Bean
  <S extends Session> SpringSessionBackedSessionRegistry<S> registroSesiones(
      FindByIndexNameSessionRepository<S> repositorio) {
    return new SpringSessionBackedSessionRegistry<>(repositorio);
  }

  /**
   * Cookie de sesión, definida aquí de forma explícita (no se deja a los valores por defecto): no
   * la puede leer el JavaScript de la página, no se envía desde otros sitios y, salvo en la PC de
   * pruebas, solo viaja por HTTPS.
   */
  @Bean
  CookieSerializer cookieDeSesion(
      @Value("${server.servlet.session.cookie.name:__Host-CECOM}") String nombre,
      @Value("${server.servlet.session.cookie.secure:true}") boolean soloHttps) {
    DefaultCookieSerializer cookie = new DefaultCookieSerializer();
    cookie.setCookieName(nombre);
    cookie.setCookiePath("/");
    cookie.setUseHttpOnlyCookie(true);
    cookie.setUseSecureCookie(soloHttps);
    cookie.setSameSite("Strict");
    return cookie;
  }

  /** Argon2id con los parámetros recomendados por OWASP (19 MiB, 2 iteraciones, 1 hilo). */
  @Bean
  PasswordEncoder codificadorClaves() {
    return new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);
  }
}
