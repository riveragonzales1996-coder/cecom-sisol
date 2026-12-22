# Diseño de la app Android del agente (Fase F2)

Hecho el 2026-12-08, antes de programar, con Fable 5.2 en esfuerzo Máximo. El usuario lo cerró con tres respuestas (decisiones D163 a D165). Quien continúe debe leerlo junto con `docs/TRASPASO.md` y `DECISIONES.md` (D163 a D174).

Las secciones 1 a 8 están en palabras sencillas. De la 9 en adelante son notas técnicas para quien programe.

**Este diseño no reemplaza la auditoría externa ni la revisión legal. La app no se usa con datos reales hasta el cierre (D68).**

## 1. Para qué sirve la app y qué no hace

La app es para el celular propio de cada agente (quien no tenga Android recibe un equipo). Hace lo mismo que el prototipo aprobado (`docs/mockup/App.dc.html`, D40):

1. Se activa una vez y muestra el aviso de uso de la ubicación.
2. «Reportar mi llegada»: envía la ubicación real del celular. **El servidor** decide si está dentro de la geocerca (regla 1).
3. Envía la ubicación **solo durante el turno** (regla 8), con un aviso fijo en la pantalla mientras lo hace.
4. Relevo de equipos al llegar (D51, D54, D70).
5. Reportes periódicos con alerta sonora (D139, D140) y confirmación de asistencia 2 horas antes (D145 a D148).
6. Ocurrencias con hasta 3 fotos tomadas en el momento (D58, D156) y botón de emergencia (D150 a D154).
7. «Mi semana» y «Mis horas» (D38, D46), y ayuda en cada pantalla (D64).

**Lo que la app nunca hace:**

- No decide si el agente está dentro o fuera. No mueve, corrige ni «acerca» una ubicación (regla 2).
- Fuera del turno no toma ninguna ubicación. Hasta el 22/12 la app no pedía el permiso de ubicación «todo el tiempo»; desde **D269** lo ofrece como permiso **opcional**, y solo sirve para que el envío vuelva solo si el celular cierra la app en pleno turno (ver 4 y 9.1). Con o sin ese permiso, fuera del turno no rastrea (regla 8).
- No usa la galería, los contactos, los mensajes ni el micrófono.
- No lleva publicidad, ni estadísticas de terceros, ni servicios de Google.

## 2. Las tres decisiones del usuario (2026-12-08)

| # | Pregunta | Respuesta |
|---|---|---|
| D163 | ¿Cómo entra el agente? | **Con un código de un solo uso.** El celular queda registrado a su nombre. No hay contraseña. |
| D164 | ¿Quién valida la llegada? | **El sistema, al instante**, si la ubicación es confiable y está dentro de la geocerca. El operador solo atiende los casos con problema. |
| D165 | ¿Cómo se prueba en un celular real? | **Por el Wi-Fi del usuario:** autorizó abrir el sistema de su PC de pruebas a su red. Las pruebas en sedes esperan al servidor en internet (F1.9). |

## 3. Cómo entra el agente

1. El administrador abre **Programación → Personal**, elige al agente y pulsa **«Generar código para la app»**. La consola muestra el código **una sola vez** (8 letras y números, por ejemplo `K7PM-4XQ9`).
2. El agente abre la app, escribe su **DNI** y el **código**. Ese celular queda registrado a su nombre.
3. La app le muestra el **aviso de uso de la ubicación**. Acepta o no acepta; las dos respuestas quedan registradas con fecha y versión del texto.
4. Desde ahí la app se abre directo. No pide nada cada día.

Reglas (D172, por defecto):

- El código vale **24 horas** (editable de 10 minutos a 3 días) y sirve **una vez**. A los **5 intentos fallidos** se anula.
- **Un agente, un celular.** Para cambiar de celular hace falta un código nuevo. Al activarse el celular nuevo, el anterior queda bloqueado. Así nadie entra con la cuenta de un compañero desde otro celular.
- El administrador puede **bloquear la app** de un agente en cualquier momento (celular perdido). Dar de baja a un agente la bloquea sola.
- Un celular que no se conecta en **60 días** deja de valer y necesita un código nuevo.
- Todo queda en la bitácora: quién generó el código, cuándo se activó, en qué modelo de celular y quién lo bloqueó. El código nunca se escribe en la bitácora.

