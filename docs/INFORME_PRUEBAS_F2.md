# Informe de pruebas · Fase F2 (app Android del agente)

Este informe se llena por partes. El diseño está en `docs/DISENO_F2.md`. **Esta revisión no reemplaza una auditoría independiente. El sistema no está listo para datos reales de personal.**

## 1. F2.1, primera parte: ingreso del agente (servidor y consola) · 2026-12-08

**Qué se construyó** (D163, D172, D173).

- **Código de activación.** En Programación → Personal, cada agente tiene la columna «App» y el botón «App…». «Generar código para la app» muestra **una sola vez** un código de 8 letras y números (sin las que se confunden: 0, 1, I, L, O). Vale 24 horas (editable) y sirve una vez.
- **Celular registrado.** El agente escribe su DNI y el código; el servidor le entrega a su celular un secreto largo que la app guardará. Desde ahí cada petición lleva ese secreto. **Un agente, un celular:** al activarse otro, el anterior queda bloqueado.
- **Bloquear la app** desde la consola, con motivo. **Dar de baja** a un agente la bloquea en la misma operación (lo hace la base).
- **Aviso de uso de la ubicación.** La app recibe el texto vigente y guarda cada respuesta (acepta o no acepta) con fecha y versión. Vale la última; ninguna se borra.
- **Pantalla de inicio de la app:** hora del servidor, nombre del agente, aviso y su respuesta, y su turno en curso o el próximo (sede, inicio y fin).
- **Rutas del celular separadas de la consola** (`/api/app/v1`): no usan cookies ni sesión de navegador.

**Lo que NO está todavía.** La app Android (segunda parte de la F2.1): estas rutas se probaron con peticiones directas, no desde un celular. El modo de pruebas por Wi-Fi (D165). La llegada, la ubicación y lo demás: F2.2 en adelante.

**Rutas nuevas.** Los nombres de los datos van en el mismo estilo que el resto del servidor (`versionMinima`, no `version_minima`).

| Ruta | Quién | Qué hace |
|---|---|---|
| `POST /api/app/v1/activar` | Sin registro | `{dni, codigo, celular:{modelo, android, app}}` → `{secreto, nombres, apellidos}`. Ante cualquier fallo, la misma respuesta 401. |
| `GET /api/app/v1/version` | Sin registro | Versión mínima de la app que el servidor acepta. |
| `GET /api/app/v1/inicio` | Celular registrado | Hora, agente, aviso de ubicación, turno y parámetros. |
| `POST /api/app/v1/consentimiento` | Celular registrado | `{version, aceptado}` |
| `POST /api/app/v1/salir` | Celular registrado | Quita el registro de ese celular. |
| `GET /api/v1/personal/app` | Administrador | Estado de la app de cada agente. |
| `POST /api/v1/personal/agentes/{id}/app/codigo` | Administrador | Genera el código (única vez que viaja). |
| `POST /api/v1/personal/agentes/{id}/app/bloquear` | Administrador | `{motivo}` |

**Pruebas automáticas (filtro 1).**

| Prueba | Qué comprueba |
|---|---|
| `AppIngresoIT.consola` | Operador, supervisor y pantalla no ven el estado, no generan códigos ni bloquean (403); sin sesión, 401. El código tiene la forma esperada y vale 1440 minutos. Ni la bitácora ni la base lo guardan legible. Un código nuevo anula el anterior. Bloquear exige motivo, anula el código pendiente y no se repite (409). Agente inexistente: 404. |
| `AppIngresoIT.activacionYSesion` | Código equivocado, DNI inexistente y datos mal escritos reciben **exactamente la misma respuesta**. El código vale escrito en minúsculas y con espacios, y solo una vez. La respuesta no lleva el DNI. La base guarda una huella de 32 bytes y la bitácora no lleva el secreto. «Inicio» responde solo con un secreto válido y muestra el próximo turno. **El secreto del celular no abre la consola y la sesión de consola no abre las rutas del celular.** El aviso de ubicación: versión vieja 409, sin respuesta 400, cada respuesta se guarda y vale la última. Otro celular: el anterior sigue hasta que el nuevo se activa y entonces responde «celular bloqueado». Bloqueo desde la consola: efecto en la siguiente petición. «Salir» quita el registro. |
| `AppIngresoIT.limites` | Cinco intentos fallidos anulan el código y queda en la bitácora. Pasadas las 24 horas el código no sirve. A los 59 días sin conexión el celular sigue registrado; a los 61, no, y queda así. La baja del agente revoca su celular y anula su código pendiente. Tras 30 fallos en 10 minutos desde una conexión, esa conexión espera (429) aunque acierte. |
| `SecretosTest` | Forma del código y del secreto; lo que se acepta al escribir el código y el DNI; huella SHA-256; tope de peticiones por celular. |
| `ConfiguracionIT` | Cinco grupos y 18 valores editables (se agregó «App del agente»). |
| `probar_bd.py` (37 nuevas) | Solo quien gestiona el personal genera códigos; del código solo se guarda una huella Argon2id; no vale más de 3 días; un solo código abierto por agente; nadie lo borra ni lo cambia; los intentos suman de uno en uno y **el quinto lo anula la propia base**; un celular se registra solo con un código usado de ese mismo agente; un código registra un solo celular; la huella del secreto mide 32 bytes; nadie cambia de quién es un celular; bloquear exige un usuario con permiso; un celular revocado no vuelve; la baja del agente cierra su app en la misma operación; el respaldo solo lee. |

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. Consola: `PERSONAL_GESTIONAR` en la ruta y otra vez en el servicio. Celular: todo exige un celular registrado, salvo «activar» y «versión». Cada agente solo ve lo suyo: el servidor toma al agente del secreto, nunca de un dato enviado. |
| 2 | Autenticación | OK con observaciones (hallazgos 59 y 60). Sin contraseñas: código de un solo uso con huella Argon2id; secreto de 256 bits al azar con huella SHA-256. Mensaje único y mismo trabajo de cálculo exista o no el DNI. Cierra el hallazgo 31 de la F1.7 (ya existe la puerta del celular). |
| 3 | Inyección | OK. Consultas con parámetros. El DNI y el código pasan por una forma fija antes de usarse. Modelo y versión del celular pasan por `TextoSeguro` y la consola los pinta con `textContent`. |
| 4 | Geocerca | NO APLICA en esta parte (no hay ubicación todavía). |
| 5 | Bitácora | OK. `APP_CODIGO_GENERADO`, `APP_BLOQUEADA` (persona); `APP_ACTIVADA`, `APP_CODIGO_ANULADO`, `APP_AVISO_UBICACION`, `APP_CELULAR_VENCIDO`, `APP_SALIDA` (sistema). Sin código, sin secreto y sin DNI. |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. Ni el código ni el secreto se guardan ni se registran. El código viaja una vez, en la respuesta al administrador; el secreto, una vez, en la respuesta al celular. |
| 8 | Datos personales | OK con observaciones (hallazgos 57 y 61). Se guarda el modelo del celular y su versión de Android (para dar soporte) y la respuesta al aviso de ubicación. |
| 9 | Transporte y respaldo | HTTPS: F1.9. Las tablas nuevas entran en el respaldo (solo huellas). |
| 10 | Casos límite | OK los probados: código vencido, usado, anulado, de otro agente; dos intentos a la vez (la fila se bloquea); agente dado de baja; celular revocado; versión vieja del aviso. |
| 11 | Dependencias | OK. Sin dependencias nuevas. |
| 12 | Exportaciones | NO APLICA. |

**Resultado de los filtros en GitHub (rama `f2.1-ingreso`).** Primera corrida: cinco filtros en verde y el de Java en rojo, por el hallazgo 63. Segunda corrida (después de corregirlo): **los seis en verde**. Base de datos: 496 de 496. Java: 86 pruebas unitarias y 68 de integración, sin fallos; formato y análisis de errores sin observaciones.

**Prueba en la PC del usuario (versión 0.9.0-F2.1a, 08/12/2026, con un agente ficticio).** Hecha por Claude en el navegador de la aplicación de escritorio; la «app» fueron peticiones directas a las rutas del celular.

| Paso | Resultado |
|---|---|
| Programación → Personal | 148 agentes con la columna «App» en «Sin activar» y el botón «App…». |
| «Generar código para la app» | Código con la forma esperada, en un recuadro, una sola vez; la fila pasa a «Código pendiente» con su vencimiento (24 horas). |
| Activar con un código equivocado y con un DNI que no existe | 401 las dos veces, con el mismo mensaje. |
| Activar con el código correcto (en minúsculas y con espacio) | 200: nombre del agente y un secreto de 43 letras. Usar el código otra vez: 401. |
| Inicio de la app | Sin secreto, 401. Con secreto: nombre, aviso versión 0.1 marcado como borrador y pendiente, y su turno real en curso (sede, inicio, fin, relevo). No trae el DNI. |
| Separación | La sesión de la consola no abre las rutas del celular (401) y el secreto del celular no abre la consola (401). |
| Aviso de ubicación | Versión que no existe: 409. Sin respuesta: 400. «No acepta» y luego «Acepta»: quedan las dos; vale la última. |
| Consola después | El servidor lo da como «Activa», con el modelo del celular y «aceptó». **La pantalla seguía diciendo «Código pendiente»** (hallazgo 65). |
| «Bloquear la app…» con motivo | Mensaje de confirmación; la fila pasa a «Sin celular registrado · Bloqueada por el administrador»; la siguiente petición del celular recibe 401 «Este celular ya no está registrado». |
| Bitácora | `APP_CODIGO_GENERADO`, `APP_ACTIVADA`, `APP_AVISO_UBICACION` (dos), `APP_BLOQUEADA`, sin el código ni el secreto. La comprobación de integridad dice «íntegra». |
| Configuración | Grupo «App del agente» con sus dos valores (1440 minutos y 60 días). |

**Segunda instalación (versión 0.9.0-F2.1b, 15:50), para comprobar la corrección del hallazgo 65.** Los seis filtros en verde. Al abrir «App…» el panel dice el estado del momento. Se generó un código, se activó desde fuera de la consola y, al pulsar «Actualizar estado», el panel y la fila pasaron a «Activa» con el modelo del celular, sin cerrar el panel. Al final se bloqueó la app de ese agente ficticio: la PC queda con 147 agentes «Sin activar» y uno «Sin celular registrado».

