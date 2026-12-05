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
| 1 | Guía, Parte C, paso 4 | En *Actions*, «doble-filtro» con 3 trabajos. «Filtro BD» en verde con `RESULTADO BD: ejecutadas=86 pasaron=86 fallaron=0` (79 antes de la revisión 2). |
| 2 | Abre el trabajo «Filtro Java» | Verde, o un error que me copias. |
| 3 | Guía, Parte D, paso 5 | `{"status":"UP"}` y luego un 401 en `/api/v1/hora`. |
| 4 | En github.com, *Settings → General* | El repositorio dice **Private**. |

---

# DOBLE FILTRO · revisión 2 (2026-12-03, segunda sesión)

Entorno: espacio de trabajo de Claude, PostgreSQL 16.15 real, Java 21.0.13. Sin acceso a Maven Central ni a GitHub desde aquí.
**Esta revisión no reemplaza una auditoría independiente.** Hacerla antes de cargar datos reales de personal.

## A. Filtro 1 · estructura y ejecución

| Qué | Resultado |
|---|---|
| Base de datos (migraciones V1–V5 + datos de prueba) en base limpia | Aplican sin error. Los datos de prueba se aplicaron **dos veces** sin duplicar nada. |
| Pruebas de base de datos | **86 ejecutadas, 86 pasaron, 0 fallaron, 0 saltadas** (eran 79; 7 nuevas). Dos pasadas consecutivas limpias. |
| Respaldo con usuario de solo lectura → restauración en base limpia | 303 registros de bitácora, huella idéntica. |
| Núcleo Java + guardianas (compilado con `-Xlint:all -Werror`) | **38 ejecutadas, 38 pasaron** (eran 37; 1 nueva). |
| Verificación de arranque (con sustitutos mínimos de Spring) | 5 de 5 reglas pasan; la lectura de `application.yml` se verificó aparte (perfil por defecto `prod`, simulador apagado). |
| ¿Las pruebas nuevas detectan el problema? | Sí: contra el código **sin** corregir, las 3 pruebas nuevas de BD y la nueva de GPS **fallan**. |
| Marcadores de relleno, archivos recortados, secretos escritos, `.env` en el repositorio | Ninguno. |
| Spring Boot completo, `ArranqueSeguroIT`, SpotBugs, gitleaks, OSV-Scanner | **No se pudo aquí** (sin Maven Central). Se cierra en GitHub Actions. |

## B. Filtro 2 · seguridad y reglas (los 12 puntos)

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK en lo construido: todo cerrado por defecto (401); matriz rol × permiso × zona probada en BD. Chequeo por endpoint: **F1.2**. |
| 2 | Autenticación | OK: Argon2id (19 MiB, t=2), sesión 15 min, cookies `__Host-` seguras. Bloqueo por intentos y límite de frecuencia: **F1.2** (aún no hay ingreso). |
| 3 | Inyección / XSS | OK: CSP estricta sin scripts en línea; guardiana contra `innerHTML`/`eval`; texto peligroso se guarda inerte. |
| 4 | Geocerca | OK: solo servidor, guardiana contra mover ubicaciones, baja precisión, hora real. **Corregido** H4. Pendiente H9. |
| 5 | Bitácora | OK: solo agregar, cadena SHA-256, anulación con motivo. **Corregido** H6. |
| 6 | Excepciones | **Corregido** H3: ahora lo exige también la base de datos. |
| 7 | Secretos | OK en código. **Corregido** H5 (docker-compose). |
| 8 | Datos personales | Parcial: consentimiento y registro de consultas existen; tarea de borrado a 90 días y «rastreo solo en turno»: **pendientes** (F1.x/F2). Revisión legal pendiente. |
| 9 | Transporte y respaldo | OK: HSTS, cookies Secure; respaldo restaurado y comparado. **Corregido** H2. |
| 10 | Casos límite | Sin señal y lecturas duplicadas OK. Reloj del celular desfasado: **pendiente** H9. Usuario bloqueado a mitad de turno: base lista (H7), se completa en F1.2. |
| 11 | Dependencias | Versiones fijadas en `pom.xml`; Dependabot activo. Acciones de GitHub e imágenes Docker fijadas por etiqueta, no por huella: **pendiente** H12. |
| 12 | Exportaciones | NO APLICA aún (F1.x). Nota H11 para cuando se construyan. |