Sin aceptar el aviso de ubicación (D173, por defecto): no hay llegada, ubicación ni reportes. La emergencia y la confirmación de asistencia sí funcionan, porque no usan ubicación nueva. Si el abogado cambia el texto, la app lo vuelve a pedir.

## 4. La ubicación: solo durante el turno

- Empieza cuando el agente toca **«Reportar mi llegada»** o abre la app con su turno en curso o a 10 minutos de empezar. Desde una hora antes puede marcar su llegada (D265): ahí se usa una sola ubicación, la de ese momento, y el envío seguido empieza cuando el servidor la registra.
- Mientras se envía, el celular muestra un **aviso fijo**: «Turno en curso · tu ubicación se envía hasta las 19:00».
- Se envía una ubicación cada **2 minutos** (D167, editable en Configuración).
- Se **apaga sola** al terminar el turno. Si el servidor responde que el agente ya no está de turno, también se apaga: por ejemplo, si ya llegó su relevo y él se fue, hasta una hora antes del fin (D265).
- El servidor tampoco guarda nada fuera del turno (D81). Son dos candados: el del celular y el del servidor.
- Si el celular se reinicia o el sistema cierra la app a mitad de turno, Android no deja que la app vuelva a enviar la ubicación por su cuenta. La app avisa con sonido: «Toca aquí para continuar tu turno». La consola muestra a ese agente como «sin señal».
- **Cambio del 22/12 (D269):** el agente puede dar, si quiere, el permiso «Permitir todo el tiempo». Con él, en ese mismo caso el envío **vuelve solo**, sin que abra la app: únicamente dentro del turno guardado y con el aviso aceptado. Sin el permiso todo sigue como en el punto anterior. El aviso de uso de la ubicación lo dice desde su versión 0.2 (migración V42), y cada agente la acepta de nuevo.

## 5. Sin señal, hora cambiada o ubicación falsa

- **Sin señal:** la app guarda lo pendiente en el celular y lo envía cuando vuelve la señal. Cada envío lleva un número único: si se repite, el servidor no lo duplica.
- **Hora del celular:** el servidor decide siempre con **su propia hora**. Además cada envío dice cuánto tiempo pasó desde que se tomó el dato, medido con el reloj interno del celular (el que no se puede cambiar desde los ajustes). Un celular con la hora cambiada nunca adelanta una llegada (D168, cumple D30).
- **Ubicación falsa:** si el celular usa una app de «ubicación simulada», Android lo marca y la app lo informa. El servidor trata esa ubicación como no confiable y avisa al centro de control.
- **Lo que llega tarde no se valida solo.** Una llegada o un reporte enviado sin señal que llega al servidor con más de 5 minutos de retraso queda guardado con sus horas, y decide una persona. Se le preguntará al usuario en la parte F2.2 qué regla quiere.

## 6. Las cinco partes

Cada parte termina con los filtros de GitHub en verde, una app instalable y la prueba del usuario en un celular. Nada pasa a `main` sin su visto bueno.

| Parte | Qué queda funcionando | Cómo se sabe que está lista | Modelo y esfuerzo |
|---|---|---|---|
| **F2.1** Ingreso | Consola: generar código y bloquear la app. Servidor: activación, celular registrado, aviso de ubicación. App: activar, aceptar el aviso, revisión del celular (permisos) e inicio con «tu turno». Modo de pruebas por Wi-Fi. | Pruebas de códigos (errado, vencido, usado, 5 intentos), de que la app no entra a la consola ni la consola a la app, y de bloqueo. El usuario activa su celular. | Fable 5.2, **Extra alto** |
| **F2.2** Llegada y ubicación | «Reportar mi llegada» con validación automática (D164). Ubicación durante el turno. Envío sin señal. Relevo de equipos. La consola muestra el estado de cada celular. | Pruebas con hora controlada, dentro y fuera de la geocerca, dato atrasado, ubicación simulada. El usuario hace un turno de prueba con una sede marcada en su oficina. | Fable 5.2, **Extra alto** |
| **F2.3** Reportes y asistencia | «Enviar mi reporte» con alerta sonora en cada ronda. Confirmación de asistencia 2 horas antes, con sonido aunque la app esté cerrada. | Pruebas de ventanas y de respuestas. El usuario comprueba que suena con la pantalla apagada. | Fable 5.2, **Alto** (Extra alto si las alarmas fallan en algún celular) |
| **F2.4** Ocurrencias y emergencia | Ocurrencia con texto y hasta 3 fotos, una por envío (hallazgo 47). Emergencia con límite de frecuencia (hallazgo 40). | Pruebas de fotos inválidas, de envío a medias y del límite. El usuario envía una ocurrencia y una emergencia reales desde su celular. | Emergencia: **Extra alto**. Lo demás: **Alto** |
| **F2.5** Semana, horas y cierre | «Mi semana», «Mis horas», ayuda en cada pantalla. Revisión de seguridad de toda la F2. | Pruebas de que cada agente ve solo lo suyo. Informe de la revisión. | **Alto**; la revisión, **Extra alto** |