**Qué no se pudo probar todavía.** Nada de esto se probó desde un celular: falta la app (segunda parte). El vencimiento del código y la inactividad de 60 días solo se probaron en las pruebas automáticas (adelantando la hora), no en la PC.

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 31 | No existía la ruta por la que el celular se identifica (F1.7). | — | F2 | Construida en esta parte. | **Corregido** |
| 57 | La tabla de intentos de activación guarda la dirección de red de cada intento y no tiene plazo de borrado. | Baja | Retención | Definir el plazo con la revisión legal y agregarlo a la tarea de borrado. | Abierto (legal) |
| 58 | La app Android no existe todavía: las rutas se probaron con peticiones directas. | — | F2.1 | Segunda parte de la F2.1. | Planificado |
| 59 | El código viaja del administrador al agente por un medio que el sistema no controla (en persona, llamada, mensaje). Quien lo vea y sepa el DNI puede registrar **su** celular a nombre del agente mientras el código valga. | Media | Operación | Ya hay: un solo uso, 24 horas, 5 intentos, y la consola muestra el modelo del celular activado. Si el agente verdadero no puede activar, bloquear y generar otro. Recomendación: entregarlo en persona o por llamada; con reparto presencial, bajar la vigencia a 60 minutos. **Decisión del usuario** (D172). | Aceptado |
| 60 | El secreto del celular basta por sí solo para identificarlo: quien lograra copiarlo de un celular podría usarlo desde otro equipo. | Media | Diseño | Ya hay: solo viaja por HTTPS, se guarda cifrado en el celular (lo hará la app), revocable al instante. Refuerzo posible: que cada petición vaya firmada con una llave que no sale del celular. | Para la auditoría |
| 61 | El texto del aviso de ubicación es un borrador (versión 0.1) y ya es el que la app muestra. | **Alta (legal)** | Aviso | La app lo indica como borrador. **No usar con agentes reales** hasta tener el texto del abogado; al cargarlo como versión nueva, la app lo vuelve a pedir a todos. | Abierto (legal) |
| 62 | El tope de intentos por conexión usa la dirección de red. Con datos móviles, muchos celulares comparten una misma dirección: 30 fallos en 10 minutos harían esperar a todos los de esa dirección. | Baja | Activación | El tope por código (5 intentos) es el que protege; el de conexión solo frena abusos. | Aceptado |
| 63 | Al generar el código para un agente **sin sede asignada**, el servidor leía mal ese dato vacío (lo tomaba como «sede 0») y la bitácora rechazaba la operación: el código no se generaba. | Media | `AppRepositorio` | El dato vacío se pregunta justo después de leerlo. Lo detectó `AppIngresoIT` en la primera corrida de los filtros, antes de llegar a ninguna PC. | **Corregido** |
| 64 | Cuando la base rechazaba algo que no era uno de los candados previstos, la persona veía el mensaje general y en el registro del servidor no quedaba nada para diagnosticarlo. | Baja | `ManejoDeErrores` | Ahora queda una nota en el registro del servidor: el código del error y, solo si es una regla de integridad, la tabla y la regla. Nunca los datos de la fila. Prueba en `ManejoDeErroresTest`. | **Corregido** |
| 65 | La consola mostraba «Código pendiente» aunque el agente ya había activado la app: el estado solo se leía al entrar a Programación, y la activación ocurre en el celular, sin que nadie toque la consola. | Baja | Consola (Personal) | El estado se vuelve a leer al abrir «App…»; el panel dice el estado de ese momento y tiene el botón «Actualizar estado», que no borra el código recién generado. Encontrado en la prueba en la PC. | **Corregido** |
| 66 | Al ejecutar el instalador en la PC del usuario, el primer doble clic de Claude cayó otra vez en otra ventana del Explorador y dejó **seleccionado** un archivo reciente del usuario (un Excel de su carpeta Descargas). Por lo que Claude pudo ver, no llegó a abrirse; no se modificó. | Media | Método de trabajo | Método nuevo, anotado en `docs/TRASPASO.md`: navegar desde «Disco local (C:)», un clic simple sobre `instalar`, captura para confirmar y recién entonces el doble clic. | **Corregido** (método) |
| 67 | Después de que el agente activa la app, si el administrador pulsa «Actualizar estado» con el panel abierto, el código recién generado sigue a la vista aunque ya no sirve. No es peligroso (el código ya se usó), pero confunde. | Baja | Consola (Personal) | Ocultar el código cuando el servidor dice que ya no está pendiente. Va con la segunda parte de la F2.1. | Planificado |

## 2. F2.1, segunda parte: la app Android y el modo Wi-Fi · 2026-12-08

**Qué se construyó** (D165, D169, D170, D173, D175, D176).

- **App «CECOM Agente (pruebas)», versión 0.1.0** (`pe.cecom.agente.pruebas`, Android 8 o superior). Pantallas: dirección del servidor (solo en la versión de pruebas), activar con DNI y código, aviso de uso de la ubicación (con la casilla «He leído», como el prototipo), revisión del celular e inicio (hora del servidor, turno en curso o próximo, respuesta al aviso, «Quitar mi cuenta de este celular»).
- **Revisión del celular:** notificaciones, ubicación precisa «mientras se usa la app», ubicación encendida, batería sin restricciones, alarmas y recordatorios, fecha y hora automáticas, y los pasos a mano de cada marca (Xiaomi, Samsung, Huawei, Honor, OPPO, vivo). Cada punto dice si está listo y lleva al ajuste. **Si el agente no aceptó el aviso, la app no pide la ubicación.**
- **Secreto del celular:** cifrado con una llave del Android Keystore que no sale del equipo; sin copias en la nube ni traspaso a otro celular. Se borra si el agente quita su cuenta o si el servidor responde que el celular ya no está registrado.
- **Hora:** la app muestra la hora del servidor contada con el reloj interno del celular; si la hora del celular está cambiada en 2 minutos o más, lo avisa.
- **Modo Wi-Fi** (`modo-wifi.bat`, D175) y **entrega del archivo instalable** por la rama `apk-pruebas` (D176).
- **Séptimo filtro, «App Android».**
- Consola: el código ya usado deja de mostrarse al actualizar el estado (hallazgo 67).

**Lo que NO está todavía.** Reportar la llegada, enviar la ubicación, envío sin señal y relevo de equipos (F2.2); reportes con sonido y asistencia (F2.3); ocurrencias y emergencia (F2.4); semana y horas (F2.5).

**Versiones fijadas** (comprobadas el 2026-12-08 en las páginas oficiales): Android Gradle Plugin 9.5.3; Gradle 9.6.1 (con huella); Kotlin 2.4.21; Compose BOM 2026.11.01 (Compose 1.13); activity-compose 1.13.0; core 1.19.1; corrutinas 1.10.2. Se compila con Android **37.1** (Compose 1.13 lo exige: la primera corrida del filtro falló por eso) y apunta a 36 (`targetSdk`).

**Pruebas automáticas.**

| Prueba | Qué comprueba |
|---|---|
| `ValidacionTest` (7) | DNI y código como los acepta el servidor (sin I, L, O, 0, 1); dirección del servidor: http solo a la red local (10.x, 172.16 a 172.31, 192.168.x) y solo en la versión de pruebas; https a cualquiera; direcciones mal escritas. |
| `HorasTest` (4) | Hora de Lima sin importar la zona del celular; días en palabras; aviso de hora cambiada; hora del servidor con el reloj interno. |
| `MarcasYTextosTest` (3) | Marca del celular; pasos de Xiaomi; códigos del servidor en palabras. |
| `DatosTest` (6) | Lectura de la respuesta real de `/inicio` (un nulo no se convierte en el texto «null»); sin turno ni aviso; datos incompletos o fechas inválidas; respuestas de error, sin cuerpo o que no son JSON (por ejemplo, la página de un Wi-Fi con registro); respuesta de más de 512 KB. |
| Análisis de Android (lint, versión de pruebas) | Sin errores. 12 avisos, todos previstos: apuntar a Android 36 y no a 37 (a propósito, ver §9 del diseño); el uso del permiso de batería (riesgo 2 del diseño; Google Play lo restringe); http permitido en la versión de pruebas (hallazgo 69); tres dependencias con versión más nueva (se revisan en la F2.5); seis sugerencias de estilo. El filtro imprime este resumen en su registro. |
| Archivo instalable (revisado por Claude) | Firmado (esquema v2) con el certificado de pruebas `DA:CB:A0:3E:…:87:77`; paquete `pe.cecom.agente.pruebas`, versión `0.1.0-pruebas`; 9,2 MB. Permisos: internet, ubicación precisa y aproximada, notificaciones, batería, alarmas exactas (más dos internos de AndroidX). **Sin** ubicación «todo el tiempo», cámara, almacenamiento ni contactos. |
| Filtro instalación: modo Wi-Fi | Por el puerto 8081 pasan las rutas del celular (versión 200; inicio y activar sin registro, 401) y **nada de la consola** (`/api/v1/...`, ingreso, archivos de la consola y salud: 404). La página de descarga muestra la dirección. La puerta no corre como administrador, tiene el disco de solo lectura, sin permisos especiales y sin reinicio automático. La consola sigue publicada solo en `127.0.0.1`. Se apaga con el mismo script y también con `instalar.ps1`. |
| Filtro instalador (Windows) | `instalar.ps1` y `modo-wifi.ps1` se leen sin errores en Windows PowerShell 5.1 y conservan la marca BOM. |

Los 14 de lógica también corren sin internet: `bash herramientas/probar_logica_app.sh`.

**Resultado de los filtros (rama `f2.1-app`).** Primera corrida: seis filtros en verde y el de la app en rojo (faltaba compilar con Android 37.1). Segunda corrida y siguientes: **los siete en verde**, y el archivo instalable quedó en la rama `apk-pruebas`.

**Archivo entregado al usuario:** `C:\cecom-sisol\app-pruebas\cecom-agente-pruebas.apk`, compilado del commit `8ea7fe2`, 9.201.438 bytes, SHA-256 `274953e25c5b8f1c4a9338103a0d88b6f5ee8dc1855023f8ec3d9e9c2568a020` (también en el archivo `.sha256` de al lado). Cada subida a GitHub vuelve a compilar la app y reemplaza la de la rama `apk-pruebas`: si solo cambiaron documentos o pruebas, la app es la misma aunque la huella cambie.

**Instalación en la PC del usuario (versión 0.9.0-F2.1c, 08/12, hacia las 16:40).** Claude copió los archivos y la app a `C:\cecom-sisol` y ejecutó `instalar.bat` con el método nuevo del Explorador (sin incidentes). Comprobado en el navegador: el sistema responde; el puerto 8081 está cerrado (el modo Wi-Fi solo se enciende a propósito); el código recién generado se ve mientras está pendiente y **desaparece** al pulsar «Actualizar estado» después de que el agente lo usa (hallazgo 67 corregido). Al final se bloqueó la app del agente ficticio. **El modo Wi-Fi no lo encendió Claude:** la primera vez pide un permiso de administrador de Windows que corresponde darlo al usuario.

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. El servidor no cambió. La app no decide nada: solo muestra lo que responde el servidor. La puerta del modo Wi-Fi deja pasar únicamente `/api/app/` (probado en el filtro). |
| 2 | Autenticación | OK con observación (hallazgo 68). Sin contraseñas. El secreto viaja solo en la cabecera `Authorization`, se guarda cifrado (AES-GCM, llave del Keystore que no se puede sacar del equipo) y se borra con su llave al quitar la cuenta o ante un 401. `allowBackup` apagado y reglas que excluyen todo de la nube y del traspaso. |
| 3 | Inyección | OK. La app no arma consultas; el JSON lo arma `org.json`. Los textos del servidor se muestran como texto, nunca como HTML. La página de descarga no tiene JavaScript y lleva una política de contenido que bloquea todo lo demás. |
| 4 | Geocerca | NO APLICA en esta parte. La app no calcula distancias ni decide llegadas (regla 1). |
| 5 | Bitácora | Sin cambios: el servidor ya registra la activación, el aviso, el bloqueo y la salida (§1). |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. ~~La llave de firma de pruebas está en el repositorio a propósito~~ **Actualizado el 2026-12-10:** al hacerse público el repositorio (D185), esa llave se retiró y la nueva es un secreto del repositorio que solo usa un paso del filtro sin código del proyecto (D186); `gitleaks` solo exceptúa la llave antigua del historial. El secreto del celular no se muestra ni se registra. |
| 8 | Datos personales | OK con observación (hallazgo 72). En el celular solo quedan el nombre del agente, la dirección del servidor y el secreto cifrado. La ubicación se pide «mientras se usa la app» y **solo si el agente aceptó el aviso**. Permisos del archivo instalable revisados (fila de arriba). |
| 9 | Transporte y respaldo | OK con observaciones (68, 69). La app real solo acepta https (configuración de red del sistema); la de pruebas, http solo hacia la red local. La consola sigue sin publicarse en la red. |
| 10 | Casos límite | OK los probados: sin conexión; respuesta que no es del sistema; respuesta enorme; celular bloqueado mientras se usa (borra el registro); aviso cambiado mientras se responde (409: lo vuelve a leer); versión mínima; hora del celular cambiada; girar el celular; falla del Keystore (pide activar de nuevo); permiso negado dos veces (lleva a los ajustes). |
| 11 | Dependencias | OK con observaciones (70, 71). Solo AndroidX, Compose y corrutinas de Kotlin; para pruebas, JUnit y `org.json`. Sin servicios de Google ni librerías de terceros. Gradle con huella fija; de los repositorios de Google solo se aceptan paquetes de Android, AndroidX y Google. |
| 12 | Exportaciones | NO APLICA. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 68 | En el modo Wi-Fi, lo que envía la app (incluido el secreto del celular) viaja **sin cifrar** por la red local: alguien conectado a esa misma red podría verlo. | Media | Modo Wi-Fi (D165) | Solo en red privada, solo datos ficticios, apagar el modo al terminar y bloquear en la consola la app del agente de prueba. Desaparece con HTTPS en el servidor (F1.9): la app real solo acepta https. | Aceptado (pruebas) |
| 69 | La versión de pruebas deja usar http con cualquier dirección a nivel del sistema; la regla «solo la red local» la aplica la propia app. | Baja | App de pruebas | La app real no trae esa excepción. | Aceptado |
| 70 | La puerta del modo Wi-Fi descarga la imagen oficial `nginx:stable-alpine` por su etiqueta, no por su huella (igual que `postgres:16`). | Baja | Modo Wi-Fi | Fijar las imágenes por huella antes del despliegue (F1.9). | Planificado |
| 71 | Las dependencias de la app no tienen bloqueo de versiones ni lista de huellas, y OSV-Scanner todavía no las revisa. | Baja | App | Generarlas en GitHub y revisarlas en la F2.5 (`docs/DISENO_F2.md` §13). | Planificado |
| 72 | Para que el administrador reconozca el celular, la app envía el nombre que el agente le puso a su teléfono (puede incluir su nombre). | Baja | App → consola | Se recorta a 80 letras y el servidor lo limpia; el administrador ya conoce al agente. | Aceptado |
| 73 | La regla del cortafuegos de Windows (puerto 8081, solo redes privadas) queda creada al apagar el modo Wi-Fi. | Baja | PC de pruebas | Sin la puerta encendida nadie responde en ese puerto. Se puede borrar a mano en el cortafuegos. | Aceptado |
| 74 | Claude no puede instalar ni probar la app en un celular (riesgo 7 del diseño). | — | F2.1 | Prueba del usuario en su Xiaomi Redmi Note 15 Pro (manual §7.10): **hecha; el usuario informó el 10/12 que funcionó**. | Cerrado |

