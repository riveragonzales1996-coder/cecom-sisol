# Auditoría de seguridad (OWASP Top 10, 12 puntos) · 13/12/2026

A pedido del usuario, antes de pasar a producción: «realiza una auditoría exhaustiva de todo el código fuente, configuraciones y endpoints. Revisa, reporta y corrige cada vulnerabilidad». Alcance: **todo el sistema**, no solo lo nuevo: servidor (Java), consola web, app Android, base de datos, instalador y despliegue, los filtros de GitHub, el historial completo del repositorio y el servidor real visto desde fuera.

Todo lo corregido está en la rama **`auditoria-owasp`** (sale de `muro-inicio`, ac8b669). A pedido del usuario se instaló en el servidor real el 13/12 a las 11:15. **No está en `main`**: eso espera su visto bueno expreso.

El mismo día, otra conversación trabajó en la rama `app-limpia` (informe de Google Play y app 0.6.5 sin la dirección del servidor ni botones que se pulsen por error: D232 a D234). Está **unida aquí y revisada**: sus cambios son solo de la app y mejoran la seguridad (la app que se reparte ya no acepta conexiones sin cifrar ni deja cambiar el servidor). Por eso las decisiones de esta auditoría son **D235 a D237** y la app que lleva todo es la **0.6.6**.

> Esta auditoría la hace el mismo equipo que construye el sistema: **no reemplaza una auditoría independiente**, que sigue pendiente antes de cargar el personal real.

## Cómo se revisó

1. **Lectura del código** de punta a punta: las dos puertas de seguridad (consola y celulares), cada ruta, cada consulta a la base, la consola (JavaScript), la app, el instalador, el proxy (Caddy) y los filtros de GitHub.
2. **Ataques de prueba contra una copia local** del sistema con datos de ejemplo (nunca contra el servidor real): la matriz completa de permisos, miles de peticiones mal formadas, intentos de clave en paralelo, avalanchas de ingresos, fotos y archivos Excel preparados para hacer daño.
3. **El historial completo** del repositorio (250 commits, 376 archivos que alguna vez existieron) en busca de claves, correos y teléfonos.
4. **Las dependencias**: las 81 del servidor y las 343 piezas de la app contra la base pública de vulnerabilidades (OSV).
5. **El servidor real, solo mirando**: cabeceras, certificado, versiones de TLS y qué responde sin sesión. No se le envió ningún ataque.

## Tabla de diagnóstico: los 12 puntos

