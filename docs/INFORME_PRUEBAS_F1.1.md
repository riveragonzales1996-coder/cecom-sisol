# INFORME DE PRUEBAS · F1.1 (esqueleto, base de datos, migraciones, pruebas base)

Fecha: 2026-12-03 · Entorno: espacio de trabajo de Claude (Linux), PostgreSQL 16.15 real, Java 21.0.13.
**Estado de la fase: ABIERTA.** La base de datos y el núcleo de reglas están cerrados con doble pasada limpia.
La parte Spring Boot (servidor web) **no se pudo compilar aquí** (ver §4); no se cierra hasta que compile y pase en GitHub Actions.

## 1. Tabla de ciclos

| Ciclo | Filtro | Ejecutadas | Pasaron | Fallaron | Fallas encontradas | Corrección |
|---|---|---|---|---|---|---|
| 1 | BD (F1+F2) | 78 | 74 | 4 | **Alta:** se podía anular un registro de bitácora sin motivo (regla SQL con valor vacío que «pasa»). Prueba mal escrita: esperaba otra fecha para 00:00 Lima. Prueba mal escrita: alteraba un id inexistente (los ids saltaban de 2 en 2). | Regla corregida (`motivo IS NOT NULL`). Expectativa corregida: 00:00 Lima es nocturno del día anterior. Ids: el disparador asigna el número; ya no salta. |
| 2 | BD | 79 | 78 | 1 | Prueba nueva «ids consecutivos» mal planteada: una inserción fallida también consume número (normal en PostgreSQL). | Replanteada: «una inserción correcta consume exactamente 1 número». |
| 3 | BD | 79 | 78 | 1 | La prueba comparaba con el máximo id, no con el contador. | Comparar con el contador. |
| 4 | BD | 79 | 78 | 1 | La prueba leía el contador en la misma consulta que insertaba. Verificado a mano que la base funciona bien (307 → 308). | Prueba reescrita en dos pasos. |
| 5 | BD | 79 | 79 | 0 | — | **Pasada limpia 1 y 2 consecutivas.** |
| 1 | Java núcleo | 32 | 30 | 2 | **Media:** un agente exactamente en el borde (80,0 m) quedaba «en tránsito» por un error de decimales. | La distancia se redondea a decímetros antes de comparar (igual que se guarda y muestra). |
| 2 | Java núcleo | 32 | 32 | 0 | — | Pasada limpia 1 y 2. |
| 3 | Java + guardianas | 37 | 37 | 0 | Al probar las guardianas con el demo, la de «mover ubicaciones» **no detectaba** el JavaScript del demo (`ag.lat = …`). | Ampliada a JS/HTML; confirmado que ahora detecta. |
| 4 | Java + guardianas | 37 | 37 | 0 | — | **Pasada limpia 1 y 2 consecutivas.** |
| — | Respaldo | 1 | 1 | 0 | — | Respaldo con usuario de solo lectura, restaurado en base limpia: 303 registros, huella de la cadena idéntica. |
| — | Configuración | 3 | 3 | 0 | `docker-compose.yml` tenía una clave duplicada (error mío). | Corregido; los 3 YAML validados con lector estricto. |

Fallas abiertas críticas o altas: **0** en lo probado. Pruebas saltadas: **0**. Varias fallas de los ciclos 1 a 4 fueron errores de **mis pruebas**, no del sistema; está explicado arriba por qué cambió cada una.