## 3. F2.2, primera parte: ubicación y llegada (servidor) · 2026-12-10

**Qué se construyó** (D164, D168, D177, D180 a D183).

- `POST /api/app/v1/lecturas`: la app envía hasta 50 ubicaciones por vez. Se aceptan solo con el aviso de ubicación aceptado y solo durante el turno (regla 8); fuera del turno no se guarda nada y la app recibe `seguir: false`. Cada lectura se guarda tal como llegó (regla 2), con la hora que dice el celular y la **hora de la toma calculada por el servidor** (D180). Una lectura mal formada se descarta sin detener las demás.
- `POST /api/app/v1/llegada` y validación sola en cada envío: el titular queda «validado por sistema (app)» solo con una lectura de su celular vigente, confiable, no simulada, a tiempo, de hace menos de 5 minutos según el servidor y dentro de la geocerca. Si hay un retén o un cambio de sede en camino, decide el operador (D182).
- V26: datos nuevos de la lectura (hora de la toma, edad, número, simulada, proveedor, celular), `relevo.validado_por_sistema` y el **candado** que impide al sistema validar sin una lectura así; lo validado por el sistema ya no se cambia.
- Una ubicación simulada nunca es confiable, tampoco para el operador (D181).

**Lo que NO está todavía.** Llegada sola del retén y del cambio de sede y estado del celular en la consola (F2.2 b); la app con el botón «Reportar mi llegada» y el envío en segundo plano (F2.2 c).

**Pruebas automáticas** (filtros de GitHub, commit `c8eb455`: **los 7 en verde** y la entrega de la app).

| Prueba | Resultado |
|---|---|
| Base de datos (`probar_bd.py`) | 518 de 518. 22 nuevas: el sistema no valida sin lectura, con una simulada, de hace 10 minutos, de otro agente, en tránsito, imprecisa, tardía, sin celular, del simulador ni fuera de la geocerca; no firma como persona, no marca coberturas, no se marca al crear el puesto; con una lectura válida sí valida (sin persona y con la hora del servidor) y luego nadie lo cambia, ni el dueño de la base. |
| Java: 86 pruebas unitarias y 70 del sistema completo | Todas pasan. `AppUbicacionIT` (2): el recorrido completo de la llegada (sin aviso no se recibe nada; lectura vieja, lejos, repetida, simulada, imprecisa y sin edad no validan; la válida sí, con su registro en la bitácora) y sin turno, mal formadas, límites del envío y acceso sin el secreto del celular o con la sesión de la consola. |
| Los otros cinco filtros | En verde: seguridad, mockup, instalación con Docker, instalador de Windows (con `crear-llave-pruebas.ps1`) y app Android, que ahora firma con la llave nueva y comprueba su huella. |

**Revisión de seguridad.**

| # | Punto | Resultado |
|---|---|---|
| 1 | Acceso | OK. Las dos rutas solo responden al celular registrado; sin su secreto o con la sesión de la consola, 401. |
| 2 | Consentimiento y turno (regla 8) | OK. Sin el aviso aceptado, 409 y nada guardado; fuera del turno, nada guardado. |
| 3 | Ubicación intacta (regla 2) | OK. Nada se corrige; la hora del celular se guarda tal cual y las reglas usan la del servidor. |
| 4 | Candado en la base | OK. Aunque el programa fallara, la base no deja validar sin una lectura válida de la app. |
| 5 | Entradas | OK. Números, identificador, proveedor y edad se comprueban; consultas con parámetros. |
| 6 | Tamaño y frecuencia | OK. Máximo 50 lecturas por envío; vale el tope de peticiones por celular de la F2.1. |
| 7 | Registros | OK. La bitácora anota la llegada validada por el sistema; el registro técnico no guarda datos de personas. |
| 8 | Repositorio público (D185, D186) | OK. Sin datos reales ni claves en el código ni en el historial; la llave de pruebas nueva solo existe como secreto de GitHub y Claude no la ve. |

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Qué se hizo | Estado |
|---|---|---|---|---|---|
| 75 | Tres archivos sin el formato oficial de Java. | Baja | Servidor | Formato aplicado desde el filtro. | Cerrado |
| 76 | La comprobación de la firma de la app esperaba el formato antiguo de `apksigner` y falló aunque la firma era la correcta. | Baja | Filtro de la app | Ahora exige una sola llave y que sea la de pruebas, en cualquier formato. | Cerrado |
| 77 | La llave antigua de la app de pruebas quedó a la vista al hacer público el repositorio. | Media | App de pruebas | Se retiró (D186); la nueva la creó el usuario. Falta **desinstalar la app de pruebas del Xiaomi** y volver a activarla con la nueva, cuando llegue la app de la F2.2 c. | Pendiente del usuario |
| 78 | Un celular manipulado (con «root») puede enviar ubicaciones falsas sin marcarlas como simuladas. | Media | App | Riesgo previsto en el diseño: el servidor detecta saltos imposibles, el operador ve el mapa y el supervisor revisa; nada del celular se toma como prueba única. | Aceptado |
| 79 | Con la configuración de fábrica (lectura válida hasta 5 minutos), el aviso «LECTURA_TARDIA» casi nunca aparece: antes sale «SIN_LECTURA». | Baja | Llegada | Igual no se valida; el mensaje al agente es correcto. | Aceptado |
| 80 | Los minutos gratis de GitHub se acabaron el 10/12 y los filtros no corrieron. | — | GitHub | Repositorio público (D185) y ahorro de minutos (D184). | Cerrado |

## 4. F2.2, segunda parte: coberturas, equipos y estado del celular (servidor y consola) · 2026-12-10

**Qué se construyó** (D179, D187 a D189).

- **La llegada del retén enviado y la del agente con cambio de sede autorizado se validan solas** con la app, con las mismas reglas que la del titular. Para el retén, además, la ubicación debe ser de después de que lo enviaron. Si hay dos coberturas en camino al mismo puesto, decide el operador. Antes de cerrar, el puesto se bloquea: si otra persona lo resuelve en el mismo instante, no se cierra dos veces.
- **Relevo de equipos** (`POST /api/app/v1/equipos`): quien llegó al puesto marca lo que recibió; lo no marcado es faltante, lo calcula la base, se ve resaltado en el tablero y queda en la bitácora. El mismo envío repetido no se duplica.
- **Estado del celular:** con cada envío (o solo, sin ubicaciones) la app informa GPS, permiso de ubicación, ahorro de batería y versión. Se ve en el tablero y en Personal → App, resaltado si puede cortar el envío.
- V27: una sola regla en la base para «lectura válida para que el sistema decida» (la usan los tres candados), llegada del retén y su contingencia por el sistema, cobertura del puesto por el sistema con la misma lectura de la llegada, `relevo_equipos` (solo agregar) y el estado del celular.

**Lo que NO está todavía.** La app (F2.2 c): botón «Reportar mi llegada», pantalla de equipos, envío en segundo plano y sin señal.

**Pruebas automáticas.**

| Prueba | Resultado |
|---|---|
| Base de datos (`probar_bd.py`) | 546 de 546. 28 nuevas: el sistema no registra la llegada del retén con una ubicación simulada, no firma como persona ni cancela envíos; la contingencia lleva autor o sistema, no ambos, y el sistema solo registra la del retén que él validó; el puesto no se cubre con otra lectura que la de la llegada; en el cambio de sede, sin llegada o con una lectura en tránsito no se cubre; estado del celular con permisos conocidos; equipos solo de quien llegó y desde su celular, con la lista fija, faltantes calculados por la base, sin cambios ni borrados. |
| Java: 89 unitarias y 73 del sistema completo | Todas pasan. `AppCoberturaIT` (3): retén enviado que llega con la app y registra sus equipos (faltantes en el tablero y en la bitácora, envío repetido sin duplicar); cambio de sede completo con la app (llegada al origen, autorización, llegada al destino y equipos ahí); estado del celular informado sin ubicaciones, visible y resaltado, y equipos rechazados sin llegada. `EstadoCelularTest` (3). |
| Los otros seis filtros | En verde. |

**Revisión de seguridad.**

| # | Punto | Resultado |
|---|---|---|
| 1 | Acceso | OK. `/equipos` solo responde al celular registrado, como las demás rutas de la app. |
| 2 | Candados en la base | OK. Los tres cierres por el sistema (titular, retén, cambio de sede) usan la misma regla de lectura válida; el sistema solo registra llegadas y la contingencia del retén que validó; lo que hizo el sistema no se cambia después. |
| 3 | Equipos | OK. Solo códigos de la lista fija; el comentario se limpia, se corta a 500 letras y se muestra como texto (nunca como HTML); solo agregar. |
| 4 | Datos personales | OK. El estado del celular no es ubicación; se ve en el tablero solo donde ya se ve la ubicación y en Personal → App, que es del administrador. |
| 5 | Dos personas a la vez | OK. El puesto se bloquea antes de cerrarlo; el segundo encuentra el puesto ya resuelto. |

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Qué se hizo | Estado |
|---|---|---|---|---|---|
| 81 | Dos archivos sin el formato oficial de Java. | Baja | Servidor y pruebas | Formato aplicado desde el filtro. | Cerrado |
| 82 | El retén en espera no tiene sede, así que su app no envía ubicación hasta que lo envían (D188). | — | App | La app de la F2.2 c debe volver a preguntar a `/inicio` cada pocos minutos durante el turno para enterarse del envío. | Cerrado en §5 (D192) |
| 83 | El estado del celular lo informa la propia app: un celular manipulado podría informar algo falso. | Baja | Consola | Es solo información para la base; no valida ni decide nada. | Aceptado |
| 84 | El arma en el relevo de equipos es un dato informativo (D51); no reemplaza el control de SUCAMEC. | — | Equipos | Fuera de alcance, como estaba decidido. | Aceptado |

## 5. F2.2, tercera parte: la app en el turno (ubicación, llegada y equipos) · 2026-12-10

**Qué se construyó** (D190 a D195). App de pruebas **0.2.0** (versión 2). El servidor no cambia en esta parte.

