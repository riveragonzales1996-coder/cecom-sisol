package pe.sisol.cecom.config;

import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

/**
 * Seguridad HTTP. Regla de oro: TODO está cerrado salvo lo que se abre aquí explícitamente.
 * Los permisos finos (rol × acción × zona) se revisan además en cada servicio (fase F1.2).
 */
@Configuration
@EnableWebSecurity
public class SeguridadConfig {

  /** Política CSP: solo recursos propios; sin scripts en línea; sin marcos; sin plugins. */
  static final String CSP =
      "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob:; "
          + "font-src 'self'; connect-src 'self'; media-src 'self'; object-src 'none'; "
          + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'";

  @Bean
  SecurityFilterChain cadena(HttpSecurity http) throws Exception {
    CookieCsrfTokenRepository csrfRepo = CookieCsrfTokenRepository.withHttpOnlyFalse();
    csrfRepo.setCookieCustomizer(c -> c.secure(true).sameSite("Strict"));
    http
        .authorizeHttpRequests(a -> a
            .requestMatchers("/ingreso", "/ingreso.html", "/css/**", "/js/ingreso.js", "/vendor/**", "/favicon.ico").permitAll()
            .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
            .anyRequest().authenticated())
        // CSRF: el JavaScript lee la ficha de la cookie y la envía en la cabecera X-XSRF-TOKEN.
        .csrf(c -> c.csrfTokenRepository(csrfRepo).csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
        // CORS cerrado: la consola y la API viven en el mismo dominio.
        .cors(c -> c.disable())
        .sessionManagement(s -> s
            .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
            .sessionFixation(f -> f.changeSessionId())
            .maximumSessions(3))
        .headers(h -> h
            .contentSecurityPolicy(c -> c.policyDirectives(CSP))
            .frameOptions(f -> f.deny())
            .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
            .httpStrictTransportSecurity(t -> t.includeSubDomains(true).maxAgeInSeconds(31_536_000))
            .permissionsPolicyHeader(p -> p.policy("geolocation=(), camera=(), microphone=(), payment=()")))
        // Sin sesión: 401 (nunca redirige ni revela si la ruta existe).
        .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
        .formLogin(f -> f.disable())
        .httpBasic(b -> b.disable())
        .logout(l -> l.logoutUrl("/api/v1/sesion/salir").deleteCookies("__Host-CECOM", "CECOM_DEV"));
    return http.build();
  }

  /** Argon2id con los parámetros recomendados por OWASP (19 MiB, 2 iteraciones, 1 hilo). */
  @Bean
  PasswordEncoder codificadorClaves() {
    return new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);
  }
}