| # | Punto | Estado | Archivo / línea | Riesgo |
|---|---|---|---|---|
| 1 | Claves fuera del código | **[APROBADO]** | `application.yml` 13-22 y 101-108 (todo sale de variables de entorno); `.env.ejemplo`; `.gitleaks.toml` | Ninguna clave, token ni contraseña real en el código ni en los 250 commits. En el historial queda solo la **llave de pruebas antigua** de la app (`app-android/firma-pruebas/`, retirada y documentada; no firma nada real). La parte del servidor (el `.env` de verdad) es **no verificable** hoy: ver abajo. |
| 2 | Contraseñas con hash seguro | **[APROBADO]** | `SeguridadConfig.java` 255 (Argon2id: 19 MiB, 2 iteraciones); `ServicioIngreso.java` 36 (mínimo 12 caracteres) | Las claves nunca se guardan ni se muestran: solo su huella Argon2id. Los códigos de activación de la app se guardan igual. El secreto de cada celular son 32 bytes al azar y la base guarda solo su huella SHA-256. En el celular va cifrado con el almacén de llaves de Android. |
| 3 | Límite de intentos en el ingreso | **[VULNERABLE - CORREGIDO]** | `UsuarioRepositorio.java` 94; `SesionController.java` 36 y 81; `AppController.java` 79 y 132; `CupoSimultaneo.java` (nuevo) | **Hallazgo 142.** El bloqueo a los 5 intentos se podía saltar enviando los intentos a la vez: se probaron 23 claves en vez de 5. Y una avalancha de ingresos podía dejar sin base de datos al resto del sistema. |
| 4 | Autenticación en cada ruta | **[APROBADO]** | `SeguridadConfig.java` 72-84 (celulares) y 126-146 (consola); `FiltroAgenteApp.java` 52-89 | Las 113 rutas de la consola probadas sin sesión: todas cerradas (401). Solo son públicas el ingreso, la salud del sistema y los archivos de la pantalla de ingreso; en la app, activar y versión. El servidor real responde 401 a todo lo demás (comprobado desde fuera). |
| 5 | Control de acceso (permisos, IDOR) | **[APROBADO]** | 107 reglas `@PreAuthorize` en 25 archivos; `FiltroUsuarioVigente.java` | **678 comprobaciones** (113 rutas × 6 identidades: sin sesión, administrador, operador, dos supervisores y televisor): **0 fallas**. Un supervisor no ve otra zona; un agente no toca la emergencia ni la ocurrencia de otro; ni el operador ni el supervisor reciben DNI ni teléfonos. El rol se vuelve a leer de la base en cada petición. |
| 6 | Validación y saneo de entradas | **[VULNERABLE - CORREGIDO]** | `LectorExcel.java` 255-281; `Fotos.java` 46 y 194; `ServicioGeocercas.java` 541-564; `ServicioExportacion.java` 223 | **Hallazgos 144, 145, 146 y 148.** Un Excel con un número preparado tumbaba el servidor; fotos preparadas enviadas a la vez agotaban la memoria; un texto extraño en «zona» llegaba hasta la base; el CSV de la descarga completa dejaba pasar algunas fórmulas. Lo demás, bien: consultas siempre con parámetros (sin inyección SQL), topes de tamaño en todo lo que se recibe. |
| 7 | Prevención de XSS | **[APROBADO]** | `SeguridadConfig.java` 50 (política CSP); `static/js/*.js` | La consola nunca arma HTML con texto de personas (0 usos de `innerHTML`, `eval` o similares): todo se escribe como texto. La política del navegador (CSP) prohíbe programas escritos dentro de la página y cargar nada de otros sitios. La API responde solo datos (JSON, con `nosniff`) y las páginas de error nuevas no repiten nada de lo que envió el visitante. |
| 8 | CORS restringido | **[APROBADO]** | `SeguridadConfig.java` 82 y 152 | CORS está cerrado del todo: la consola y la API viven en el mismo dominio, así que ningún otro sitio puede leer respuestas. Comprobado: ninguna respuesta lleva cabeceras `Access-Control-*`, tampoco la consulta previa del navegador. |
| 9 | Cabeceras de seguridad HTTP | **[VULNERABLE - CORREGIDO]** | `despliegue/Caddyfile` 30; `SeguridadConfig.java` 87-89 y 167-175 | **Hallazgo 147.** A la página para descargar la app le faltaba la política CSP. El resto ya estaba y se comprobó en el servidor real: CSP, HSTS de 1 año, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy` y `Permissions-Policy`. |
| 10 | Sesiones y cookies | **[APROBADO]**, con una excepción decidida por el usuario | `SeguridadConfig.java` 240-250 y 163; `SesionController.java` 141; `application.yml` 32 y 77-87 | Cookie `__Host-CECOM` con `HttpOnly`, `Secure` y `SameSite=Strict`; sesión nueva en cada ingreso; «Salir» la borra en el navegador y en el servidor; máximo 3 sesiones por persona; al cambiar la clave se cierran las demás. **Excepción:** la sesión de quien ingresó vale hasta **30 días** sin uso (D215: «la página no se debe cerrar por nada»). No es «expiración corta»: es una decisión del usuario y no se cambió. Ver hallazgo 150. |
| 11 | Manejo seguro de errores | **[VULNERABLE - CORREGIDO]** | `SeguridadConfig.java` 128; `application.yml` 35-46 y 55-66; `static/error/` (nuevo); app: `Api.kt` 110 y `Registro.kt` (nuevo) | **Hallazgos 141 y 143.** Cualquier error del servidor salía como «401, no registrado», y la app borraba su registro. Además, la configuración que oculta los detalles internos no se estaba aplicando (aunque los valores de fábrica ya los ocultaban). |
| 12 | Archivos sensibles protegidos | **[APROBADO]** | `.gitignore`; `.env.ejemplo`; `.dockerignore` (nuevo) | El `.env` nunca estuvo en el repositorio (revisado el historial completo); `.env.ejemplo` no trae ningún valor; respaldos, llaves y Excel reales están excluidos. Refuerzo: se agregó `.dockerignore`, para que el `.env` tampoco pueda entrar por descuido a una imagen (hoy no entraba: la imagen solo copia `pom.xml` y `src/`). Observación: el repositorio es **público** (cualquiera lee el código) y la llave de pruebas antigua sigue en el historial. |

Resumen: **7 aprobados y 5 con vulnerabilidades, todas corregidas** en la rama. Ninguna crítica. Lo que depende del servidor y de las cuentas está en «Lo que no se pudo verificar».

## Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 141 | **Un error del servidor hacía que los celulares «perdieran la cuenta».** Si el servidor fallaba al atender a un celular registrado (un dato mal formado, una ruta que no existe, la base caída), respondía 401 sin explicación. Para la app, 401 es «este celular ya no está registrado»: borraba su registro y el agente tenía que pedir un código nuevo. Con la base caída un minuto, todos los celulares en turno podían quedar fuera a la vez. En la prueba, 863 de 1 945 peticiones mal formadas salieron como 401. | **Alta** | `SeguridadConfig` (el paso interno de error se cerraba por «sin sesión»); app `Api.kt` | Servidor: el error sale con su código real (400, 404, 500) y un texto fijo, sin datos; sin sesión, todo sigue respondiendo 401. App **0.6.6**: solo cree un 401 que el sistema explica con su código (`SIN_REGISTRO`, `CELULAR_BLOQUEADO`, `ACTIVACION_RECHAZADA`); cualquier otro lo trata como falla pasajera. | **Corregido** (instalado el 13/12) |
| 142 | **El bloqueo por intentos se podía saltar enviando los intentos a la vez**: con 40 claves equivocadas en paralelo se comprobaron 23 antes del bloqueo (el tope es 5), y el tope por conexión dejó pasar 45 (el tope es 30). Además, comprobar una clave es caro a propósito y no había tope de cuántas se comprueban a la vez: una avalancha de ingresos podía ocupar todas las conexiones a la base y congelar la consola y los celulares. | Media | `UsuarioRepositorio`, `SesionController`, `AppController` | Los intentos de una misma persona se comprueban de uno en uno (la fila queda reservada). Como mucho 4 comprobaciones de clave y 4 de código de activación a la vez; lo que no cabe recibe «servidor ocupado» (429) sin tocar la base. Después: exactamente 5 comprobadas; con 1 863 intentos en 6 segundos, solo 60 llegaron a comprobarse y la consola siguió respondiendo. | **Corregido** (instalado el 13/12) |
| 143 | **La configuración que oculta los detalles de los errores no se aplicaba**: estaba escrita con un nombre que Spring Boot 4 ya no lee. No había fuga (los valores de fábrica también los ocultan), pero salía la página de error de fábrica, en inglés. Del mismo modo, la propiedad que hace caso al proxy usaba un nombre que una versión futura quitará: de ella dependen los topes por conexión. | Baja | `application.yml` | Nombres vigentes, páginas de error propias en español y una prueba que falla si la configuración deja de aplicarse o si la dirección del cliente deja de leerse bien. | **Corregido** (instalado el 13/12) |
| 144 | **Un Excel preparado podía tumbar el servidor**: una celda con un número como «1E999999999» se convertía en un texto de mil millones de ceros y agotaba la memoria. Lo puede subir quien importa personal o sedes (el administrador), por ejemplo con un archivo que le pasó otra persona. | Media | `LectorExcel` | Solo se desarrollan números de hasta 40 cifras; los demás quedan como texto y la validación normal los rechaza. | **Corregido** (instalado el 13/12) |
| 145 | El CSV de «Descargar todo el sistema» neutralizaba las fórmulas que empiezan con `=`, `+`, `-` o `@`, pero no las que empiezan con tabulación, retorno o los mismos signos en ancho completo, que Excel también ejecuta. | Baja | `ServicioExportacion` | Usa la misma regla que los Excel del sistema (`TextoSeguro.celdaExcel`). | **Corregido** (instalado el 13/12) |
| 146 | Al crear una sede, el código de la zona llegaba a la base sin revisar; un carácter extraño hacía que la base lo rechazara con un error. Sin daño (la consulta va con parámetros), pero una entrada no validada. | Baja | `ServicioGeocercas` | Se comprueba la forma del código antes de consultar. | **Corregido** (instalado el 13/12) |
| 147 | La página para descargar la app no llevaba política de contenido (CSP). | Baja | `despliegue/Caddyfile` | CSP que no deja cargar nada de fuera ni ejecutar programas; el filtro del servidor lo comprueba. | **Corregido** (instalado el 13/12) |
| 148 | **Fotos enviadas a la vez agotaban la memoria**: 32 imágenes de 33 KB, de 2048 × 2048 y 16 bits por color, enviadas en paralelo desde un celular registrado dejaron 26 errores de memoria en la prueba. Abrir cada una ocupa unos 30 megas por un instante. | Media | `Fotos`, `ServicioAppOcurrencias` | Se abren 2 fotos a la vez en todo el servidor; las demás esperan su turno sin ocupar la base (la app reintenta sola). No se aceptan imágenes de 16 bits. Después: 32 fotos grandes a la vez, todas recibidas en 2,7 s y sin errores de memoria. | **Corregido** (instalado el 13/12) |
| 149 | «Descargar todo el sistema» fallaba entera si existía un día programado anterior a 2024 (el tareo no arma meses anteriores). Por la consola no se puede programar el pasado, así que hoy solo pasaba en las pruebas automáticas, donde además hacía fallar el filtro según el orden en que corrían. | Baja (robustez) | `ServicioExportacion`, `ServicioTareo` | El tareo de la descarga empieza, como muy atrás, en su primer mes. Las pruebas ya no dependen del orden. | **Corregido** |
| 150 | D215 decía que la sesión sobrevive a cerrar el navegador. En la práctica la cookie **no** lleva caducidad: al cerrar el navegador del todo hay que ingresar otra vez (salvo que el navegador esté puesto en «continuar donde lo dejé»). La línea de configuración que debía hacerlo nunca se aplicó. Es **más seguro** como está. | Informativo | `application.yml`, `SeguridadConfig.cookieDeSesion` | Se quitó la línea que no hacía nada y una prueba fija el comportamiento actual. Cambiarlo es decisión del usuario. | **Decisión del usuario** |

## Qué se corrigió

- **141** (alta): el servidor responde cada error con su código real; la app 0.6.6 (versionCode 19) no borra su registro por un error que no es suyo.
- **142** (media): intentos de ingreso de uno en uno por persona y tope de comprobaciones a la vez (consola y activación de la app).
- **148** (media): 2 fotos a la vez, sin imágenes de 16 bits, sin ocupar la base mientras esperan.
- **144** (media): números de Excel con exponentes gigantes.
- **143, 145, 146, 147, 149** (bajas): configuración de errores vigente y páginas propias, fórmulas en el CSV, validación de la zona, CSP de la página de la app y la descarga completa.
- **150**: la configuración dice lo que de verdad pasa con la cookie.
- Pruebas nuevas para que nada de esto vuelva: `ServidorRealIT` (6, con el servidor web de verdad), `CupoSimultaneoTest`, `LineaCsvTest`, `PrimerMesTest`, y casos nuevos en `IngresoYUsuariosIT`, `MapaIT`, `FotosTest`, `LectorExcelTest`, `ExportacionIT` y, en la app, `RegistroTest` y `DatosTest`.

## Lo que no se pudo verificar (depende de fuera del repositorio)

Desde el repositorio no se ve nada de esto. Cada punto dice qué revisar a mano.

| Qué | Por qué no se pudo | Qué revisar a mano |
|---|---|---|
| El archivo `.env` del servidor real | Vive solo en el servidor; hoy no se entró a él | Que siga con permisos 600 y dueño root, con claves largas y al azar (lo comprobó la revisión del 12/12). En el servidor: `sudo ls -l /opt/cecom-sisol/.env`. |
| Que el servidor real tenga estas correcciones | **Instaladas el 13/12 a las 11:15** (rama `auditoria-owasp`, 583fa8c), comprobado desde fuera: un ingreso mal formado responde 400 y la página de la app lleva CSP. Lo de dentro del servidor no se ve desde fuera | Instalar desde Cloud Shell y comprobar «FIN OK». Después, `curl -sI https://cecomcontrol.com/app/` debe mostrar la cabecera `content-security-policy`. |
| Cortafuegos de Google Cloud (D230) | No hay acceso a la cuenta de Google Cloud desde esta sesión | Que sigan solo las reglas de la web (80 y 443) y SSH por IAP; ninguna regla `default-allow-*`. |
| Respaldos | Se hacen en el servidor | Que el respaldo diario exista y que la prueba de restauración del domingo pase. **Observación:** el respaldo se guarda en el mismo servidor y sin cifrar; la copia diaria del disco de Google Cloud cubre la pérdida del servidor, pero conviene una copia fuera de esa cuenta. |
| Verificación en dos pasos | Son las cuentas personales del usuario | Activarla en Google (maneja el servidor), GitHub (maneja el código y los filtros) y Porkbun (maneja el dominio). Quien entre a cualquiera de las tres puede tomar el sistema. |
| Protecciones de GitHub | Se pudieron **leer** pero no cambiar: el escaneo de secretos y la protección al subir están **apagados**, y `main` **no está protegida** | En el repositorio: Settings → Code security → encender «Secret scanning» y «Push protection»; Settings → Branches → proteger `main` (exigir los filtros en verde). |
| Cloudflare u otro escudo | El sistema no lo usa: el dominio apunta directo al servidor | No hay protección contra avalanchas de tráfico (DDoS) más allá de los topes del sistema. Para un sistema de este tamaño es aceptable; si se vende a terceros, conviene evaluarlo. |
| Clave de Esri (mapas) | Vive en el `.env` del servidor | Que esté restringida en la cuenta de Esri solo a mapas base. Nunca viaja al navegador. |
| La app en celulares reales | Aquí solo se compila y se prueba su lógica | Probar la 0.6.6 en el Redmi A5: instalar encima (no pierde la activación) y un turno completo. |
| n8n (avisos) | Todavía no está instalado | Revisar su seguridad cuando se instale. |