- **Envío de la ubicación durante el turno**, en primer plano y con la notificación fija «CECOM · Turno en curso». Empieza con la app a la vista (durante el turno o desde 10 minutos antes) y termina sola cuando el servidor dice que ya no hay turno o pasado el fin. Cada 2 minutos (lo dice el servidor), junto con el estado del celular.
- **Sin señal:** lo tomado se guarda en el celular (como máximo 2 000 ubicaciones y un día) y se envía solo al volver la señal. Se borra apenas llega, al vencer, al quitar la cuenta, si el celular deja de estar registrado o si el agente no acepta el aviso.
- **En espera** (por ejemplo, el retén al que todavía no envían): sin GPS y sin mantener despierto el celular; empieza solo cuando lo envían (cierra el hallazgo 82).
- **Avisos:** «Tu turno sigue: toca para continuar» si Android cerró la app, si el celular se reinició o si el envío no pudo empezar; «Tu turno empieza pronto» 9 minutos antes del próximo turno; «Llegada validada» cuando un envío valida la llegada solo; «Este celular ya no está registrado» si la base lo bloqueó (se borra todo en el acto).
- **«Reportar mi llegada»:** toma una ubicación de ese momento (hasta 25 segundos), la envía y muestra lo que decide el servidor.
- **Relevo de equipos:** marcar lo recibido y si recibe arma; antes de enviar se ve lo que irá como faltante.
- **Inicio:** tarjeta «Tu ubicación en el turno» con el estado (Enviando, En espera, Atención: sin conexión o sin GPS, Detenido, falta el permiso), el último envío y lo guardado por enviar.

**Lo que NO está todavía.** Reportes y asistencia con sonido (F2.3), ocurrencias y emergencia (F2.4), semana, horas y ayuda (F2.5). La app real (no la de pruebas) se reparte después de decidir Google Play o archivo (D170).

**Pruebas automáticas.**

| Prueba | Resultado |
|---|---|
| Lógica de la app en la PC (`herramientas/probar_logica_app.sh`) | 28 de 28. Nuevas: edad de cada ubicación con el reloj interno y sin edad si el celular se reinició; lotes de 50, las más antiguas primero, en orden aunque el celular se haya reiniciado; vencidas de más de un día; ubicaciones con números imposibles que no se guardan; intervalo entre 30 y 240 segundos; no guardar dos seguidas; ventana del turno (empieza 15 segundos después que el servidor y nunca con un turno terminado) y recordatorio de 9 minutos; faltantes del relevo de equipos; textos de cada respuesta de la llegada. |
| Pruebas de la app en GitHub | 40 de 40: las 28 de lógica y 12 de datos (`EnvioTest`: lo que se envía y se recibe en la F2.2, con los ejemplos de las pruebas del servidor). El registro del filtro ahora muestra este resumen. |
| Análisis de Android | 0 errores (en la primera revisión hubo 2, hallazgo 85). 18 avisos informativos: versión de Android de destino, uso del ajuste de batería (solo importa en Google Play), versiones más nuevas de librerías (las propone Dependabot), red local sin HTTPS solo en la app de pruebas (D165) y estilo. |
| Compilación y firma | La app de pruebas se firma con la llave nueva; el filtro comprueba la huella `89:57:74:F9…` antes de entregarla. |
| Los otros seis filtros | En verde. |

**Revisión de seguridad y lógica** (pedido del usuario: «revísalo bien»). Se revisó todo el código nuevo de la app, línea por línea, con los dos filtros de la revisión del proyecto.

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en el servidor | No aplica: el servidor no cambia. Las rutas de la app solo responden al celular registrado (§1 a §4). |
| 2 | Autenticación | OK. El secreto del celular está cifrado con una llave que no sale del equipo y viaja solo en la cabecera. Si el servidor ya no reconoce el celular, el envío borra en el acto el secreto y lo guardado (hallazgo 92). |
| 3 | Inyección | OK. Los envíos se arman como datos (JSON), nunca pegando texto; lo que muestra la app es texto, nunca HTML. |
| 4 | Geocerca y ubicación | OK. La app nunca decide ni mueve una ubicación: la envía tal cual, con su precisión (sin precisión, 9 999 m: baja confianza), la marca de simulada, la hora del celular y la edad medida con el reloj interno. Decide el servidor. |
| 5 | Bitácora | No aplica (servidor). |
| 6 | Excepciones | No aplica (consola). |
| 7 | Secretos | OK. Sin claves en el código; la app no escribe registros; la llave de firma es un secreto de GitHub (D186). |
| 8 | Datos personales | OK. Solo con el aviso aceptado y solo durante el turno (lo comprueban la app y el servidor); notificación fija mientras se usa la ubicación; lo guardado sin señal tiene límite y se borra (D191); sin copias en la nube; al no aceptar el aviso se detiene y se borra en el acto, sin carreras (hallazgo 87). |
| 9 | Transporte | OK. La app real solo acepta HTTPS; la de pruebas, la red local del modo Wi-Fi (D165). |
| 10 | Casos límite | OK: sin señal (se guarda), hora del celular cambiada (hora del servidor y reloj interno), reinicio y cierre por la marca (vigía), bloqueado a mitad de turno (se borra todo), aviso nuevo a mitad de turno (se detiene hasta responder), GPS apagado (estado en la consola), retén en espera (sin GPS), borde del inicio del turno (hallazgo 93). |
| 11 | Dependencias | OK. OSV-Scanner sin vulnerabilidades conocidas; versiones fijas. |
| 12 | Exportaciones | No aplica. |

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Qué se hizo | Estado |
|---|---|---|---|---|---|
| 85 | El análisis de Android detuvo el filtro: al dejar de escuchar el GPS no se manejaba la falta de permiso. Además, un aviso por una constante de Android 10. | Baja | Envío | Se maneja el error; la constante se justifica (antes de Android 10 no se usa). | Cerrado |
| 86 | Al cerrar el envío con una vuelta en camino (por ejemplo, esperando al servidor), esa vuelta podía volver a encender el GPS, volver a poner la notificación fija y el vigía después del cierre. | Alta | Envío | Marca de cierre; el GPS, la notificación y el vigía se tocan en el mismo hilo que el cierre, comprobando la marca. | Cerrado |
| 87 | Una ubicación tomada justo cuando el agente no aceptaba el aviso podía quedar guardada y enviarse en un turno siguiente. | Alta (regla 8) | Envío y pantalla | Un solo permiso de guardar que se cierra y vacía la cola bajo el mismo candado que el guardado. | Cerrado |
| 88 | Un error inesperado (memoria del celular llena, un dato imposible) detenía el envío en silencio, con la notificación como si siguiera; un dato imposible lo habría trabado un día entero. | Media | Envío y cola | La vuelta se reintenta al minuto; las ubicaciones con números imposibles no se guardan (nunca se corrigen). | Cerrado |
| 89 | El retén en espera mantenía el celular despierto todo el turno sin usar el GPS. | Media (batería) | Envío y vigía | En espera se suelta; el vigía despierta la siguiente vuelta. | Cerrado |
| 90 | La pantalla y el envío abrían la cola cada uno por su lado: dos escrituras a la vez podían chocar. | Media | Cola | Una sola cola por app. | Cerrado |
| 91 | Si el envío no podía empezar (la app dejó de estar a la vista en ese instante), nadie avisaba al agente; además, el vigía se cancelaba en cada cierre. | Media | Pantalla y envío | El vigía queda programado y avisa; solo se cancela al quitar la cuenta, perder el registro o no aceptar el aviso. | Cerrado |
| 92 | Con el celular bloqueado por la base (por ejemplo, robado), el envío solo se detenía: el secreto y las ubicaciones guardadas seguían en el celular hasta abrir la app. | Media (seguridad) | Envío | Se borran en el acto, como en la pantalla, con el aviso «Este celular ya no está registrado». | Cerrado |
| 93 | Por la pequeña diferencia entre relojes, la app podía empezar unos segundos antes que el servidor; este respondía «sin turno» y el envío se detenía sin avisar. | Media | Pantalla (`Horas.enTurno`) | La app empieza 15 segundos después de que el servidor abre el turno; el recordatorio suena 9 minutos antes. Prueba nueva. | Cerrado |
| 94 | Con datos viejos (sin señal), un turno ya terminado se mostraba como activo. | Baja | `Horas.enTurno` | Se compara con el fin del turno. Prueba nueva. | Cerrado |
| 95 | Una versión que el servidor ya no acepta seguía enviando. | Baja | Pantalla | Se detiene hasta actualizar. | Cerrado |
| 96 | El retén en espera veía «Reportar mi llegada» y esperaba 25 segundos para que le dijeran que no tiene puesto. | Baja | Pantalla | Oculto en espera. | Cerrado |
| 97 | Los lotes se ordenaban por el reloj interno (después de un reinicio se mezclaba el orden), y el número de cada ubicación se gastaba también en las no guardadas (saltos falsos para el servidor). | Baja | Cola y envío | Orden por número; el número solo se da a lo guardado. Prueba nueva. | Cerrado |
| 98 | La ubicación de la red podía guardarse antes que la del GPS en el mismo intervalo; recién encendido el GPS, la app decía «sin GPS». | Baja | Envío | Solo el GPS dispara el envío inmediato (la red es respaldo); un intervalo de gracia al encender. | Cerrado |
| 99 | El recordatorio del turno usaba la hora del celular: si el agente la cambiaba, se corría. | Baja | Vigía | Se cuenta con el reloj interno. | Cerrado |
| 100 | La edad de cada ubicación depende del número de arranque que informa Android (desde la versión 7). Si un celular no lo informara, sus ubicaciones llegarían sin edad y la llegada no se validaría sola (decide el operador). | Baja | Celular | Se comprueba en la prueba de campo. | Cerrado en §6 (funciona en el Xiaomi) |
| 101 | Gasto de batería con el GPS cada 2 minutos y el celular despierto todo el turno. | — | Envío | Se mide en la prueba de campo (D167, D192). | Abierto (campo) |
| 102 | Algunas marcas (Xiaomi entre ellas) cierran apps aunque Android las deje: el vigía avisa, pero el celular debe quedar configurado (Revisión del celular). | — | Celular | Se comprueba en la prueba de campo. | Abierto (campo) |

**Para la revisión legal (Ley 29733).** El texto del aviso debería decir que, sin señal, la ubicación se guarda en el celular hasta un día y se borra al enviarse; que la app muestra una notificación fija mientras usa la ubicación; y que avisa al agente cuando su turno sigue o está por empezar. La compensación de batería y datos a los agentes sigue pendiente.

**Prueba de campo que falta (la hace el usuario).** En la PC: instalar esta versión y encender el modo Wi-Fi; programar un turno para un agente ficticio en una sede de prueba con un pin en el lugar de la PC (el celular debe estar en el mismo Wi-Fi). En el Xiaomi: desinstalar la app de pruebas anterior (la llave cambió, D186), instalar la nueva, activarla con un código nuevo, aceptar el aviso y completar la revisión del celular. Revisar: que empiece sola al abrirla en el turno, la notificación fija, la llegada validada sola o con el botón, el relevo de equipos, el envío con el celular bloqueado en el bolsillo, el modo avión (se guarda y se envía al volver), el aviso después de cerrar la app a la fuerza y el gasto de batería.

**Esta revisión no reemplaza una auditoría independiente.** Antes de usar datos reales de personal, una persona técnica externa debe revisar la app y el servidor.

## 6. F2.2, cuarta parte: prueba de campo y agentes en el mapa · 2026-12-10

**Prueba de campo (primera parte), con el usuario.** Celular del usuario: Redmi Note 15 Pro (Xiaomi), Android 17, app de pruebas 0.2.0, en el Wi-Fi de su oficina (modo Wi-Fi de la PC). Agente ficticio con turno de día en una sede de prueba (S35 · PRUEBA APP (OFICINA)), cuyo punto el usuario puso en su oficina.