## C. Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| H1 | La verificación de arranque corría **después** de migrar la base y abrir el puerto: con perfiles `prod`+`test` mezclados por error, los datos de prueba se cargaban en la base de producción antes de que el sistema se detuviera. Además, un perfil mal escrito («Prod») arrancaba sin aviso. | Alta | `VerificacionArranque.java` | Ahora corre antes de crear cualquier pieza (antes de Flyway y del puerto web) y rechaza perfiles desconocidos. 2 pruebas nuevas. | Corregido (se confirma en GitHub) |
| H2 | `forward-headers-strategy: framework` cree la cabecera `X-Forwarded-For` de cualquiera: un atacante podría cambiar «su IP» en cada intento y saltarse el límite por IP (D9). | Media | `application.yml` | `native`: solo se cree a proxies internos. Al desplegar se declaran las IP del balanceador. | Corregido |
| H3 | La base permitía marcar un relevo «validado con excepción» sin que existiera la excepción con motivo (regla 6 dependía solo del código Java). | Media | BD, `relevo` | Disparador en V5: sin excepción registrada, se rechaza. El borrado a 90 días sigue funcionando. 4 pruebas nuevas. | Corregido |
| H4 | Falso «salto imposible»: un agente **quieto** con GPS de ±45 m y dos lecturas seguidas quedaba marcado como sospechoso (288 km/h aparentes) y sus lecturas no servían para relevo ni pulso. | Media | `ReglasGps.esSaltoImposible` | Se descuenta el margen de error declarado por el celular. Un salto real (10 km/min) se sigue detectando. 1 prueba nueva. | Corregido |
| H5 | `docker-compose` pasaba **todo** el `.env` al sistema, incluida la clave del superusuario de PostgreSQL y la de respaldos. Además ocultaba cualquier error al crear los usuarios de base. | Media | `docker-compose.yml` | El sistema recibe solo sus 6 variables. Los usuarios se crean solo si no existen; otro error se muestra. | Corregido |
| H6 | La aplicación podía «gastar» números de bitácora (`nextval`), dejando huecos que parecen registros borrados. | Baja | BD, V3 | V5 le quita ese permiso (el número lo pone la base). 1 prueba nueva. | Corregido |
| H7 | El límite de 3 sesiones usaba un registro en memoria: no se entera de sesiones vencidas en la base, crece sin límite y no sirve con 2 servidores. | Media | `SeguridadConfig.java` | Registro de sesiones respaldado por la base (Spring Session). Es la base para cortar al instante la sesión de un usuario bloqueado (D8). | Corregido (se confirma en GitHub) |
| H8 | El doble filtro de GitHub iba a salir **rojo** solo por formato estético: el código nunca pasó por el formateador oficial (no hay internet aquí). Un rojo por estética enseña a ignorar los rojos. | Media | `doble-filtro.yml` | El formato pasa a ser aviso; compilar, pruebas y SpotBugs siguen bloqueando. El formato propuesto se guarda como archivo descargable. | Corregido |
| H9 | Reloj del celular atrasado más de 3 min: sus pulsos se rechazan como «lectura antigua» (falsa alarma). Adelantado más de 2 min: sus lecturas son «no confiables» y el motivo mostrado es «baja precisión» (engañoso). Usar la hora del servidor abriría una trampa (enviar una lectura vieja guardada). | Media | `ReglasPulso`, `ReglasGps` | **No se cambió** (hoy falla del lado seguro: falsa alarma, no falsa aceptación). Solución para F2: la app envía también su «hora de envío» y el servidor calcula la edad real sin depender del reloj. | Pendiente F2 |
| H10 | Los datos de prueba se llamaban `V100`: al agregar V5, las bases de desarrollo existentes habrían dado error de Flyway. | Baja | `db/dev-data` | Ahora es repetible (`R__`) y no duplica. | Corregido |
| H11 | `celdaExcel` antepone un apóstrofo visible: en un .xlsx generado con Apache POI, «+51 999…» se vería «'+51 999…». | Baja | `TextoSeguro` | Para F1.x: en .xlsx, escribir siempre como texto con estilo `quotePrefixed` (sin apóstrofo); el apóstrofo queda solo para CSV. | Pendiente (al construir exportación) |
| H12 | Acciones de GitHub (`@v4`) e imágenes Docker (`:21-jre`) fijadas por etiqueta, que su dueño puede mover. | Baja | workflow, Dockerfile | Fijar por huella (SHA) cuando haya acceso a internet; Dependabot ya las vigila. | Pendiente |
| H13 | El reloj de la consola mostraría «FASE_3» toda la tarde (el turno ya pasó su ventana), lo que puede alarmar sin motivo. | Baja | `HoraController` | Para F1.2: la barra muestra la fase solo dentro de la ventana de relevo; el estado de cada sede sale de los relevos. | Pendiente F1.2 |
| H14 | La ficha CSRF se crea «a demanda»: la pantalla de ingreso no la recibiría y el primer POST daría 403. | Baja | `SeguridadConfig` | Para F1.2 (al construir el ingreso): modo SPA de Spring Security. | Pendiente F1.2 |
| H15 | Sin plazo de retención para IPs del historial de ingresos y el registro de consultas de ubicación (datos personales). | Baja | BD | Definir plazo con el área legal (pregunta abierta). | Pendiente decisión |