## Decisiones que le tocan al usuario

1. **Instalar las correcciones** en el servidor desde `auditoria-owasp` (y después, con su visto bueno, pasar a `main`). Los celulares deben actualizar a la app 0.6.6.
2. **Duración de la sesión** (punto 10): hoy dura hasta 30 días sin uso, por D215. Más seguro sería que al menos el administrador tenga una sesión corta (por ejemplo, 12 horas). No se cambió.
3. **Segundo paso para el administrador** (código en el celular al ingresar): no existe. Recomendado antes del personal real, porque el usuario `admin.cecom` es fácil de adivinar y puede descargar todo.
4. **Bloqueo del administrador a propósito:** cualquiera que conozca el nombre `admin.cecom` puede bloquearlo 15 minutos con 5 claves equivocadas. Remedio sencillo: un segundo administrador con un nombre que no se adivine, para no quedar fuera.
5. **Repositorio privado:** hoy es público. Pasarlo a privado rompe el comando de instalación del servidor y la página de la app (bajan del repositorio público): antes hay que cambiar cómo los baja el servidor.
6. **GitHub:** encender el escaneo de secretos, la protección al subir y la protección de `main`.

## Pendientes que siguen de antes

- **136**: el servidor corre ramas que no están en `main`. **137**: la página de la app entrega la versión de pruebas; desde la 0.6.5 ya no acepta http ni deja cambiar el servidor (D233), pero sigue firmada con la llave de pruebas (falta la llave real). **138**: el escáner de dependencias del filtro revisa 1 de 15 (hoy se revisaron a mano las 81: **0 vulnerabilidades conocidas**). **130**: herramientas de compilación de la app con 9 avisos (ninguno viaja en la app). **140**: la alerta de salida en el aviso de ubicación (revisión legal).
- Las imágenes de Docker se piden por etiqueta y no por huella: una etiqueta puede cambiar de contenido. Fijarlas por huella es una mejora pendiente.
- Antes del personal real: dar de baja los agentes de prueba, revisión legal (Ley 29733) y auditoría independiente.