| Qué se probó | Resultado |
|---|---|
| Activar con DNI y código, aviso aceptado, revisión del celular | Bien. La consola reconoce el celular: «REDMI Note 15 Pro (Xiaomi 25100RA69G) · Android 17». |
| El envío empieza solo al abrir la app en el turno | Bien: «Enviando», cada 2 minutos, con la notificación fija «CECOM · Turno en curso». |
| La llegada se valida sola | Bien: 12:01:23, «por sistema (app)», a 10.1 m del punto con precisión ±13.2 m (fase 3: llegada tardía del turno de 07:00). Llegó la notificación «Llegada validada: estás a 10.1 m del punto». |
| Hora de la toma de cada ubicación | Bien: el celular informa su número de arranque, así que cada ubicación llega con la hora en que se tomó (cierra el hallazgo 100). |
| Relevo de equipos | Bien: 12:01:43, sin faltantes, sin arma, con comentario; en el tablero y en la bitácora. |
| Estado del celular en la consola | Bien: «GPS encendido · ubicación precisa · sin ahorro de batería · app 0.2.0-pruebas». |
| Celular bloqueado, sin Wi-Fi, app cerrada y batería | En curso (las hace el usuario). |

**Lo que se construyó después** (D196): los agentes con turno en el Mapa de la consola, que el usuario pidió al no verse en él. Ruta `GET /api/v1/mapa/agentes` (exige ver el mapa y ver ubicaciones). La última lectura de cada agente se busca solo dentro de su turno; el estado se calcula igual que en el tablero (el mismo código, con los pines de la sede). Cada consulta queda en `acceso_ubicacion_log` (recurso `MAPA_AGENTES`, una vez cada 30 minutos por persona). App de pruebas 0.2.1 con la corrección del hallazgo 103.

**Pruebas automáticas.**

| Prueba | Resultado |
|---|---|
| Java: 89 unitarias y 74 del sistema completo | Todas pasan. Nueva `AppUbicacionIT.mapaDeAgentes`: con turno y sin ubicación no aparece (se cuenta aparte); una ubicación de ayer nunca aparece; la del turno aparece tal como llegó (mismas coordenadas, precisión y distancia) y en puesto; la más nueva manda (a 400 m, fuera de rango); el retén en espera se ve sin sede ni distancia; la consulta queda registrada una sola vez; el operador y un supervisor de otra zona la ven; el televisor no (403) y sin sesión tampoco (401). |
| App: lógica y datos | 40 de 40. |
| Los otros filtros | En verde. |

**Revisión de seguridad del mapa de agentes.**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos | OK. El servidor exige ver el mapa y ver ubicaciones, y el servicio lo vuelve a comprobar. El televisor no lo ve. |
| 3 | Texto en pantalla | OK. Nombres y sedes entran como texto (nunca como HTML). |
| 4 | Ubicación | OK. Se muestra tal como llegó; tocar un agente no mueve una geocerca que se esté editando. |
| 8 | Datos personales | OK. Solo ubicaciones del turno en curso, sin recorridos; cada consulta queda registrada. **Revisión legal:** quién puede ver el punto del agente y el plazo del registro de consultas (hallazgo 55). |
| 11 | Dependencias | Sin librerías nuevas. |

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Qué se hizo | Estado |
|---|---|---|---|---|---|
| 103 | Después de validarse la llegada (o de enviar los equipos), la tarjeta del turno seguía diciendo «Tu llegada todavía no está registrada» hasta la siguiente actualización (hasta 90 segundos). Encontrado en la prueba de campo. | Baja | App | La tarjeta se actualiza en el acto (app 0.2.1). | Cerrado |
| 104 | La ayuda del Mapa decía que se veían los agentes, pero el mapa no los mostraba. | Baja | Consola | Construido (D196). | Cerrado |
| 105 | El tablero, para un agente sin lecturas en este turno, dice «última lectura hace N min» contando también lecturas de turnos anteriores (sin mostrar distancia ni punto). El mapa ya usa solo las del turno. | Baja | Tablero | Alinear el tablero con el mapa en una próxima parte. | Abierto |
| 106 | Instalado en la PC, el punto del agente quedaba tapado por el marcador de la sede: en su puesto, el agente está casi en el mismo punto (9 m en la prueba). Lo notó el usuario («no aparece el punto»). | Baja | Consola | Los agentes se dibujan encima de los marcadores de las sedes. | Cerrado |
| 107 | Con la llegada ya registrada, el inicio de la app seguía mostrando «Reportar mi llegada» (al tocarlo, el servidor respondía que ya estaba registrada). Tampoco tenía sentido para un titular cuyo puesto ya cubrió otro. Lo notó el usuario en la prueba de campo. | Baja | App y servidor | El servidor dice en el inicio de la app si falta llegar y si faltan los equipos; la app muestra cada botón solo cuando toca (D197, app 0.2.2, versión 0.10.2-F2.2e). | Cerrado |

**Botones según el servidor (D197), pruebas automáticas.** `AppUbicacionIT`: el titular ve «falta llegar» antes de llegar y «llegada registrada, faltan los equipos» después. `AppCoberturaIT`: el retén en espera no ve ningún botón; enviado, ve «falta llegar»; al llegar, «llegada registrada, faltan los equipos»; registrados los equipos, ya no los ve. App: `Botones` (lógica) y la lectura de los dos datos nuevos (si un servidor anterior no los manda, no se muestra ningún botón). Resultado en GitHub: Java 89 unitarias y 74 del sistema completo, app 42 de 42, los 7 filtros en verde. Instalada en la PC a las 13:16 (versión 0.10.2-F2.2e); el celular del usuario siguió enviando después del reinicio del servidor (en puesto, a 9 m).

## 7. F2.3: reportes y confirmación de asistencia en la app · 2026-12-10

**Lo construido** (D198 a D201; servidor 0.11.0-F2.3, app de pruebas 0.3.0):

- **Servidor.** Rutas `POST /api/app/v1/reportes` (`{uuid, horaCelular, edadMs}`) y `POST /api/app/v1/asistencia` (`{uuid, asistira, motivo, horaCelular}`). Usan las mismas reglas de la F1.7 que el Simulador. El inicio de la app trae `reportes` (las rondas que le tocan: solo en servicio, D141, y con el aviso aceptado, D173) y `asistencia` (la confirmación de su próximo turno: cuándo se abre, cuándo salta la alerta y su respuesta); cada envío de ubicaciones trae también `reportes`. Un reporte hecho a tiempo sin señal que llega con la ronda cerrada se guarda como «llegó tarde» (V28) y la consola lo muestra con la alarma (D198).
- **App.** Alarma de cada ronda (suena como despertador, aunque el celular esté en silencio, D199; vuelve a sonar cada minuto hasta el reporte o el cierre de la ronda); alarma de la confirmación (2 horas antes del turno y cada 15 minutos hasta la alerta, D200), aunque la app esté cerrada; «Enviar mi reporte» con una ubicación de ese momento; «Sí, asistiré» y «No asistiré» con motivo; reportes guardados sin señal; refresco cada hora (sin ubicación) y al encender el celular (D201); en la revisión del celular, el sonido de las alarmas y el volumen de alarma.

**Pruebas automáticas.**

| Prueba | Resultado |
|---|---|
| Java: 89 unitarias y 77 del sistema completo | Todas pasan. Nueva `AppReportesIT` (3 pruebas). **Reportes:** antes de llegar no le toca ninguna ronda; ya en servicio, sus rondas (10:00, 13:00, 16:00); antes de la ronda, «todavía no toca»; con una ubicación de ese momento dentro de la geocerca, aceptado (origen app y demora guardada) y el celular deja de sonar; repetirlo no duplica; fuera de la geocerca no vale; hecho a las 13:04 sin señal y llegado a las 13:16, «lo decide el operador», guardado como «llegó tarde» y mostrado con la alarma («lo hizo a las 13:04 sin señal; llegó a las 13:16») y con ⏱ en la tabla; sin hora comprobable no se trata como hecho a tiempo. **Asistencia:** su próximo turno, cuándo se abre (05:00) y la alerta (06:10); antes de abrirse no se puede; «sí»; «no» exige motivo y avisa al centro de control; empezado el turno ya no hay nada que confirmar. **Rutas:** sin registro, 401; sin el aviso aceptado no hay reportes (409) pero sí la confirmación; datos incompletos, 400; fuera de servicio, «no le toca»; el inicio trae la confirmación de mañana y ninguna ronda. `ReportesIT` (Simulador) sigue igual. |
| Base de datos: 552 | Todas pasan, con 6 nuevas de V28 («llegó tarde» nunca cuenta como aceptado; motivo y demora válidos). |
| App: 55 pruebas de lógica y datos | Todas pasan. Nuevas: cuándo suena cada alarma (`AgendaTest`) y lo que la app recibe, envía y guarda (`ReportesTest`). Análisis de Android sin errores. |
| Los otros filtros | En verde. |

**Revisión de seguridad (doble filtro) de la F2.3.**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos | OK. Las dos rutas solo responden al celular registrado y actúan sobre su propio agente (el agente nunca se elige desde el celular). La consola, con los permisos de siempre. |
| 2 | Autenticación | OK. La misma de la app (secreto del celular), con el límite de 120 pedidos por minuto por celular. |
| 3 | Inyección | OK. Consultas con parámetros; el motivo se limpia antes de guardarse; la consola muestra todo como texto. |
| 4 | Geocerca | OK. Decide el servidor con su hora y la ubicación de ese momento; la app nunca mueve una ubicación; lo que llega tarde no se acepta solo (D198). |
| 5 | Bitácora | OK. Reportes y respuestas en tablas de solo agregar; la atención de las alarmas y alertas va a la bitácora, como antes. |
| 6 | Excepciones | No aplica. |
| 7 | Secretos | OK. Nada nuevo. |
| 8 | Datos personales | OK. La confirmación no usa la ubicación (regla 8) y funciona sin el aviso aceptado (D173); los reportes, solo con el aviso aceptado y en servicio. El celular guarda solo horas (nada de ubicaciones) y lo borra al quitar la cuenta. |
| 9 | Transporte | Sin cambios: HTTPS en el servidor real; el modo Wi-Fi es solo para pruebas. |
| 10 | Casos límite | Revisados: sin señal, celular reiniciado, hora del celular cambiada, turno terminado, fuera de servicio, sin aviso, celular en silencio, volumen de alarma en cero, sin permiso de alarmas exactas. Ver hallazgos. |
| 11 | Dependencias | Sin librerías nuevas (alarmas y trabajos de Android). |
| 12 | Exportaciones | No aplica. |

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Qué se hizo | Estado |
|---|---|---|---|---|---|
| 108 | Si el celular se reinicia y no tiene internet, la app no sabe la hora del servidor y sus alarmas no suenan hasta que vuelva a conectarse. | Media | App | Aceptado en el diseño (§9.3, D201): al encender, la app vuelve a programarlas apenas hay internet; la consola tiene la alarma por reporte omitido y la alerta de los 50 minutos. | Aceptado |
| 109 | Una app alterada podría declarar una demora falsa para que un reporte parezca hecho antes. | Baja | Servidor | Lo que llega con la ronda cerrada nunca se acepta solo (decide el operador) y dentro de la ronda sigue exigiendo una ubicación dentro de la geocerca de ese momento. La comprobación de que la app es la oficial queda para la revisión de la F2.5. | Abierto |
| 110 | Un celular podría enviar muchos intentos rechazados en una misma ronda (cada uno queda guardado). | Baja | Servidor | Lo limita el tope de 120 pedidos por minuto por celular; la app oficial envía uno a la vez. Revisar un tope por ronda en la F2.5. | Abierto |
| 111 | Sin el permiso «Alarmas y recordatorios», las alarmas pueden sonar con minutos de retraso; sin volumen de alarma o con el sonido del canal apagado, no suenan. | Media | Celular | La revisión del celular lo marca y lleva al ajuste. Comprobarlo en cada marca en el campo (Xiaomi: «Inicio automático» y candado en recientes). | Abierto (prueba de campo) |
| 112 | **La app 0.3.0 se cerraba al abrirse** en el celular del usuario (Android 17). Causa: desde Android 14, programar un trabajo que espera internet exige el permiso de estado de la red; la app no lo declaraba y Android cortaba la app al cargar el inicio. Las pruebas automáticas no lo vieron porque corren fuera de un celular. Encontrado por el usuario el 10/12 a las 14:21. | Alta | App | App 0.3.1: se declara el permiso; un trabajo o una alarma que Android no deja programar ya no cierra la app (se avisa y se sigue); prueba nueva `ManifiestoTest` que revisa los permisos que exige Android. | Cerrado (confirmado en el celular: la 0.3.1 abre; activada a las 14:34) |
| 113 | La tarjeta del aviso en el inicio invitaba a responderlo otra vez: el usuario lo «aceptó» de nuevo tres veces el mismo día (12:48, 12:56 y 14:48), y cada vez queda un registro más. Pidió que el aviso salga solo la primera vez. | Baja | App | App 0.3.2 (D202): el aviso se abre solo si falta responder la versión vigente; con el aviso aceptado, en el inicio queda un enlace al final y la pantalla solo ofrece «Ya no acepto»; prueba nueva `RespuestaAvisoTest` (3 casos). | Cerrado (falta verlo en el celular) |
| 114 | **La alarma no sonó en modo vibrador** (Xiaomi Redmi Note 15 Pro, Android 17, 10/12 15:00): solo salió la notificación, aunque su canal era de alarma y la revisión del celular decía que todo estaba listo. Causa probable: el sistema de Xiaomi no toca el sonido de las notificaciones en vibrador (Android sí lo hace con un canal de alarma); la revisión no lo puede comprobar. | Alta | App | App 0.3.3 (D203): la propia app toca su sonido de alarma y vibra, por el volumen de alarma (que el vibrador no apaga), con un servicio en primer plano como los despertadores; sube el volumen al máximo mientras suena y lo devuelve; si Android no la deja, suena la notificación de antes. Botón «Probar la alarma» en la revisión. Pruebas nuevas: `VolumenAlarmaTest` (2) y `ManifiestoTest.laAlarmaSuenaComoDespertador`. | Cerrado (confirmado en el celular: con la 0.3.3, en vibrador, sonó fuerte) |