**Fallas críticas abiertas: 0. Altas abiertas: 0** (H1 corregida; se confirma al compilar en GitHub).

## D. Veredicto
- **Base de datos y reglas de negocio:** aprobadas con doble pasada limpia.
- **Servidor Spring Boot:** corregido pero **sin compilar** aquí. La fase F1.1 se cierra cuando GitHub Actions muestre los 3 trabajos en verde.
- **NO está listo para datos reales de personas**: falta el ingreso (F1.2), la tarea de borrado, la revisión legal y una revisión técnica externa.

## E. Qué debe revisar una persona técnica externa
1. Que el usuario `cecom_app` de verdad no puede alterar la bitácora ni las ubicaciones (pruebas `priv:` y `bitacora:`).
2. La configuración del proxy HTTPS de la nube y `server.tomcat.remoteip.internal-proxies` (H2).
3. Los términos de Esri sobre el intermediario de mapas (D2).
4. El texto de consentimiento y los plazos de retención (abogado, Ley 29733).

---

## F. Cierre en GitHub Actions (2026-12-03, 19:00 Lima)

| Ejecución | Filtro BD | Filtro Java | Filtro seguridad | Qué pasó |
|---|---|---|---|---|
| 1 | ❌ | ✅ | ❌ | **Java en verde a la primera**: 44 unitarias + 6 de arranque con PostgreSQL real, SpotBugs 0. BD: 86/86, pero el respaldo falló porque la máquina de GitHub (Ubuntu 26.04) trae `pg_dump` más nuevo que el servidor 16 (`transaction_timeout`). Seguridad: la acción de gitleaks, en la primera subida, pidió el commit anterior al primero y **revisó 0 bytes**. |
| 2 | ✅ | ✅ | ✅ | Respaldo con herramientas de PostgreSQL 16: restaurado idéntico. gitleaks directo (binario verificado por huella): 3 commits, 179 KB, **sin secretos**. OSV-Scanner: sin vulnerabilidades. |
| 3 | ✅ | ✅ | ✅ | Formato oficial aplicado (14 archivos; comparados sin comentarios ni espacios: **código idéntico**). El formato vuelve a bloquear: «Formato OK». BD 86/86, Java 44+6, sin secretos. |