## Qué debe revisar una persona técnica externa

1. Repetir las pruebas de permisos y de intentos de ingreso contra el servidor real, con autorización escrita del usuario.
2. La configuración de Google Cloud: cortafuegos, quién tiene acceso al proyecto, copias del disco.
3. El celular: sacar el secreto de un equipo con acceso de administrador (root) y comprobar qué permite.
4. Las reglas de la base de datos (permisos de `cecom_app`, bitácora de solo agregar) en el servidor real.
5. Los cinco puntos de la tabla «Lo que no se pudo verificar» que dependen de las cuentas.

## Evidencia

| Prueba | Resultado |
|---|---|
| Filtros de GitHub | 9 de 9 en verde en el punto de partida (ac8b669), con las correcciones (73b0334) y con `app-limpia` unida (f18b9fd) |
| Pruebas del servidor con las correcciones (copia local y GitHub) | 109 de unidad y 104 de integración: todas pasan; análisis estático (SpotBugs) sin avisos |
| Lógica de la app | 69 pruebas, todas pasan (con las de `app-limpia`); `DatosTest` 7 de 7 |
| Matriz de permisos | 678 comprobaciones, 0 fallas (antes y después de corregir) |
| Peticiones mal formadas a la consola | 12 555, ningún error interno |
| Peticiones mal formadas a las rutas del celular | 1 945; antes 863 salían como 401; después, 400, 404 o 405 y el celular sigue registrado |
| 40 claves equivocadas a la vez | antes 23 comprobadas; después 5 y el resto rechazadas |
| Avalancha de ingresos | 1 863 en 6 s: 60 comprobadas, 1 803 rechazadas; la consola respondió en menos de 1 s |
| 32 fotos de 16 bits a la vez (memoria de 700 MB) | antes 26 errores de memoria; después se rechazan; 32 fotos grandes normales: todas recibidas, 0 errores |
| Dependencias del servidor (OSV, 81) | 0 vulnerabilidades conocidas |
| Dependencias de la app (343) | 9 avisos, todos en herramientas de compilación |
| Secretos en el historial (250 commits) | ninguno real |
| Servidor real, desde fuera | TLS 1.2 y 1.3 (1.0 y 1.1 rechazados), certificado válido hasta el 11/03/2027, HTTP pasa a HTTPS, todo cerrado sin sesión |

**No está listo para datos reales de personal** hasta instalar estas correcciones, resolver 137 (la app real) y pasar la revisión legal y la auditoría independiente. Para las **pruebas en campo con agentes ficticios**, puede seguir.