**Para la prueba del usuario** (en su celular, con la app 0.3.0): que la alarma de la ronda suene con la pantalla apagada y con la app cerrada desde recientes; enviar el reporte y verlo con ✔ en la consola; un reporte sin Wi-Fi que llegue después; la confirmación de asistencia («sí» y «no» con motivo) y verla en la consola.

**Resultados en el celular del usuario (10/12, Redmi Note 15 Pro, Android 17):**
- 14:34: activado con la app 0.3.1 (la 0.3.0 no abría, hallazgo 112). GPS preciso y sin ahorro de batería.
- 14:35: primer reporte desde la app, ronda de las 14:30: **aceptado** (✔ en la consola).
- 15:00: la alarma de la ronda llegó con la app cerrada y el celular en **vibrador**, pero **sin sonido** (solo la notificación; hallazgo 114). El reporte se envió y quedó **cumplido a las 15:00**; el mapa siguió recibiendo su ubicación.
- 15:32: con la app 0.3.3 y el celular en vibrador, **la alarma sonó fuerte** (lo confirmó el usuario: «sonó fuerte, está bien»).
- Quedan por hacer, cuando el usuario quiera: la confirmación de asistencia (suena a las 19:00 del 10/12 con los tiempos de prueba), un reporte sin Wi-Fi que llegue después y las 4 pruebas pendientes de la F2.2 (bloqueado, sin Wi-Fi, app cerrada, batería).

**Esta revisión no reemplaza una auditoría independiente.** Antes de usar datos reales de personal, una persona técnica externa debe revisar la app y el servidor, y el abogado, el texto del aviso y el uso de las alarmas (Ley 29733).

## 8. F2.4: ocurrencias con fotos y emergencia desde la app · 2026-12-10

**Lo construido** (D204 a D208; servidor 0.12.0-F2.4 con V29, app de pruebas 0.4.0):

- **Servidor.** Rutas `POST /api/app/v1/ocurrencias/{uuid}/fotos/{orden}` (el cuerpo es la foto, hasta 700 KB; el servidor la comprueba y la reescribe al llegar y la guarda en `ocurrencia_foto_subida`), `POST /api/app/v1/ocurrencias` (`{uuid, texto, fotos, horaCelular}`: junta las fotos en una sola operación; si falta alguna responde `FALTAN_FOTOS` con cuáles y no registra nada), `POST /api/app/v1/emergencia` (`{uuid, texto, horaCelular, ubicacion}`) y `POST /api/app/v1/emergencia/{uuid}/ubicacion`. Usan los mismos servicios de la F1.8 que el Simulador. El inicio de la app trae su emergencia más reciente (`RECIBIDA` o `ATENDIDA`, con la nota), sus ocurrencias de la semana con la respuesta, el teléfono de la central y cuántas fotos se aceptan. Límite: 5 emergencias en 10 minutos por agente y 9 fotos esperando.
- **Consola.** La barra roja muestra dónde está el agente (hora, precisión, distancia a su sede) y «Ver en el mapa» (un punto rojo con su círculo de precisión), solo a quien puede ver ubicaciones; queda en el registro de accesos (`EMERGENCIAS`). Configuración: el teléfono de la central (texto validado: solo números).
- **App.** Botón rojo «EMERGENCIA» siempre a la vista; la confirmación es el segundo toque; en turno va con la ubicación de ese momento y fuera de turno el agente elige (D204); sale enseguida con la última ubicación que el celular ya tenía (si es de los últimos 2 minutos) y la nueva se envía después si es mejor; sin señal reintenta cada 5 segundos y, guardada, en el fondo hasta 30 minutos; «Llamar a la central» abre el teléfono con el número marcado. Ocurrencia con hasta 3 fotos de la cámara del sistema (sin permiso de cámara: la cámara deja la foto en una carpeta que solo se comparte con ella), achicadas a 1600 píxeles y menos de 650 KB; sin señal todo queda en el celular y se envía solo. Al quitar la cuenta o perder el registro se borran las fotos guardadas.

**Pruebas automáticas.**

| Prueba | Resultado |
|---|---|
| Java: 89 unitarias y 81 del sistema completo | Todas pasan, SpotBugs sin hallazgos. Nueva `AppOcurrenciasYEmergenciaIT` (4 pruebas). **Ocurrencia:** cada foto en su envío; si falta una, `FALTAN_FOTOS` y no se registra nada; con todas, se juntan en una sola operación y se borran las que esperaban; los reintentos no duplican; foto dañada (`FOTO_INVALIDA`), de más (`FOTOS_DE_MAS`), texto corto, foto de otro agente (`FOTO_AJENA`) y más de 9 esperando (`DEMASIADAS_FOTOS`) no entran; la respuesta del centro de control aparece en su inicio y cada agente ve solo lo suyo. **Emergencia:** llega sin el aviso aceptado y fuera de turno; su ubicación se guarda aparte (no en las del turno) marcada «fuera de turno»; una mejor se agrega; el reintento no crea otra; pulsar otra vez no crea otra alarma y su ubicación va a la que suena; la consola la muestra y lo anota en el registro de accesos; el agente ve «Atendida» con la nota; la sexta en 10 minutos se rechaza. **En turno:** su ubicación queda marcada como del turno. **Teléfono de la central:** solo números, solo el administrador, la app lo recibe y vacío quita el botón. `EmergenciaIT` (F1.8) actualizada: el panel puede llevar la ubicación (D204), nunca DNI ni celular. |
| Base de datos: 565 | Todas pasan, con 13 nuevas de V29 (fotos que esperan: una por orden, tamaño coherente, hasta la 5, la app las borra; ubicación de la emergencia: se guarda aparte, nadie la cambia, ni el dueño de la base, no se borra antes de su plazo y sí después, latitud imposible rechazada, el respaldo la lee; teléfono de la central vacío al inicio). |
| App: 73 pruebas de lógica y datos | Todas pasan. Nuevas: cómo se achica una foto y qué pasa con la ubicación de la emergencia (`OcurrenciaYEmergenciaTest`), lo que la app recibe, envía y guarda sin señal (`OcurrenciasTest`) y el proveedor de fotos del manifiesto (`ManifiestoTest`). Análisis de Android sin errores. La app compiló a la primera; un primer intento de los filtros falló por un corte al descargar una herramienta de Kotlin (no por el código) y el siguiente pasó. |
| Los otros filtros | En verde. |

**Revisión de seguridad (doble filtro) de la F2.4.**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos | OK. Las rutas solo responden al celular registrado y actúan sobre su propio agente. Una foto subida queda atada a su agente: otro agente no la puede tapar ni juntar (`FOTO_AJENA`); la ubicación nueva solo se agrega a una emergencia del mismo agente. En la consola, la emergencia la ven quienes tienen `PULSO_VER` y su ubicación solo quienes además pueden ver ubicaciones (`TELEMETRIA_VER`); el teléfono de la central lo cambia solo el administrador. |
| 2 | Autenticación | OK. El secreto del celular de siempre, con 120 pedidos por minuto; además 5 emergencias en 10 minutos (D206) y 9 fotos esperando por agente. |
| 3 | Inyección | OK. Consultas con parámetros; textos limpiados antes de guardar; la consola muestra todo como texto. Ninguna foto se guarda ni se muestra tal como llegó: se reescribe (D156). |
| 4 | Geocerca | OK. La ubicación de la emergencia se guarda tal como llegó (regla 2) y aparte: no valida llegadas ni reportes ni aparece en el mapa de agentes. |
| 5 | Bitácora | OK. Emergencias y ocurrencias en tablas de solo agregar; la ubicación de la emergencia, de solo agregar (ni el dueño de la base la cambia) y con candado de retención; la ocurrencia de la app queda con `origen: APP`; el cambio del teléfono, con el valor de antes. |
| 6 | Excepciones | No aplica. |
| 7 | Secretos | OK. Nada nuevo; el teléfono de la central no es un secreto. |
| 8 | Datos personales | OK, con revisión legal pendiente. Fuera de turno la ubicación va solo si el agente la elige en ese momento, una sola vez (D204); se borra a los 90 días (piso en la base); cada consulta en la consola queda registrada. Las fotos llegan sin datos ocultos y se vacían a los 90 días (D156); en el celular, solo hasta que llegan (y se borran al quitar la cuenta). La ocurrencia no usa la ubicación. |
| 9 | Transporte | Sin cambios: HTTPS en el servidor real; el modo Wi-Fi es solo para pruebas. |
| 10 | Casos límite | Revisados: sin señal (se guarda y se reintenta), app cerrada a medio envío (sigue el envío de fondo), reintentos (el número de la emergencia y de la ocurrencia evita duplicados), pulsar otra vez (una sola alarma), foto que el servidor ya borró a las 24 horas (`FALTAN_FOTOS` y se vuelve a enviar), foto dañada o de más, sin app de cámara, sin permiso de ubicación, GPS que no responde (30 segundos), fuera de turno, sin aviso aceptado, emergencia atendida con la app abierta. |
| 11 | Dependencias | Sin librerías nuevas (la cámara del sistema y el proveedor de archivos de AndroidX, que ya estaba). |
| 12 | Exportaciones | No aplica. |

**Hallazgos.**

| # | Hallazgo | Severidad | Dónde | Qué se hizo | Estado |
|---|---|---|---|---|---|
| 115 | Una emergencia que sale tarde (sin señal, hasta 30 minutos) aparece en la consola con la hora en que llegó; la hora en que el agente la pulsó queda guardada pero la barra no la muestra. | Media | Consola | Se guarda la hora del celular (regla 4). Mostrar «la pulsó a las HH:MM» en la barra roja: para la F2.5. Después de 30 minutos ya no se envía (D208). | Cerrado en la F2.5 (§9) |
| 116 | El servidor no puede comprobar que el agente eligió enviar su ubicación fuera de turno: lo decide la app. | Baja | Servidor | Es su propia ubicación y solo con una emergencia que él envió; queda marcada como «fuera de turno» en la base y en la consola. Para la revisión legal. | Aceptado |
| 117 | Mientras no llegan, las fotos de una ocurrencia quedan en la carpeta privada de la app (hasta 7 días). | Baja | App | Solo la app las lee; se borran al llegar, al quitar la cuenta o al perder el registro. | Aceptado |
| 118 | Las fotos que esperan a su ocurrencia ocupan la base hasta 24 horas (como máximo 9 por agente, de menos de 650 KB). | Baja | Servidor | Se borran solas a las 24 horas; el límite de 9 por agente evita que un celular llene la base. | Aceptado |