Estimado: entre 1 y 2 días de trabajo con Claude por cada parte, más la prueba del usuario en el celular. La F2.2 puede necesitar más de una vuelta de pruebas en campo.

## 7. Lo que le toca al usuario y lo que debe validar un responsable

**Al usuario:**

- Un celular Android para las pruebas desde la F2.1 (el suyo sirve). Para la F2.2, dos o tres de marcas distintas.
- Contratar el servidor y el dominio: sin eso la app solo se puede probar en su oficina.
- El teléfono del centro de control, para el botón «Llamar a la base» (se escribe en Configuración).
- Antes de repartir la app a los 140 agentes: decidir si va por Google Play o por archivo, y registrar a la empresa ante Google como desarrollador (ver riesgo 6).

**A un responsable (abogado y auditor):**

- El texto del aviso de ubicación y si la aceptación del agente basta como base legal en una relación laboral (Ley 29733).
- Qué pasa con el agente que no acepta el aviso.
- La revisión de seguridad independiente de la app y de las rutas del celular.

## 8. Riesgos conocidos

1. **GPS dentro de los locales.** Puede dar una precisión peor que los 50 m que hoy exige el sistema. Hay que probar pronto en una sede real. Los límites son editables.
2. **Marcas que cierran las apps** (Xiaomi, Huawei, Oppo, Vivo, Samsung). La app guía al agente para quitar el ahorro de batería y la consola muestra qué celulares dejaron de enviar. No se puede eliminar del todo.
3. **Avisos no instantáneos.** Sin los servicios de Google, un cambio de programación le llega al agente cuando su app se conecta (minutos u horas). Lo urgente se sigue coordinando por llamada.
4. **Marcar por otro.** El celular registrado lo dificulta, pero un agente puede prestar su celular. Queda para la supervisión y, más adelante, para la verificación con huella o rostro (necesita revisión legal).
5. **Celulares modificados** (con «root») pueden falsear la ubicación sin que Android lo marque. Riesgo residual: para la auditoría.
6. **Registro ante Google.** Google anunció que en 2027 exigirá, en todo el mundo, que las apps instaladas fuera de Google Play vengan de un desarrollador verificado. No afecta a las pruebas. Confirmar la fecha y los requisitos antes del reparto.
7. **Claude no puede instalar ni probar la app en un celular.** Se compila en GitHub. Las pruebas en celulares reales son del usuario.

---

## 9. Piezas de la app (técnico)

**Entorno.** Kotlin; interfaz con Jetpack Compose (Material 3); una sola actividad. Android mínimo 8.0 (API 26). `targetSdk` 36: es lo que exige Google Play desde el 31/08/2026 y, a diferencia de 37, conserva el acceso a la red local que necesita el modo de pruebas por Wi-Fi. Android Gradle Plugin 9.5.x con Gradle 9.6 y JDK 17 o superior (versiones exactas: fijarlas en la F2.1 consultando la documentación).

**Dependencias: las mínimas.** AndroidX (core, activity, lifecycle) y Compose. Nada más en la app:

| Necesidad | Solución sin librerías de terceros |
|---|---|
| Ubicación | `LocationManager` del sistema por medio de `LocationManagerCompat` (proveedor `fused` en Android 12 o superior; GPS y red a la vez en los anteriores). Sin Google Play Services. |
| Red | `HttpURLConnection` y `org.json`. Tiempos de espera cortos. Sin seguir redirecciones. |
| Datos locales | `SQLiteOpenHelper` (cola de envíos y copia del turno) y preferencias. |
| Secreto del celular | Cifrado AES-GCM con una llave del Android Keystore que no se puede sacar del equipo. |
| Envío diferido | `JobScheduler` (trabajo con «red disponible», persistente tras reinicio). |
| Alarmas | `AlarmManager` (exactas donde el sistema lo permita). |
| Fotos | La cámara del sistema (`ACTION_IMAGE_CAPTURE` con `FileProvider`). No se declara el permiso de cámara. |