## 2. Qué cubren las 79 pruebas de base de datos
- **Matriz de permisos:** ADMIN 25/25; PANTALLA solo televisor, sin DNI ni exportar; SUPERVISOR sin ningún permiso de escritura y todo limitado a su zona; OPERADOR sin geocercas ni usuarios; AGENTE sin consola.
- **Privilegios mínimos:** la aplicación no puede crear ni borrar tablas, ni borrar usuarios o sedes; el usuario de respaldo solo lee.
- **Bitácora:** la aplicación no puede UPDATE/DELETE/TRUNCATE; **ni el dueño de las tablas** puede; la aplicación no puede fijar su hash ni su hora; anulación solo con motivo, una sola vez y nunca de una anulación; texto con `<script>` y `'; DROP TABLE` se guarda inerte; 2 sesiones × 150 registros simultáneos con cadena íntegra; **una alteración hecha por un superusuario con las protecciones apagadas se detecta**, igual que borrar el último registro.
- **Reglas:** radio 39/40/300/301 m; horas extras 0/1/12/13 y doble registro; UUID de lectura repetido (y reintento idempotente); nadie (ni el dueño) puede modificar una lectura de ubicación; un relevo por puesto; excepción con motivo de 10+ letras; contingencia única por puesto; pulso único aceptado por ronda; ronda inexistente rechazada; borrado de lecturas a los 90 días conserva pulsos.
- **Turnos (hora de Lima):** 06:59:59, 07:00, 18:59:59, 19:00, 00:30 (cruce de medianoche), cambio de año y entrada en UTC.

## 3. Qué cubren las 37 pruebas Java (núcleo de reglas + guardianas)
Geocerca dentro / borde exacto / 80,5 m / 240 y 241 m; precisión 50 vs 50,1 m; sin señal a los 5 min y 1 s; hora futura +2 min vs +2 min 1 s; lectura tardía; salto imposible (600 vs 60 km/h; mismo instante en dos lugares); 2 lecturas consecutivas para alertar (las malas no cuentan); entradas inválidas; ventana de relevo en −11, −10, +10, +10:59, +11, +20:59 y +21 min, en 07:00 y 19:00; turno propuesto; pulso a tiempo, a los 10 min exactos y rechazos; Excel `= + - @` y tabulación; limpieza de texto; horas 1–12.
Guardianas (revisan todo el código): nadie mueve ubicaciones, sin tiles de Google, sin CDN, sin `innerHTML`/`eval`, sin secretos escritos.

Cómo se ejecutaron: las pruebas son JUnit 5 reales. Aquí no hay internet para descargar JUnit, así que las corrí con un simulador mínimo de sus anotaciones (no forma parte del proyecto). En GitHub se ejecutan con JUnit verdadero.

## 4. Lo que NO pude probar aquí (honestidad)
| Qué | Por qué | Cómo se cierra |
|---|---|---|
| Compilar y arrancar la parte Spring Boot (`SeguridadConfig`, `HoraController`, `VerificacionArranque`), `ArranqueSeguroIT`, `VerificacionArranqueTest` | Este espacio no puede descargar librerías (Maven Central bloqueado) | GitHub Actions (Parte C de la guía), o habilitar descargas en tu configuración de red y abrir un chat nuevo |
| Versiones exactas en `pom.xml` (Spotless 2.44.4, SpotBugs 4.9.3.0, Bouncy Castle 1.81, nombres de módulos de Spring Boot 4 y Testcontainers 2) | Ídem | Primera ejecución en GitHub |
| Construir la imagen Docker y `docker compose up` | Sin servicio Docker aquí | Tu PC (Parte D de la guía) |
| gitleaks y OSV-Scanner | Sin internet | GitHub Actions (hice además una búsqueda manual de secretos: 0 hallazgos) |
| Pruebas en navegador (Playwright), carga, GPS y celulares reales, televisor, nube | No corresponden a F1.1 o requieren equipos reales | Fases F1.2 a F1.9 |

## 5. Pruebas manuales para ti (F1.1)
| # | Pasos | Qué debes ver |
|---|---|---|
| 1 | Guía, Parte C, paso 4 | En *Actions*, «doble-filtro» con 3 trabajos. «Filtro BD» en verde con `RESULTADO BD: ejecutadas=79 pasaron=79 fallaron=0`. |
| 2 | Abre el trabajo «Filtro Java» | Verde, o un error que me copias. |
| 3 | Guía, Parte D, paso 5 | `{"status":"UP"}` y luego un 401 en `/api/v1/hora`. |
| 4 | En github.com, *Settings → General* | El repositorio dice **Private**. |