**Para la prueba del usuario** (en su celular, con la app 0.4.0): una ocurrencia con 2 fotos (verla en la consola y responderla, y ver «Respondida» en la app); una emergencia en turno (con ubicación) y otra fuera de turno eligiendo con y sin ubicación; verla en la barra roja con «Ver en el mapa» y atenderla (ver «Atendida» en la app); una ocurrencia sin Wi-Fi que llegue después; poner el número de la central y probar «Llamar a la central».

**Resultados en el celular del usuario (10/12, Redmi Note 15 Pro, Android 17):**
- 16:22: servidor 0.12.0-F2.4 instalado en la PC; 16:24, modo Wi-Fi encendido. 16:26: app 0.4.0 instalada encima de la 0.3.3, sin perder el registro.
- 16:27: **emergencia en turno desde la app**: llegó con la ubicación que envió la app (precisión 17 m, marcada «en turno»); atendida en la consola a las 16:28. También probó la emergencia del Simulador (16:29), atendida.
- 16:29: el usuario dio su visto bueno para pasar la F2.4 a `main` («Sí, pasa a la F2.4»).
- Quedan por probar, cuando el usuario quiera: la ocurrencia con 2 fotos (y «Respondida» en la app), la emergencia fuera de turno con y sin ubicación (después de las 19:00), la ocurrencia sin Wi-Fi y el teléfono de la central. Si algo falla, se corrige en una rama nueva y pasa a `main` con su visto bueno.

**Esta revisión no reemplaza una auditoría independiente.** Antes de usar datos reales de personal, una persona técnica externa debe revisar la app y el servidor, y el abogado, el texto del aviso (la ubicación fuera de turno, D204) y las fotos de terceros (D156) (Ley 29733).

## 9. F2.5: mi semana, mis horas y la ayuda en la app · 2026-12-10

**Lo construido** (D209 a D211; servidor 0.13.0-F2.5, sin cambios en la base; app de pruebas 0.5.0):

- **Servidor.** `GET /api/app/v1/semana`: la programación del agente desde el día operativo de este momento (de madrugada, el turno de noche que está trabajando) hasta hoy más 7 días: turno con sede, dirección y horario, retén de su zona, días libres, feriados o «Sin programar». `GET /api/app/v1/horas`: su mes en curso del 1 a hoy, semana por semana, con el **mismo cálculo del tareo**, que ahora puede leer solo a una persona (las consultas del tareo aceptan el agente; el tareo de la consola no cambia), 12 horas normales por día trabajado y las extras de sus dobles turnos. El agente ve el nombre exacto de su propio día y si un día fue corregido, sin quién ni por qué.
- **Consola.** Una emergencia que salió tarde muestra «La pulsó a las HH:MM según su celular» (barra roja y «Reportes y alertas»), si llegó entre 2 y 40 minutos después (hallazgo 115).
- **App.** En el inicio, **«Mi semana»** y **«Mis horas»**; en cada pantalla, **«¿Cómo se usa esta pantalla?»** con para qué sirve y los pasos. Lo leído queda solo en la memoria de la app y se borra al quitar la cuenta o perder el registro.

**Pruebas automáticas.**

| Prueba | Resultado |
|---|---|
| Java: 93 unitarias y 85 del sistema completo | Todas pasan, SpotBugs sin hallazgos. Nueva `AppSemanaYHorasIT` (4 pruebas). **Mi semana:** del lunes al lunes siguiente con turno de día (sede y horario), descanso, permiso, retén de noche (su zona, sin sede), feriado libre (con su nombre), descanso médico, sin programar y vacaciones; el día 8 no aparece; de madrugada empieza en el turno de noche de ayer; no sale a quién cubre ni el motivo de quien programa; el otro agente ve solo lo suyo. **Mis horas:** agosto de 2025 en 4 semanas (la de hoy primero), ingreso 07:02 y salida 19:04 (cuando llegó su relevo), salida estimada sin relevo, falta, descanso, descanso médico y un día corregido a trabajado; 4 días, 48 horas; sin el motivo ni el nombre de quien corrigió; el otro agente ve solo su noche. **Rutas:** responden solo al celular registrado (sin secreto, con un secreto falso o con la sesión de la consola: 401) y sin DNI. **Emergencia tardía:** la que se pulsó 10 minutos antes muestra la hora; la que llegó enseguida, no. `TareoIT` sigue igual: el tareo de la consola no cambió. Unitarias nuevas: `ServicioAppHorasTest` (semanas, totales, 12 horas por día, el primer día del mes) y `PulsadaTest` (de 2 a 40 minutos). |
| Base de datos: 565 | Todas pasan (sin cambios en la base). |
| App: 81 pruebas de lógica y datos (86 con la app 0.5.1) | Todas pasan. Nuevas: `SemanaYHorasTextosTest` (títulos de cada día, semana y mes, el detalle de cada día de horas, el resumen del mes y que las 16 pantallas tienen su ayuda) y `SemanaYHorasTest` (lo que la app lee de «Mi semana» y «Mis horas», y que algo roto no la cierra). Análisis de Android sin errores. |
| Los otros filtros | En verde. |

**Revisión de seguridad (doble filtro) de la F2.5.**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos | OK. Las dos rutas solo responden al celular registrado y usan siempre el agente de su secreto: no reciben un número de agente, así que nadie puede pedir lo de otro. La sesión de la consola no las abre. La hora de la emergencia tardía sale en el mismo panel, con el mismo permiso. |
| 2 | Autenticación | OK. El secreto del celular de siempre, con 120 pedidos por minuto. Solo lectura. |
| 3 | Inyección | OK. Consultas con parámetros (el agente va como número); la app muestra los textos como texto y la consola con `textContent`. |
| 4 | Geocerca | No aplica: estas rutas no usan ubicaciones. La hora «según su celular» es solo informativa; el sistema sigue decidiendo con la hora del servidor (regla 4). |
| 5 | Bitácora | No aplica: no se escribe nada. |
| 6 | Excepciones | No aplica. |
| 7 | Secretos | OK. Nada nuevo. |
| 8 | Datos personales | OK, con revisión legal pendiente. Cada agente ve solo su programación y su tareo; nunca nombres de otras personas, motivos ni quién corrigió. Ve el nombre exacto de su propio día (incluido «Descanso médico», un dato de salud suyo) en su celular registrado (hallazgo 121). La app no guarda estos datos en el celular. |
| 9 | Transporte | Sin cambios: HTTPS en el servidor real; el modo Wi-Fi es solo para pruebas. |
| 10 | Casos límite | OK. Sin programación («Sin programar»), de madrugada (empieza en el turno de noche que está trabajando), el día 1 del mes (solo ese día), dos turnos el mismo día (manda el puesto sobre el retén, como en el tareo), un día corregido, la hora del celular adelantada o increíble (no se muestra). |
| 11 | Dependencias | Sin cambios. |
| 12 | Exportaciones | No aplica. |

**Hallazgos de la F2.5:**

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 119 | «Mis horas» calcula el mes del agente en cada consulta; la hora de salida necesita leer las llegadas de todas las sedes del mes. | Baja | Servidor | Las demás consultas leen solo a ese agente; el tope de 120 pedidos por minuto por celular y el botón «Actualizar» (sin lectura automática) lo mantienen bajo. Revisar con los 140 agentes en el servidor real. | Aceptado |
| 120 | «La pulsó a las…» usa la hora del celular, que el agente puede cambiar. | Baja | Consola | Dice «según su celular», no se muestra si es posterior a la llegada o más de 40 minutos antes, y no decide nada. | Aceptado |
| 121 | El agente ve «Descanso médico» en su celular (dato de salud suyo). | Baja | App | Es su propio dato, en su celular registrado; la consola sigue sin distinguirlo para quien no corrige el tareo (D116). Para la revisión legal. | Aceptado (revisión legal) |
| 122 | En modo oscuro (su Xiaomi), los botones de la app se confundían: principal, secundario y enlaces eran todos azules sobre fondo oscuro. | Media | App | D212, app 0.5.1: pantallas siempre claras y cada tipo de botón de un color distinto; `PaletaTest` revisa el contraste (WCAG 2) y que el tema no siga el modo oscuro. | Corregido (falta que el usuario lo vea) |
| 123 | Sin señal, la pantalla de la emergencia decía «Tu ubicación se envió» aunque la emergencia todavía no había salido. | Media | App | App 0.5.1: «Tu ubicación irá con la emergencia» hasta que llega y «se envió» cuando el centro de control la recibe (también si la envió el envío de fondo); si llega una ubicación mejor mientras espera, se muestra su precisión. Prueba en `PaletaTest`. | Corregido (falta que el usuario lo vea) |

**Resultados en el celular del usuario (10/12):**
- 17:09: con la app 0.5.0, emergencia con el Wi-Fi apagado: «Sin señal: se sigue intentando», pero decía «Tu ubicación se envió (precisión ±25 m)» (hallazgo 123). El celular está en modo oscuro: el usuario no distinguía los botones y pidió pantallas blancas o colores distintos (hallazgo 122). Ambos corregidos en la app 0.5.1 (servidor sin cambios).

**Para la prueba del usuario** (en su celular, con la app 0.5.1): abrir «Mi semana» (hoy y mañana con turno de día en S35; los demás días, «Sin programar») y «Mis horas» (diciembre del 1 a hoy); abrir «¿Cómo se usa esta pantalla?» en varias pantallas; y, si quiere, una emergencia sin Wi-Fi que llegue unos minutos después para ver «La pulsó a las…» en la consola.

**Esta revisión no reemplaza una auditoría independiente.** La revisión de seguridad de toda la F2 está en el §10. Antes de usar datos reales de personal faltan la revisión de una persona técnica externa y la del abogado (Ley 29733: el aviso, la ubicación fuera de turno, las fotos de terceros y el dato de descanso médico en la app).

## 10. Revisión de seguridad de toda la F2 (servidor del celular y app Android) · 2026-12-10

**Qué se revisó.** Todo lo construido en la F2 (F2.1 a F2.5): las rutas del celular (`/api/app/v1/**`) y su filtro, la activación y el secreto, las ubicaciones, la llegada y los equipos, los reportes y la asistencia, las ocurrencias con fotos, la emergencia, «Mi semana» y «Mis horas», las pantallas de la consola que muestran datos de la app, la base (V25 a V30) y la app Android completa (manifiesto, guardado del secreto, colas, envíos de fondo, alarmas y el filtro de compilación). Lo nuevo de esta revisión está en la rama `f2.5-semana` (servidor 0.13.0-F2.5 con la V30, app de pruebas 0.5.2).

**Pruebas automáticas** (filtros de GitHub del commit 2076620):

| Prueba | Resultado |
|---|---|
| Java: 94 unitarias y 90 del sistema completo | Todas pasan, SpotBugs sin hallazgos. Nueva `RevisionF2IT` (4 pruebas): **tope de reportes** (20 en 15 minutos: el 21.º recibe «espera» y otro agente no se ve afectado), **tope de ocurrencias** (10 por hora: la 11.ª recibe «espera»; repetir una que ya llegó sigue diciendo «ya registrada»), **fotos de la app** (una de 2100 px de lado no se abre; una de 1600 × 1200 se recibe) y **tablero con solo las lecturas del turno** (una lectura de hace 13 horas da «Sin señal» sin minutos; una del turno, «En su puesto»). `RetencionIT` suma los intentos de activación (se borra el de hace 100 días, queda el de hace 5 y la base no deja borrarlo directamente). `ProhibicionesTest` revisa también el código de la app (regla 2). |
| Base de datos: 569 | Todas pasan; el respaldo se restaura idéntico. Nuevas de la V30: no se puede cambiar un intento, no se puede borrar uno de menos de 90 días (tampoco la aplicación), sí uno vencido, y el índice por hora. |
| App: 87 pruebas de lógica y datos | Todas pasan, sin avisos del compilador; análisis de Android sin errores. Nuevas: `PaletaTest` (colores y contraste, app 0.5.1) y la emergencia que no se pierde si el servidor pide esperar (app 0.5.2). La lista de huellas comprobó los 343 paquetes descargados. |
| Los otros filtros | En verde (seguridad, instalación con Docker, instalador de Windows y prototipo). |

