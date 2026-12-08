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

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 31 | No existía la ruta por la que el celular se identifica (F1.7). | — | F2 | Construida en esta parte. | **Corregido** |
| 57 | La tabla de intentos de activación guarda la dirección de red de cada intento y no tiene plazo de borrado. | Baja | Retención | Definir el plazo con la revisión legal y agregarlo a la tarea de borrado. | Abierto (legal) |
| 58 | La app Android no existe todavía: las rutas se probaron con peticiones directas. | — | F2.1 | Segunda parte de la F2.1. | Planificado |
| 59 | El código viaja del administrador al agente por un medio que el sistema no controla (en persona, llamada, mensaje). Quien lo vea y sepa el DNI puede registrar **su** celular a nombre del agente mientras el código valga. | Media | Operación | Ya hay: un solo uso, 24 horas, 5 intentos, y la consola muestra el modelo del celular activado. Si el agente verdadero no puede activar, bloquear y generar otro. Recomendación: entregarlo en persona o por llamada; con reparto presencial, bajar la vigencia a 60 minutos. **Decisión del usuario** (D172). | Aceptado |
| 60 | El secreto del celular basta por sí solo para identificarlo: quien lograra copiarlo de un celular podría usarlo desde otro equipo. | Media | Diseño | Ya hay: solo viaja por HTTPS, se guarda cifrado en el celular (lo hará la app), revocable al instante. Refuerzo posible: que cada petición vaya firmada con una llave que no sale del celular. | Para la auditoría |
| 61 | El texto del aviso de ubicación es un borrador (versión 0.1) y ya es el que la app muestra. | **Alta (legal)** | Aviso | La app lo indica como borrador. **No usar con agentes reales** hasta tener el texto del abogado; al cargarlo como versión nueva, la app lo vuelve a pedir a todos. | Abierto (legal) |
| 62 | El tope de intentos por conexión usa la dirección de red. Con datos móviles, muchos celulares comparten una misma dirección: 30 fallos en 10 minutos harían esperar a todos los de esa dirección. | Baja | Activación | El tope por código (5 intentos) es el que protege; el de conexión solo frena abusos. | Aceptado |