Hallazgos cerrados con esto: **H1 y H7 confirmados** (compilan y arrancan), **H8 cerrado** (formato aplicado).
Hallazgo nuevo **H16 (Baja)**: el repositorio se llama `cecom-sisol.` (con punto final). Windows no admite carpetas que terminan en punto, lo que puede dar problemas al clonarlo con GitHub Desktop. Recomendación: renombrarlo a `cecom-sisol`. **Cerrado:** renombrado el mismo día.

**Veredicto F1.1: CERRADA.** Sigue sin estar lista para datos reales de personas (ver §D).

---

## G. Revisión 3 (2026-12-04)

Se releyó todo el código y se probó la base «como atacante»: con el usuario de la aplicación se intentaron operaciones que rompen reglas del proyecto. **Esta revisión no reemplaza una auditoría independiente.**

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| R1 | La librería de cifrado de contraseñas (BouncyCastle 1.81) tiene 5 vulnerabilidades conocidas (hasta 9,3 de 10). El revisor antiguo (OSV-Scanner 2.0.2) **no las reportaba**: el «sin vulnerabilidades» del 03/12 era un falso verde. | Alta | `pom.xml`, CI | BouncyCastle 1.87 y OSV-Scanner 2.7.1 (que sí las detecta). | Corregido |
| R2 | La instalación con Docker (la que el usuario hará en su PC) nunca se había probado: ni la imagen ni `docker compose`. | Alta | CI | Nuevo cuarto filtro: enciende base + sistema como en la guía, verifica salud UP, 401 sin sesión, que no corre como root y que vuelve a encender. | Corregido |
| R3 | Se podía borrar una lectura de ubicación reciente (y agregar otra): en la práctica, «corregir» la ubicación de un agente. | Media | BD | Solo se borran lecturas con el plazo de retención vencido. | Corregido |
| R4 | Se podía cambiar el pin o el radio de una geocerca sin dejar registro. | Media | BD | Todo cambio exige su registro en el historial en la misma operación. | Corregido |
| R5 | Se podía crear un SUPERVISOR sin zona (riesgo: que vea todas). | Media | BD | Un SUPERVISOR siempre tiene zona. | Corregido |
| R6 | La base aceptaba despachar un retén de otra zona, usar un titular como retén, o el mismo retén dos veces. | Media | BD | Retén vigente, de la misma zona y turno, una sola vez (D18). | Corregido |
| R7 | Horas extras a un agente distinto del que cubrió, o por un despacho de retén. | Media (planilla) | BD | Deben coincidir con el doble turno registrado. | Corregido |
| R8 | Un relevo validado podía volver a «pendiente» (se perdía quién lo validó) o quedar con una sede distinta a la de su puesto. | Media | BD | No retrocede y debe coincidir con su asignación (D31). | Corregido |
| R9 | Matriz de permisos: se podía dejar al ADMIN sin permisos, dar acceso de consola a un AGENTE, dar más que el televisor a PANTALLA o «todas las zonas» a un SUPERVISOR. | Media | BD | Límites fijos en la base. | Corregido |
| R10 | Configuración sin validar: aceptaba radio por defecto de 5000 m o texto donde va un número. | Media | BD | Valor validado por tipo, mínimo y máximo. | Corregido |
| R11 | Dependabot proponía saltar a Java 24/27 (versiones sin soporte largo) y abría 10 propuestas a la vez. | Baja | `dependabot.yml` | Java 21 fijo (D32). Las propuestas útiles ya se aplicaron. | Corregido |
| R12 | Los horarios de turno aparecen como configurables, pero el sistema usa 07:00 y 19:00 fijos. | Baja | BD/Java | Decidir en F1.x: o se quitan de la configuración o se conectan. | Pendiente |
| R13 | La base acepta un pulso de un agente sin asignación nocturna en esa sede. | Baja | BD | Se valida en el servicio de pulso (F1.x), con su prueba. | Pendiente |