**Doble filtro, los 12 puntos, para toda la F2:**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos | OK. Cada ruta del celular usa siempre el agente de su secreto, nunca un número que mande el celular; un agente no puede leer ni escribir lo de otro (probado en cada `App*IT` y en `RevisionF2IT`). La sesión de la consola no abre las rutas del celular y el secreto del celular no abre la consola. En la consola, lo que viene de la app (ubicaciones, ocurrencias, emergencias, celulares) sigue los permisos y zonas de la F1. |
| 2 | Autenticación | OK. Código de activación de un solo uso, guardado con BCrypt, 5 intentos por código y 30 fallidos por dirección en 10 minutos, con la misma demora si el código no existe. Secreto de 256 bits; la base guarda solo su huella SHA-256; se revoca al dar de baja o bloquear el celular y vence por inactividad. En el celular, el secreto va cifrado con una llave del almacén de llaves de Android (AES-GCM) y la app no permite copias de seguridad. Tope de 120 pedidos por minuto por celular, de 20 reportes en 15 minutos y de 10 ocurrencias por hora (hallazgos 110 y 126). Tope de 30 secretos falsos por dirección en 10 minutos (hallazgo 131, D225). |
| 3 | Inyección | OK. Todas las consultas con parámetros; la consola muestra los textos de la app con `textContent`; las fotos se vuelven a escribir en el servidor (se quita todo lo que no es la imagen). Cuerpos de hasta 1 MiB. |
| 4 | Geocerca | OK. La llegada y «en su puesto» las calcula el servidor con sus reglas de precisión; la app no decide. Ninguna parte mueve ni corrige una ubicación: ahora una prueba automática lo revisa también en el código de la app (hallazgo 128). Se guarda la hora del celular, la de la toma y la de llegada al servidor; el tablero usa solo las lecturas de este turno (hallazgo 105). |
| 5 | Bitácora | OK. Sigue de solo agregar. Lo que hace la app (activación, llegada, equipos, reportes, ocurrencias, emergencias y su atención) deja su registro; el borrado de intentos de activación vencidos también. |
| 6 | Excepciones | OK. La llegada fuera de la geocerca no se valida sola: el operador la autoriza con motivo escrito (F2.2). Sin cambios en esta revisión. |
| 7 | Secretos | OK. Ninguna clave en el código ni en el repositorio público (filtro de secretos en verde); la llave de la app de pruebas es un secreto del repositorio (D186). La app no escribe el secreto en ningún registro. |
| 8 | Datos personales | OK, con revisión legal pendiente. Aviso de ubicación aceptado y guardado (fecha y versión del texto); envío de ubicación solo en el turno; retención y borrado de ubicaciones, fotos y, desde ahora, de los intentos de activación con su dirección de red (90 días, hallazgo 124); quién mira ubicaciones queda en el registro de accesos (también el mapa de agentes). Abiertos para el abogado: el aviso, la ubicación de la emergencia fuera de turno (116), las fotos con terceros (117) y el dato de descanso médico en la app (121). |
| 9 | Transporte y respaldo | OK en el diseño, pendiente en el despliegue. La app de entrega solo habla HTTPS; la de pruebas permite HTTP solo para el modo Wi-Fi de la oficina. El respaldo se restaura en cada filtro de la base (copia idéntica). |
| 10 | Casos límite | OK. Sin señal (todo queda en el celular y sale solo: ubicaciones, reportes, ocurrencias y la emergencia, que ahora tampoco se pierde si el servidor pide esperar, hallazgo 125), reloj del celular cambiado (manda la hora del servidor), celular reiniciado, celular bloqueado a mitad de turno (borra todo), retén sin sede, dos turnos el mismo día, mes que empieza. Abiertos de campo: 101, 102 y 111. |
| 11 | Dependencias | OK con pendiente. Versiones fijas. Las del servidor, sin vulnerabilidades conocidas (OSV). Las de la app, ahora comprobadas por su huella (343 paquetes) y revisadas por OSV (hallazgo 129): 10 conocidas, todas en herramientas de compilación o de pruebas que no van dentro de la app (hallazgo 130). |
| 12 | Exportaciones | No aplica: la F2 no agrega exportaciones. |

**Hallazgos de esta revisión** (y cierre de los abiertos de la F2):

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 105 | El tablero, para un agente sin lecturas en este turno, contaba «última lectura hace N min» con lecturas de turnos anteriores. | Baja | Servidor | Solo cuentan las lecturas tomadas y recibidas en este turno (desde 10 minutos antes del inicio). `RevisionF2IT`: una lectura de hace 13 horas da «Sin señal». | Cerrado |
| 109 | Una app alterada podría declarar una demora falsa para que un reporte parezca hecho antes. | Baja | Servidor | Sin servicios de Google no hay comprobación de que la app es la oficial (D169). Lo que llega con la ronda cerrada nunca se acepta solo (decide el operador) y dentro de la ronda se exige una ubicación dentro de la geocerca de ese momento. | Aceptado |
| 110 | Un celular podía enviar muchos reportes rechazados en una misma ronda (cada uno queda guardado). | Baja | Servidor | Tope de 20 reportes por agente en 15 minutos; al pasarlo, «espera» (429) y la app guarda el reporte y lo envía después. `RevisionF2IT`. | Cerrado |
| 124 | Los intentos de activación (con la dirección de red del celular) se guardaban para siempre: la base no dejaba borrarlos. | Media (regla 8) | Base y servidor | V30: la tarea de retención los borra a los 90 días (cada hora); la base no deja cambiar ninguno ni borrar uno más nuevo; el borrado queda en la bitácora. 4 pruebas nuevas en `probar_bd.py` y una en `RetencionIT`. | Corregido |
| 125 | Si el servidor contestaba «espera un minuto» (429, tope de 120 pedidos por minuto del celular) a una emergencia, la app la daba por rechazada y no la volvía a intentar; lo mismo su ubicación mejor. | Media | App | App 0.5.2: con ese código se sigue intentando, igual que sin señal; la sexta emergencia en 10 minutos (D206) sigue siendo un rechazo con «llama a la central». Pruebas `unaEmergenciaNoSePierdeSiElServidorPideEsperar` (app) y `CodigosDeLaAppTest` (el código es el mismo en el servidor y en la app). Muy improbable con la app normal (no se acerca a 120 pedidos por minuto). | Corregido |
| 126 | Sin tope de ocurrencias: un celular (o una app alterada) podía llenar la consola de ocurrencias con fotos. | Media | Servidor | Tope de 10 por agente por hora; la siguiente recibe «espera» (429) y la app la guarda y la envía sola después. La emergencia conserva su propio límite (5 en 10 minutos, D206). `RevisionF2IT`. | Corregido |
| 127 | El servidor abría fotos de la app de hasta 4096 píxeles por lado (unos 64 MB de memoria cada una), aunque la app las manda de 1600. | Baja | Servidor | Las fotos de la app se abren solo hasta 2048 px por lado (unos 16 MB); las medidas se miran antes de abrirlas. `RevisionF2IT`. | Corregido |
| 128 | La regla 2 (nunca mover una ubicación) tenía prueba automática en el servidor, pero no en el código de la app. | Baja | App | `ProhibicionesTest` revisa también el código Kotlin de la app. | Corregido |
| 129 | Las dependencias de la app no se comprobaban por su huella ni se revisaban contra vulnerabilidades conocidas. | Media | Filtro de la app | Lista de huellas `app-android/gradle/verification-metadata.xml`: si un paquete descargado no coincide, el filtro se detiene. La revisión OSV incluye las dependencias de la app (informativa). | Corregido |
| 130 | OSV encontró 10 vulnerabilidades conocidas (1 crítica, 4 altas, 5 medias) en 9 paquetes: los que usa el Android Gradle Plugin 9.5.3 para compilar (Bouncy Castle, Guava, jose4j, jdom2, commons-lang3, httpclient, plugin de Kotlin 2.2.10) y org.json de las pruebas. Ninguno va dentro de la app: se revisó la app compilada y no contiene ninguno (las 3 referencias a `org.json` son del propio Android). | Baja | Compilación | Solo corren en la máquina de GitHub, con nuestro propio código. Antes del despliegue: actualizar el Android Gradle Plugin cuando traiga esos paquetes corregidos (el plugin de Kotlin solo tiene corrección en una versión beta) y subir org.json de las pruebas (regenerando la lista de huellas). | Pendiente (antes del despliegue) |
| 131 | Los pedidos con un secreto falso no tienen tope por dirección de red (el tope de 120 por minuto es por celular registrado). | Baja | Servidor | Cada pedido falso cuesta una consulta corta por la huella del secreto; adivinar un secreto de 256 bits no es posible. En el despliegue: tope por dirección en el proxy HTTPS y vigilar sus registros. | Hecho en el servidor (D225, rama `f1.11-dominio-app`): 30 secretos falsos por dirección en 10 minutos; después, 429 hasta que termine la ventana. El Caddy estándar no trae tope por dirección |
| 132 | En el modo Wi-Fi de pruebas, la puerta no pasa la dirección del celular: todos los celulares cuentan como uno para el tope de 30 códigos fallidos en 10 minutos. | Baja | PC de pruebas | Solo en el modo de pruebas; con el servidor real, el proxy HTTPS pasa la dirección. Si se bloquea en una prueba, esperar 10 minutos. | Aceptado |
| 133 | La app de entrega no se reduce ni se ofusca (R8 apagado). | Baja | App | En el despliegue: encender R8 con sus reglas y probar la app completa en un celular. No es una protección fuerte (el servidor decide todo), pero dificulta alterar la app. | Hecho en la app 0.6.0 (rama `f1.11-dominio-app`, D224); falta probarla completa en el celular |

**Siguen abiertos de la F2:** 101 (batería), 102 (marcas que cierran apps) y 111 (permiso de alarmas exactas por marca), que se prueban en campo con varios celulares; 108, 116 a 121 y 83, aceptados (ver §4, §7 a §9).

**Qué se corrigió en esta revisión:** 105, 110, 124 a 129 (servidor 0.13.0-F2.5 con la V30 y app de pruebas 0.5.2).

**Qué queda pendiente:** 130, 131 y 133 antes del despliegue; las pruebas de campo de 101, 102 y 111; la revisión legal (Ley 29733 y D.S. 016-2024-JUS: el aviso de ubicación, los 90 días de los intentos y los plazos de retención, la ubicación de la emergencia fuera de turno, las fotos con terceros y el dato de descanso médico en la app).

**Qué debe revisar una persona técnica externa:** el filtro de las rutas del celular y la activación (`FiltroAgenteApp`, `ServicioAppSesion`, `ServicioAppIngreso`) con pruebas de intrusión; el guardado del secreto en el celular (`Almacen` y `Cifrado`, con el almacén de llaves de Android); el procesamiento de fotos (`Fotos`) con imágenes malformadas; los permisos de la base (V25 a V30) y la tarea de retención; la configuración del proxy HTTPS, sus topes y sus registros en el servidor real; y la lista de dependencias (hallazgos 129 y 130).

**¿Lista para datos reales?** No hay hallazgos críticos ni altos abiertos. Aun así, **todavía no**: faltan el despliegue con HTTPS, los pendientes 130, 131 y 133, la revisión técnica externa y la del abogado. Hasta entonces, en la PC de pruebas siguen solo datos ficticios.

**Instalado en la PC** (10/12, 17:58): servidor con la V30 y modo Wi-Fi encendido; la app 0.5.2 está en la página de descarga.

**Para la prueba del usuario** (en su celular): instalar la app 0.5.2 encima de la 0.5.1 desde la página de descarga del modo Wi-Fi, abrirla y ver que todo sigue igual (inicio, «Mi semana», «Mis horas»). Si quiere, una ocurrencia con el Wi-Fi apagado: ahora dice «Tu ocurrencia quedó guardada en el celular y se enviará sola» y llega sola al volver el Wi-Fi.

**Esta revisión no reemplaza una auditoría independiente.**