**Paquetes** (`app-android/app/src/main/java/pe/cecom/agente/`):

- `ui/`: pantallas (Activar, Aviso de ubicación, Revisión del celular, Inicio, Equipos, Ocurrencia, Emergencia, Semana, Horas) y tema. Botones de al menos 52 dp, contraste alto, tema oscuro.
- `datos/`: `Api` (HTTP), `Almacen` (preferencias y secreto), `Cola` (SQLite), `RelojServidor` (hora del servidor a partir del reloj interno).
- `turno/`: `ServicioTurno` (servicio en primer plano de tipo `location`), `Ubicacion`, `Alarmas`, `ReceptorArranque`.
- `envio/`: `Enviador` (vacía la cola en orden, con reintentos) y `TrabajoEnvio` (`JobService`).

**Identificador de la app:** `pe.cecom.agente` (D174). No se puede cambiar una vez repartida: confirmarlo antes.

**Permisos del manifiesto:** `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `VIBRATE`, `SCHEDULE_EXACT_ALARM` o `USE_EXACT_ALARM`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. Desde **D269** (22/12) también `ACCESS_BACKGROUND_LOCATION`, como permiso opcional (antes esta lista decía «nunca»). **Nunca** `CAMERA`, almacenamiento ni contactos. `allowBackup="false"` y reglas de extracción que excluyen todo.

**Revisión del celular** (pantalla propia, se repite al iniciar cada turno): notificaciones permitidas; ubicación «mientras se usa la app» y **precisa**; ubicación con la app cerrada, **opcional** (D269: la app explica para qué es antes de pedirla, nunca cuenta como ajuste que falta y solo se ofrece cuando ya está la precisa; en Android 10 la pide el cuadro de Android, desde Android 11 Android abre su página de ajustes, y en Android 8 y 9 no existe como permiso aparte); GPS encendido; ahorro de batería sin restricciones para la app; alarmas permitidas; hora automática. Cada punto abre el ajuste que corresponde, con una indicación por marca.

### 9.1 Ubicación durante el turno

- El servicio se inicia **con la app a la vista** (toque del agente). Así mantiene el acceso «mientras se usa» aunque después se apague la pantalla, sin el permiso «todo el tiempo». Cada turno empieza siempre así.
- **Cambio del 22/12 (D269): el envío puede volver solo.** Si el servicio se cortó en pleno turno, el vigía (`Vigia.revisar`, también al encender el celular) lo arranca de nuevo, pero solo si se cumple TODO lo que pide `Reanudacion.debeReanudarSolo` (lógica pura, con su prueba): el celular sigue registrado; el turno guardado no terminó, ni por la hora del celular ni por la del servidor, **y la hora del servidor se conoce** (tras reiniciar el celular no se conoce: ahí no vuelve solo, sale el aviso, y recién cuando el refresco de arranque lee `/inicio` y guarda la hora del servidor la revisión siguiente del vigía, 5 minutos después, puede hacerlo volver; sin internet no vuelve solo); la app dejó el envío abierto con el aviso aceptado (`Almacen.envioAbierto`: lo abre la pantalla cuando el servidor dijo «aceptó» y «turno en curso», y lo cierra todo lo que detiene el envío a propósito); el agente dio la ubicación precisa y el permiso «Permitir todo el tiempo»; y el intento anterior no quedó sin funcionar. Si falta una sola condición, o Android no deja arrancar el servicio, sale el aviso de siempre. Una vez en marcha, el servicio obedece al servidor igual que antes: si responde que no hay turno o que falta aceptar el aviso, termina. Con el servicio apagado, quien se entera de que el turno se canceló, terminó o se entregó es `/inicio` (la pantalla, el refresco de cada hora y el de arranque): `Refresco.guardar` pregunta a `Reanudacion.olvidarFin` (la misma regla `Horas.deServicio` de la pantalla; no mira el aviso) y deja el fin guardado en 0, con lo que el vigía ni hace volver el envío ni sigue mostrando el aviso de ese turno.
- Latido: una alarma exacta que se reprograma cada `gps.intervalo_envio_seg` (120 s). En cada latido: toma la mejor ubicación (hasta 20 s de espera; corta antes si la precisión es de 25 m o mejor), la guarda en la cola y envía el lote. Mantiene el procesador despierto solo esos segundos.
- Si no hay ubicación nueva (GPS apagado, permiso retirado, celular en reposo profundo), envía igual el **estado del celular** para que la consola distinga «app viva sin GPS» de «sin contacto».
- Fin: la hora de fin del turno que dio el servidor, medida con el reloj interno; o la respuesta `seguir: false`; o `401`. En un doble turno autorizado `/lecturas` responde `seguir: true` con la hora de fin del turno en curso (hallazgo 267), y la app la guarda: si el celular cierra la app, el vigía puede hacer volver el envío (D269) o mostrar el aviso. Pero `/inicio` todavía no trae ese turno como turno en curso: cuando la app lee `/inicio` con el envío apagado (al abrirla, al tocar el aviso, tras un reinicio o en el refresco de cada hora) olvida el fin guardado (hallazgos 272 y 279), y desde ahí el vigía no hace nada y abrir la app no reinicia el envío. **Pendiente, en una etapa propia:** que `/inicio` dé también el turno que cubre la solicitud autorizada, igual que `/lecturas` (la app nunca inventa el fin).
- Tras un reinicio o un cierre del sistema: `ReceptorArranque` y una alarma de vigilancia cada 10 minutos publican el aviso «Toca para continuar tu turno». Abrir la app reinicia el servicio de forma legal. Desde D269, con el permiso «Permitir todo el tiempo» el vigía primero intenta que el envío vuelva solo, y el aviso queda para cuando no se puede. Justo después de un reinicio sale siempre el aviso: la app todavía no conoce la hora del servidor, y sin ella no hace volver el envío.

### 9.2 Cola de envíos y horas

Cada elemento de la cola guarda: `uuid`, tipo, cuerpo, hora del celular al tomarlo, reloj interno al tomarlo (`elapsedRealtime`), número de arranque del equipo y un número de secuencia.

Al enviar, la app calcula `edad_ms` = reloj interno ahora − reloj interno al tomarlo. Si el equipo se reinició entre medias, `edad_ms` va vacío («hora no comprobable»). El servidor guarda la hora del celular, la de recepción y la edad. **Para validar usa su hora de recepción** y exige que el dato sea reciente según las tres. La secuencia permite ver huecos (datos que el celular tomó y nunca llegaron).

La emergencia no espera: reintenta cada pocos segundos durante varios minutos, muestra el estado al agente y ofrece llamar.

### 9.3 Alertas con sonido

- **Durante el turno** (servicio vivo): el servicio avisa en cada ronda, con sonido de alarma y vibración, y repite cada minuto hasta que el agente envía su reporte o cierra la ventana. Además deja programada una alarma exacta por ronda, por si el sistema duerme al servicio.
- **Fuera del turno** (confirmación de asistencia): alarma programada con la copia local del próximo turno. La copia se refresca con un trabajo periódico. Si el celular estuvo apagado o sin datos, no suena: de eso ya avisa al centro de control la alerta de los 50 minutos (D63).
- Las horas se programan con el reloj interno, no con la hora del celular.

## 10. Rutas del servidor para el celular (contrato v1 propuesto)

Base `/api/app/v1`. JSON en UTF-8; horas en ISO-8601 UTC. Los nombres de los datos van como en el resto del servidor (`horaCelular`, `edadMs`); los de esta tabla son orientativos y los definitivos de cada parte están en `docs/INFORME_PRUEBAS_F2.md`. Los errores llevan `{codigo, mensaje}`: la app decide por `codigo` y muestra `mensaje`. El contrato se fija en cada parte, con sus pruebas.

| Parte | Ruta | Qué hace |
|---|---|---|
| F2.1 | `POST /activar` (sin sesión) | `{dni, codigo, celular:{modelo, android, app}}` → secreto del celular y nombre del agente. Mensaje único ante cualquier fallo. |
| F2.1 | `GET /version` (sin sesión) | Versión mínima y actual de la app. |
| F2.1 | `GET /inicio` | Todo lo que necesita la pantalla principal: hora del servidor, agente, aviso de ubicación (versión, texto, respuesta), turno actual o próximo (sede, inicio, fin, tipo, estado del relevo), rondas del turno, confirmación de asistencia, parámetros (intervalo, fotos, teléfono de la base), avisos. |
| F2.1 | `POST /consentimiento` | `{version, aceptado}` |
| F2.1 | `POST /salir` | Quita el registro de este celular. |
| F2.2 | `POST /lecturas` | Lote de ubicaciones `{uuid, n, latitud, longitud, precision_m, bateria, hora_celular, edad_ms, proveedor, simulada}` más el estado del celular → `{aceptadas, seguir, fin_turno, avisos}` |
| F2.2 | `POST /llegada` | `{uuid, lectura}` → `DENTRO` (relevo validado), `FUERA` (con distancia y radio), `GPS_DEBIL`, `FUERA_DE_VENTANA`, `SIN_TURNO`, `PUESTO_CUBIERTO` |
| F2.2 | `POST /equipos` | `{uuid, recibidos[], arma, arma_recibidos[], comentario}` |
| F2.3 | `POST /reportes` | `{uuid, hora_celular, edad_ms, lectura}` → aceptado o rechazado con motivo, y la próxima ronda |
| F2.3 | `POST /asistencia` | `{uuid, asistira, motivo, hora_celular}` |
| F2.4 | `POST /ocurrencias/{uuid}/fotos/{orden}` | Cuerpo `image/jpeg` (una foto por envío, hasta 700 KB) |
| F2.4 | `POST /ocurrencias` | `{uuid, texto, fotos, hora_celular}`: junta las fotos ya subidas y registra todo en una sola operación |
| F2.4 | `POST /emergencia` | `{uuid, texto, hora_celular}` |
| F2.5 | `GET /semana`, `GET /horas` | Solo lo del propio agente |

Las rutas llaman a los **mismos servicios** que hoy usa el Simulador (`ServicioUbicacion`, `ServicioReportes`, `ServicioAsistencia`, `ServicioEmergencias`, `ServicioOcurrencias`), con origen `APP`. El Simulador sigue existiendo solo en la PC de pruebas.

## 11. Cambios previstos en el servidor y en la base

**F2.1 (migración V25):**

- `app_activacion`: agente, huella del código (Argon2id), quién lo generó, vence, usado, intentos fallidos, anulado. Un solo código vigente por agente.
- `app_dispositivo`: agente, modelo, versión de Android y de la app, huella SHA-256 del secreto (única), registrado, último contacto, revocado (cuándo, quién, motivo). Índice único parcial: **un solo celular vigente por agente**. Solo agregar y revocar; la aplicación no borra filas.
- `app_intento`: intentos de activación (IP, agente si existe, resultado, hora), para los límites por agente y por conexión.
- Configuración nueva: `app.codigo_vigencia_min` (1440), `app.sesion_inactividad_dias` (60), `app.version_minima`, `app.telefono_cecom`.
- Seguridad HTTP: **una segunda cadena** solo para `/api/app/**`: sin cookies ni sesión de consola, sin CSRF (no hay navegador), con un filtro que lee `Authorization: Bearer`, busca la huella, comprueba celular vigente, agente activo e inactividad, y deja como identidad a `AgenteActual`. La cadena de la consola no cambia: un secreto de celular no abre la consola y una sesión de consola no abre las rutas del celular.
- Límite de frecuencia por celular (en memoria) y por conexión en `/activar`.
- Consola: en Programación → Personal, estado de la app de cada agente, «Generar código» y «Bloquear la app» (permiso `PERSONAL_GESTIONAR`).
- `agente.usuario_id` queda sin uso: los agentes no tienen fila en `usuario`.

**F2.2:**

- `lectura_ubicacion`: columnas nuevas `edad_envio_ms`, `secuencia`, `simulada`, `proveedor`. Una lectura simulada no es confiable.
- Validación automática (D164): el relevo acepta «validado por la app» sin usuario, **con un candado en la base**: solo si existe la lectura de ese mismo agente, de origen `APP`, confiable, reciente y dentro del radio. Lo mismo para la llegada del retén (D76) y del cambio de sede (D75). La bitácora lo anota como hecho por el sistema.
- `estado_agente_actual`: último contacto y estado del celular (GPS, permiso, batería, versión).
- `relevo_equipos` (solo agregar) y su vista en la consola.
- Configuración: `gps.intervalo_envio_seg` (120; de 30 a 240; siempre menor que `gps.sin_senal_min`).

**F2.4:** tabla temporal de fotos subidas y aún no asociadas (se limpia sola a las 24 horas); límite de emergencias por agente.

## 12. Seguridad: amenazas y defensas

| Amenaza | Defensa | Queda pendiente |
|---|---|---|
| Adivinar un código de activación | 8 caracteres al azar (31 símbolos), 5 intentos, vigencia corta, límite por conexión, mensaje único, mismo tiempo de respuesta exista o no el DNI | — |
| Robo del secreto del celular | Solo viaja por HTTPS; guardado cifrado con el Keystore; el servidor guarda solo la huella; revocable al instante | Firma de cada petición con una llave del equipo (si el auditor lo pide) |
| Celular perdido | «Bloquear la app» en la consola; baja del agente | — |
| Entrar como otro agente | Un celular por agente; cambiar exige código del administrador; todo en bitácora | Verificación con huella o rostro (legal) |
| Hora del celular cambiada | Decide la hora del servidor; edad medida con el reloj interno; lo atrasado no se valida solo | — |
| Ubicación simulada | Marca de Android enviada al servidor; no confiable; aviso | Celulares con «root»: comprobación de integridad del equipo (necesita servicios de Google) |
| Repetir un envío | `uuid` único por evento (las tablas ya lo exigen) | — |
| Saturar el servidor | Tope de 1 MiB por envío (ya existe); límite por celular; emergencia con límite propio | — |
| Servidor falso o red intervenida | HTTPS obligatorio en la app real; anclaje del certificado al desplegar (F1.9) | — |
| App alterada | Se reparte solo el archivo oficial, firmado; versión mínima exigida por el servidor | — |
| Datos en el celular | Solo lo pendiente de enviar, el turno y el secreto cifrado; sin copia en la nube; se borra al salir o al bloquear; fotos en carpeta privada hasta enviarse | — |

**Modo de pruebas por Wi-Fi (D165):** la app de pruebas acepta una dirección `http://` de la red local; la app real no. En la PC, el modo Wi-Fi es una opción aparte: la instalación normal sigue respondiendo solo a la misma PC. Con el modo Wi-Fi encendido, cualquier equipo de esa red puede abrir la página de ingreso: usar solo datos ficticios y no entrar a la consola desde otros equipos.

## 13. Construcción, pruebas y entrega

- La app vive en `app-android/`, en el mismo repositorio. Se compila **solo en GitHub** (el entorno de Claude no llega a los repositorios de Android). Sin `gradle-wrapper.jar` en el repositorio: el filtro instala una versión fija de Gradle.
- **Séptimo filtro, «App Android»:** compila, ejecuta las pruebas de lógica (cola, reintentos, horas, rondas, armado de peticiones, tamaño de fotos), pasa el análisis de Android (lint) y guarda el archivo instalable con su huella SHA-256. Solo lee el código.
- **Pruebas del servidor:** una prueba de integración por ruta, con PostgreSQL real y hora controlada, como en las fases anteriores. Pruebas de base para los candados nuevos.
- **Firma:** las apps de prueba se firman con una llave **solo de pruebas** guardada en el repositorio (no es un secreto: no sirve para la app real). La llave de la app real la crea y la guarda el responsable, fuera del repositorio.
- **Entrega del archivo al usuario:** desde aquí no se pueden descargar los archivos que guarda GitHub Actions ni crear secretos en GitHub (lo impide la conexión de Claude). Solución prevista: un segundo trabajo, que no ejecuta código del proyecto, copia el archivo instalable a una rama aparte (`apk-pruebas`); Claude lo trae de ahí y se lo entrega al usuario por el chat o en `C:\cecom-sisol`. Decidirlo en la F2.1.
- Bloqueo de versiones de dependencias y lista de huellas: generarlas en GitHub y revisarlas en la F2.5.

**Datos para armar el proyecto, comprobados el 2026-12-08** (volver a comprobarlos si pasan semanas):

- Android Gradle Plugin 9.5 (parches hasta 9.5.3): pide Gradle 9.6.0 o superior, JDK 17 o superior y Build Tools 36.0.0; admite hasta la API 37. Fuente: <https://developer.android.com/build/releases/gradle-plugin>.
- Desde el plugin 9.0, **Kotlin viene integrado**: ya no se aplica `org.jetbrains.kotlin.android`, y las opciones del compilador van en `kotlin { compilerOptions { } }`. Para Compose se aplica `org.jetbrains.kotlin.plugin.compose`, con la misma versión que Kotlin. Fuente: <https://developer.android.com/build/migrate-to-built-in-kotlin>.
- Lista de versiones de Compose (BOM): `2026.09.00` o posterior. Fuente: <https://developer.android.com/develop/ui/compose/bom>.
- La máquina `ubuntu-latest` de GitHub (Ubuntu 24.04) ya trae el SDK de Android (plataformas 34 a 37) y Java 17 y 21.
- Cada parte tiene su informe en `docs/INFORME_PRUEBAS_F2.md`, con los doce puntos de la revisión de seguridad.

## 14. Reglas de Android que condicionan el diseño

- Una app que solo tiene ubicación «mientras se usa» conserva el acceso si tiene un servicio en primer plano de tipo `location` en marcha, aunque se apague la pantalla. Ese servicio **no se puede crear con la app en segundo plano** (desde Android 14 falla al instante). Por eso el turno empieza con un toque del agente y, tras un reinicio, solo continúa si el agente abre la app. **Desde D269 (22/12)** hay una salida más, opcional: con el permiso «todo el tiempo» (`ACCESS_BACKGROUND_LOCATION`) Android sí deja crear ese servicio con la app cerrada, pero solo desde una alarma exacta, al terminar de encender el celular o con la batería «sin restricciones» para la app (Android 12 en adelante); si no, lo rechaza y la app muestra el aviso de siempre. La app no aprovecha el momento de encender el celular: ahí todavía no conoce la hora del servidor (9.1), así que tras un reinicio el envío vuelve, si acaso, desde la alarma exacta siguiente del vigía (o con la batería «sin restricciones»). Fuentes: <https://developer.android.com/training/location/permissions> y <https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start>.
- Desde Android 12 el usuario puede dar solo ubicación «aproximada» (kilómetros de error): la app debe detectarlo y pedir la precisa.
- Desde Android 13 las notificaciones necesitan permiso; sin él no hay alertas.
- Alarmas exactas: permiso especial desde Android 12; desde Android 14 viene apagado para las apps nuevas. Si falta, las alarmas pueden sonar con minutos de retraso.
- Las apps con `targetSdk` 37 o más tienen la red local bloqueada hasta pedir un permiso nuevo; con 36 la conservan. Fuente: <https://developer.android.com/privacy-and-security/local-network-permission>.
- Google Play exige `targetSdk` 36 para apps nuevas desde el 31/08/2026. Fuente: <https://support.google.com/googleplay/android-developer/answer/11926878>.
- Google Play pide una declaración para usar ubicación precisa de forma continua (obligatoria desde el 27/01/2027) y puede tratar un servicio de ubicación de larga duración como ubicación en segundo plano, que tiene su propia revisión. Fuente: <https://support.google.com/googleplay/android-developer/answer/9799150>. Solo importa si se decide publicar en Google Play.
- Verificación de desarrolladores: vigente desde el 30/09/2026 en cuatro países; Google anunció la ampliación mundial para 2027, sin fecha. Fuente: <https://www.medianama.com/2025/08/223-google-blocks-android-apk-sideloading-2026/>. Confirmar en la página oficial antes del reparto.
- En reposo profundo el sistema puede apagar el GPS y retrasar los temporizadores. Los fabricantes agregan sus propias restricciones. **Por comprobar en campo** en cada marca.

## 15. Preguntas que quedan para cada parte

| Parte | Pregunta |
|---|---|
| F2.2 | Una llegada enviada sin señal que llega tarde, con su hora comprobada: ¿vale con esa hora, o decide el operador? **Respondida: decide el operador (D177).** |
| F2.2 | ¿La salida la marca el agente en la app, o sigue siendo «cuando llega su relevo» (D115)? **Respondida: cuando llega su relevo (D178).** |
| F2.2 | La validación automática, ¿vale igual para la llegada del retén y del cambio de sede? (por defecto, sí) **Respondida: sí (D179).** |
| F2.3 | Un reporte hecho a tiempo sin señal que llega fuera de su ventana: ¿se acepta? **Respondida: no se acepta solo; decide el operador (D198).** |
| F2.4 | La emergencia fuera de turno, ¿debe enviar la ubicación de ese momento? (D154 dice que no) **Respondida: en turno sí; fuera de turno, el agente elige al enviarla (D204).** |
| Antes del reparto | ¿Google Play o archivo? ¿Quién registra a la empresa ante Google? ¿El identificador `pe.cecom.agente` está bien? |