**Pruebas:** BD 86 → **116** (30 nuevas; contra la versión sin corregir fallan 25). Núcleo Java 38/38. GitHub Actions: **4 filtros en verde** (BD, Java, seguridad, instalación).
Código Java: sin errores nuevos; siguen abiertos H9, H11–H15 de la revisión 2.

## H. Revisión 4 (2026-12-05): doble filtro completo, refuerzos e instalador

Pedido del usuario: auditar, corregir, pasar los filtros de seguridad, agregar más seguridad y dejar lista la instalación. **Esta revisión no reemplaza una auditoría independiente.**

### H.1 Filtro 1 · estructura y ejecución

| Qué | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **128 de 128** pruebas (12 nuevas). Respaldo con el usuario de solo lectura y restauración idéntica. |
| Java | 44 unitarias + 8 de arranque completo con PostgreSQL real; advertencias del compilador como errores; formato oficial; SpotBugs 0. |
| Instalación con Docker | El instalador enciende base + sistema desde cero, responde UP, 401 sin sesión, y vuelve a encender al segundo intento. |
| Instalador en Windows (PowerShell 5.1) | Crea el `.env` con claves fuertes, no lo cambia en una segunda ejecución y rechaza claves débiles. |
| Prototipo (consola y app) | Cada dato de la plantilla existe en la lógica (498 + 113 datos, 259 + 116 estados); funciones de consola y app sin hallazgos; 20 comprobaciones de coherencia de números. |
| Archivos incompletos o marcadores de relleno | Ninguno. |

### H.2 Filtro 2 · los 12 puntos, a hoy

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK en lo construido (todo cerrado, 401). Permiso por cada ruta: **F1.2, no existe aún**. |
| 2 | Autenticación | Base lista (Argon2id, sesiones en la base, cookies seguras). **Sin pantalla ni servicio de ingreso todavía**: bloqueo por intentos y límite de frecuencia son de F1.2. |
| 3 | Inyección / XSS | OK: CSP estricta, consultas parametrizadas, guardianas. Nuevo: tope de tamaño de envíos. |
| 4 | Geocerca | OK en reglas y base. Pendiente H9 (reloj del celular desfasado). |
| 5 | Bitácora | OK: solo agregar, cadena verificada, también tras respaldo y restauración. |
| 6 | Excepciones | OK: la base exige el motivo. |
| 7 | Secretos | OK: gitleaks sin hallazgos en todo el historial. Nuevo: el instalador genera las claves; ya nadie las inventa a mano. |
| 8 | Datos personales | **Parcial**: consentimiento y registro de consultas en la base; tarea de borrado y «rastreo solo en turno» pendientes. Fotos de ocurrencias (D58) y confirmación fuera de turno (D62) agregan puntos a la revisión legal. |
| 9 | Transporte y respaldo | OK en configuración (HSTS, cookies Secure). HTTPS real: al desplegar en la nube (F1.9). Respaldo probado. |
| 10 | Casos límite | Sin cambios: H9 pendiente; usuario bloqueado a mitad de turno se completa en F1.2. |
| 11 | Dependencias | OSV-Scanner sin vulnerabilidades. **Corregido H12 en parte**: acciones de GitHub fijadas por huella. Imágenes Docker siguen por etiqueta. |
| 12 | Exportaciones | NO APLICA aún (no hay exportación real). |

### H.3 Hallazgos de esta revisión

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| S1 | El usuario de la aplicación no tenía límites: una consulta colgada o una transacción abandonada podía bloquear el sistema. | Media | BD | `01_endurecer.sql`: 30 s por consulta, 10 s por candado, 60 s por transacción abandonada, tope de conexiones. | Corregido |
| S2 | Cualquier usuario creado en el servidor de base de datos podía conectarse a `cecom` y crear tablas temporales (permiso por defecto de PostgreSQL). | Media | BD | Solo entran los tres usuarios del sistema. | Corregido |
| S3 | El usuario de respaldos dependía solo de sus permisos para no escribir. | Baja | BD | Además nace en modo de solo lectura. Probadas las dos barreras. | Corregido |
| S4 | Los contenedores corrían con los permisos por defecto de Docker y podían escribir en su propio disco. | Media | `docker-compose.yml` | Sin capacidades de Linux, sin ganar privilegios, disco de solo lectura, límites de memoria y procesos. | Corregido |
| S5 | La base de datos quedaba publicada en el puerto 5432 de la PC. | Baja | `docker-compose.yml` | Sin puerto publicado. | Corregido |
| S6 | El servidor no tenía tope para el tamaño de lo que recibe. | Media | Java | 1 MiB por envío (413 antes de leer), subida de archivos apagada, topes de Tomcat. | Corregido |
| S7 | Faltaban cabeceras de aislamiento entre sitios. | Baja | Java | COOP, CORP y política de dominios cruzados. | Corregido |
| S8 | Acciones de GitHub fijadas por etiqueta, que su autor puede mover (H12). | Media | CI | Fijadas por huella; sin credenciales persistentes; tiempo máximo por filtro. | Corregido |
| S9 | La instalación dependía de que una persona inventara y escribiera cuatro claves. | Media | Instalación | `instalar.bat` las crea al azar (40 caracteres) y restringe el archivo. | Corregido |
| S10 | En el primer arranque, la base podía darse por «lista» antes de tiempo y fallar la creación de usuarios. | Baja | `docker-compose.yml` | La comprobación de salud usa la red interna. | Corregido |
| M1 | Prototipo: el tablero del día no descontaba a los titulares que descansan hoy; sus números no coincidían con programación ni tareo. | Media (prototipo) | `docs/mockup` | El tablero sale de la programación: cubre el descansero o el puesto queda «sin asignar». | Corregido |
| M2 | Prototipo: los dobles turnos se sumaban por nombre y hay nombres ficticios repetidos; los dos de ejemplo no eran de su sede. | Media (prototipo) | `docs/mockup` | Por persona y sede. En el sistema real será siempre por identificador. | Corregido |
| M3 | Prototipo: dos pruebas quedaron desfasadas al agregar «Total de días» y se leyeron como informativas. | Baja | Pruebas | Actualizadas; ahora cualquier falla detiene el filtro. | Corregido |
| M4 | Prototipo: detalles visuales (menú de la app, texto de las fotos, título de reportes, texto del panel). | Baja | `docs/mockup` | Ajustados. | Corregido |
| P1 | **Lo decidido en D33 a D64 existe solo en el prototipo.** El sistema real no tiene ingreso, pantallas ni app. | — | Todo | Migración nueva de la base y fases F1.2 en adelante. | Pendiente |
| P2 | Imágenes Docker fijadas por etiqueta, no por huella. | Baja | `Dockerfile`, compose | Fijar por huella al preparar el despliegue. | Pendiente |
| P3 | Dependabot propone Spring Boot 4.2.0 y Spotless 2.46.1. | Baja | `pom.xml` | Revisar al iniciar F1.2 (cambian versión menor y formato). | Pendiente |
| P4 | Los límites de tiempo de la base son valores por defecto del usuario: protegen de errores, no de un atacante que ya controle la aplicación. | Informativo | BD | Vigilancia de la base al desplegar. | Anotado |

Siguen abiertos de revisiones anteriores: H9, H11, H13 a H15, R12 y R13.

### H.4 Veredicto

La base construida pasa los seis filtros y quedó más cerrada que antes. **NO está lista para datos reales de personas**: no por un hallazgo crítico abierto, sino porque faltan piezas enteras (ingreso, permisos por ruta, pantallas, app) y la revisión legal.

### H.5 Qué debe revisar una persona técnica externa

1. La configuración de seguridad del servidor y de los contenedores, con el sistema ya desplegado en la nube.
2. Una prueba de intrusión cuando exista el ingreso (F1.2).
3. La restauración de un respaldo real en otro servidor.
4. Un abogado: consentimiento, fotos de ocurrencias, confirmación de asistencia fuera de turno y doble turno (Ley 29733 y normas laborales).

