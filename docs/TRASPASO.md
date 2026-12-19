# Traspaso: cómo retomar el proyecto en una conversación nueva

Guardado el 2026-12-08, 13:45 (hora de Lima), a pedido del usuario, antes de abrir una conversación nueva para la app Android (F2).

Actualizado el 2026-12-08, 15:20: hecha la tarea de los 90 días y **hecho el diseño de la app (F2)**. Sigue la F2.1.

> **2026-12-19, 10:55:** rama **`llegada-una-hora-antes`** (sale de `aviso-emergencia-30min` e **incluye** `puestos-automaticos` y `revision-integral`; D265, hallazgo 196, migración V40, app 0.6.12, versionCode 25): la llegada se puede marcar desde una hora antes del turno (06:00 y 18:00) y cada llegada libera a uno solo de los que salen, sin alerta. **Fuera de `main` y sin instalar** hasta el visto bueno del usuario; faltan los filtros de GitHub y la prueba en un celular real. Hay dos caminos, y los decide el usuario: pasar ya a `main` solo `puestos-automaticos` (servidor, sin migración ni app nueva; es lo urgente) y esta rama después, o esperar y pasar esta con todo. Esta rama necesita el servidor **y** la app nueva en los celulares. Por confirmar con el usuario: los 60 minutos, que tan temprano haya que tocar el botón y que quede libre el primero que se va. Para el abogado: el aviso de ubicación dice «solo durante su turno asignado». Al pasarla a `main`, el commit «visto bueno» **no** debe llevar `[skip ci]`, para que se publique la app 0.6.12.

> **2026-12-19, 09:23:** rama **`puestos-automaticos`** (sale de `main`; D264): el servidor crea solo los puestos de cada turno; antes solo nacían al abrir «Sedes y relevos» y, si nadie la abría, a los agentes no les aparecía «Reportar mi llegada». Solo el servidor. **Fuera de `main` y sin instalar** hasta el visto bueno del usuario. **Los 8 filtros en verde en 2a99904**, corridos a mano. Es independiente de `aviso-emergencia-30min` (app 0.6.11, espera la prueba del usuario): al juntar las dos solo chocan estos documentos.

> **2026-12-19, 08:55:** rama **`aviso-emergencia-30min`** (sale de `revision-integral` en cd6d861 y **la incluye**; D263, hallazgo 194): sin señal y con la app cerrada, el aviso «Tu emergencia NO salió» no llegaba a los 30 minutos; ahora lo despierta una alarma del celular. Solo cambia la app (0.6.11, versionCode 24). **Fuera de `main` y sin instalar** hasta el visto bueno del usuario. Si lo da, se pasa a `main` esta rama (ya trae `revision-integral`), con el mismo cuidado de abajo: el commit «visto bueno» en `main` **no** debe llevar `[skip ci]`, para que se publique la app 0.6.11. **Los 8 filtros en verde en 385fb13**, corridos a mano (la entrega de la app no corrió, a propósito). Falta la prueba en un celular real.

> **2026-12-17, 19:40:** rama **`revision-integral`** (sale de `main` en aa59fe2; **9 filtros en verde en b65e50b**): revisión integral de todo el código a pedido del usuario, con 43 hallazgos (151 a 193; 1 crítico, el 186: la app podía decir «Recibida» a una emergencia que no llegó). Informe: `docs/REVISION_INTEGRAL_2026-12-17.md`. Corregidos 22 y 2 en parte, con migración V39 y app 0.6.10 (D253 a D262). **Fuera de `main` y sin instalar** hasta el visto bueno del usuario. Quedan 19 pendientes: 6 esperan una decisión del usuario (§5 del informe) y el resto son cambios grandes que conviene hacer en su propia rama (doble turno 153/154, migrador aparte 159, candados 160/162, reportes 176/177, app 189 a 192). Ojo al pasarla a `main`: el último commit de la rama lleva `[skip ci]` (para que una rama sin aprobar no reemplace la app de `apk-pruebas`, hallazgo 169), así que el commit «visto bueno» en `main` **no** debe llevarlo, para que se publique la app 0.6.10.

> **2026-12-17, 11:05:** `programacion-dos-turnos` (D251) y `carnet-extranjeria` (D252, V38, app 0.6.9) **ya están en `main`** con el visto bueno del usuario («sube y actualízalo en el sistema»). Para retomar, partir de `main`. **Instalado en el servidor a las 11:10** (378e383, «FIN OK», base en V38, app 0.6.9 en la página de descarga).

> **2026-12-17, 10:55:** rama **`carnet-extranjeria`** (sale de `programacion-dos-turnos`; D252): los agentes extranjeros se registran con carnet de extranjería (9 a 12 números; migración V38) y activan la app con ese número (app 0.6.9). **Fuera de `main` y sin instalar** hasta el visto bueno del usuario. Por confirmar con él: que sus carnets no tengan letras ni menos de 9 números.

> **2026-12-17, 10:05:** rama **`programacion-dos-turnos`** (sale de `main`; D251): si una persona tiene dos turnos el mismo día, la Semana de la consola y «Mi semana» de la app muestran los dos. Solo servidor y consola. **Fuera de `main` y sin instalar** hasta el visto bueno del usuario. Queda abierta la decisión sobre los «días de descanso habituales» (ver el Estado de `DECISIONES.md`).

> **2026-12-17, 09:25:** `ubicacion-real` (D246 a D250, V36 y V37, app 0.6.8) y el arreglo del mapa de `aviso-agentes` **ya están en `main`** con el visto bueno del usuario («sí, pasa todo e instala»). Para retomar, partir de `main`. **Instalado en el servidor a las 09:28** (ba7a4ea, «FIN OK», base en V37). Ojo: ese día trabajaron dos conversaciones de Claude a la vez sobre lo mismo; antes de instalar, comprobar en el servidor que no haya otra instalación en curso (`/run/cecom-instalando`) y qué commit tiene `/opt/cecom-sisol`.

> **2026-12-17, 09:15:** rama **`ubicacion-real`** (sale de `main`; D246, D247, D248): «fuera» solo si es seguro y la red con el doble de lecturas; alerta «ubicación simulada» (V36) en el panel de «salió de su puesto»; el mapa y el tablero distinguen la ubicación aproximada y la simulada; app 0.6.8 (el reporte envía siempre la ubicación del GPS de ese momento). A las 09:50 se sumaron, a pedido del usuario, la alerta «sin señal» (D249, V37: agente en servicio con la app activada sin enviar ubicación 10 minutos) y el pitido en la consola por alertas de ubicación (D250). Fuera de `main` y sin instalar. Aquí las pruebas con base de datos sí corren: `dockerd` a mano, `docker pull mirror.gcr.io/library/postgres:16-alpine` (Docker Hub responde 429), etiquetarla `postgres:16-alpine` y `TESTCONTAINERS_RYUK_DISABLED=true mvn -Dit.test=… verify`.

> **2026-12-17, 08:25:** `revision-gps` (D244: «Enviar mi reporte» sin pantalla trabada, app 0.6.7; D245: una ubicación simulada no vale para el reporte ni cierra la alerta de salida, solo el servidor) **ya está en `main`** con el visto bueno del usuario. Falta instalarlo en el servidor (comando de siempre con `main`) y que los agentes instalen la app 0.6.7. Informe: `docs/REVISION_GPS_2026-12-17.md`.

> **2026-12-16, 19:20:** rama **`reporte-sin-espera`** (sale de `main`, D244): la app 0.6.7 dice qué hace y cuánto falta al enviar el reporte, no espera el GPS si la ubicación ya es de este momento y guarda el reporte antes de enviarlo. Solo la app; el servidor no cambia. Fuera de `main` y sin instalar. Falta la prueba en un celular real.

> **2026-12-14, 12:50:** rama **`reportes-interruptor`** (sale de `main`, D243): interruptor de los reportes de ronda en «Reportes y alertas» (solo el administrador). Migración V35. Fuera de `main` y sin instalar.

> **2026-12-14, 10:00:** rama **`exportar-config`** (sale de `main`, D242): en Configuración, «Exportar» con el tareo y la programación del mes; se retira la copia completa (ZIP). Fuera de `main` y sin instalar.

> **2026-12-14, 09:30:** rama **`vigilante`** (sale de `main`, D241): vigilante del servidor cada 2 minutos y aviso por correo de Google Cloud (`despliegue/vigilante.sh`, `despliegue/crear-avisos-gcp.sh`, guía en `docs/GUIA_SERVIDOR.md`). Fuera de `main` y sin instalar. Se instala con el comando de siempre (`CECOM_RAMA=vigilante` o, tras el visto bueno, `main`); el paso 6/6 crea el aviso por correo. Si la app no cambió, la actualización solo reinicia la puerta HTTPS unos segundos (si el servidor todavía no tiene `disco-30gb`, también reinicia el sistema 1 o 2 minutos).

> **2026-12-13, 12:00:** rama **`disco-30gb`** (sale de `main`, D240): 7 respaldos, fotos a 1280 píxeles y aviso de disco en la consola, tras la simulación de carga (el procesador sobra; el disco de 30 GB es el límite). Fuera de `main` y sin instalar. Ojo al instalar: los respaldos de más de 7 días se borran en el siguiente respaldo.

## Guardado el 2026-12-13, 10:48 (hora de Lima), al terminar la auditoría OWASP

> **Para retomar:** esta entrada manda; las de abajo siguen valiendo en lo que aquí no cambia. Todo está en la rama **`auditoria-owasp`**, que lleva enteras `muro-inicio` y `app-limpia` (la otra conversación del 13/12: informe de Google Play y app 0.6.5, D232 a D234); **nada de eso está en `main`**. Mensaje sugerido para abrir la conversación: «Continúo el proyecto CECOM SISOL. Conecta el repositorio riveragonzales1996-coder/cecom-sisol, cambia a la rama auditoria-owasp y lee docs/TRASPASO.md (primera entrada), docs/AUDITORIA_OWASP_2026-12-13.md y DECISIONES.md. No pases nada a main sin mi visto bueno.»

> **2026-12-13, 11:25: todo esto ya está en `main`** (visto bueno expreso del usuario), por avance rápido. Para retomar, partir de `main`. Decisiones al día hasta **D239**: D238 (consentimiento por cláusula firmada en el contrato; falta redactarla y que coincida con el aviso de la app, hallazgo 140) y D239 (sin auditoría independiente, por presupuesto).

### Dónde está todo
| Qué | Dónde | Estado |
|---|---|---|
| Código | GitHub `riveragonzales1996-coder/cecom-sisol`, rama `auditoria-owasp` | Las correcciones de la auditoría y, unida, la rama `app-limpia`. 9 filtros en verde (f18b9fd). Fuera de `main` hasta el visto bueno del usuario. |
| Servidor real | https://cecomcontrol.com | El usuario instaló `muro-inicio` el 13/12 por la mañana y, hacia las 11:00, se actualizó con **`app-limpia`** (la otra conversación; mismo sistema que `muro-inicio`). **Desde las 11:15 corre `auditoria-owasp` (583fa8c), con las correcciones de la auditoría**: comprobado desde fuera a las 11:17 (un ingreso mal formado responde 400 y no 401; la página de la app lleva su política CSP; salud en UP). |
| App de los agentes | https://cecomcontrol.com/app/ | **La página ya entrega la 0.6.6** (583fa8c; huella comprobada contra `apk-pruebas`). Antes entregaba la 0.6.5 de `app-limpia` (07ac317). La **0.6.6** (versionCode 19) sale de esta rama: es esa 0.6.5 (D233, D234) más la corrección del hallazgo 141 (D235). Ya está en la rama `apk-pruebas`: **la página pasará a la 0.6.6 en la próxima actualización del servidor, se haga desde la rama que se haga.** |
| Decisiones | `DECISIONES.md` | Al día hasta **D237** |
| Auditoría | `docs/AUDITORIA_OWASP_2026-12-13.md` | Los 12 puntos, hallazgos 141 a 150 |

### Qué se hizo (13/12)
- El usuario pidió una auditoría de seguridad de todo el sistema antes de producción, con 12 puntos de control (claves, hash, límite de intentos, autenticación, permisos, entradas, XSS, CORS, cabeceras, sesiones, errores y archivos sensibles), y corregir lo que saliera.
- Resultado: 7 puntos aprobados y 5 con vulnerabilidades, **todas corregidas en esta rama**; ninguna crítica. Lo más importante: **141** (un error del servidor hacía que la app borrara su registro: D235, app 0.6.6), **142** (el bloqueo por intentos se saltaba con intentos a la vez: D236), **148 y 144** (fotos a la vez o un Excel preparado agotaban la memoria: D237).
- Se probó atacando una **copia local** (nunca el servidor real): 678 comprobaciones de permisos sin fallas, miles de peticiones mal formadas, intentos en paralelo y avalanchas.

### Ojo: el 13/12 hubo dos conversaciones a la vez
Mientras se hacía la auditoría, otra conversación trabajó en la rama `app-limpia` (informe de Google Play y app sin la dirección del servidor ni botones que se pulsen por error). Las dos partieron de `muro-inicio` y, sin saber una de la otra, usaron los mismos números: **D232 a D234** y **app 0.6.5**. Se unieron en esta rama: las decisiones de `app-limpia` conservan D232 a D234 (se tomaron antes), las de la auditoría pasan a **D235 a D237**, y la app que lleva las dos cosas es la **0.6.6** (versionCode 19). En los mensajes de los primeros commits de la auditoría todavía se lee «D232 a D234» y «App 0.6.5»: valen D235 a D237 y 0.6.6.

**Quien siga trabajando en la app o en el sistema debe partir de `auditoria-owasp`, no de `app-limpia`.** La página de la app publica lo que deja la última subida de cualquier rama (hallazgo 136): una subida nueva desde `app-limpia` volvería a publicar una app sin la corrección del hallazgo 141 y con un número de versión menor, que los celulares con la 0.6.6 no pueden instalar encima.

### Lo primero que sigue
1. **Hecho el 13/12 a las 11:15: las correcciones están instaladas en el servidor** (el usuario lo pidió a las 11:15: «sube lo nuevo al servidor»). Para repetirlo: Desde Cloud Shell, el mismo comando de siempre con la rama nueva (el correo está en el historial: `grep -o 'crear-servidor-gcp.sh) [^ ]* [^ ]*' ~/.bash_history | tail -1`): `CECOM_RAMA=auditoria-owasp bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/auditoria-owasp/despliegue/crear-servidor-gcp.sh) cecomcontrol.com <CORREO>`. Debe terminar en «FIN OK». Para comprobarlo desde fuera: `curl -sI https://cecomcontrol.com/app/ | grep -i content-security-policy` debe mostrar la política (antes no salía nada).
2. **App 0.6.6 en los celulares de prueba** (instalar encima: no pierde la activación) y seguir con las pruebas en campo.
3. **Decisiones del usuario** (auditoría, «Decisiones que le tocan al usuario»): duración de la sesión (hoy 30 días sin uso, D215; la cookie se va al cerrar el navegador, hallazgo 150), segundo paso para el administrador, un segundo administrador con nombre que no se adivine, y las protecciones de GitHub (escaneo de secretos, protección al subir y protección de `main`: hoy apagadas).
4. **Repositorio privado:** el usuario pidió que se le recuerde (recordatorio para el 13/12 a las 18:00). Ojo: hoy el servidor baja el instalador y la app del repositorio **público**; al pasarlo a privado se rompen el comando de instalación y la página de la app. Antes hay que cambiar cómo los baja (una llave de solo lectura en el servidor) y revisar los minutos de los filtros.
5. **Su visto bueno para `main`:** `auditoria-owasp` (lleva `muro-inicio` y todo lo anterior), por avance rápido; después, actualizar el servidor desde `main`.
6. El usuario quiere **publicar la app en Play Store**: necesita la llave real (137), una cuenta de desarrollador (US$ 25) y, si la cuenta es personal y nueva, una prueba cerrada con 12 personas durante 14 días antes de publicar.
7. Lo demás sigue como en las entradas de abajo: 140, 138, 130, verificación en dos pasos en Google, GitHub y Porkbun, lo de antes del personal real, revisión legal y auditoría independiente.

### Notas de la otra conversación del 13/12 (rama `app-limpia`, ya unida aquí)
> **2026-12-13, 11:10:** app **0.6.5** (D233, D234) en la rama `app-limpia` (sale de `informe-play-store`): sin la dirección del servidor ni la opción de cambiarla, sin «Quitar mi cuenta de este celular», con confirmación al retirar la aceptación del aviso y con la etiqueta «VERSIÓN DE PRUEBAS». Fuera de `main`.

> **2026-12-13, 10:05:** informe sobre Google Play en `docs/INFORME_PLAY_STORE.md` (rama `informe-play-store`, sale de `muro-inicio`, solo documentos). La publicación queda para la semana del 14/12 (D232); el plan está en su §6.


## Guardado el 2026-12-12, 19:46 (hora de Lima), a pedido del usuario, para seguir mañana

> **Para retomar:** esta entrada manda; la de las 13:35 (abajo) sigue valiendo en lo que aquí no cambia. Todo está en la rama **`muro-inicio`**, que lleva entera `alerta-fuera-zona` (y con ella `f1.9-servidor`, `f1.10-acabados`, `arreglo-relevos-hora` y `f1.11-dominio-app`); **nada de eso está en `main`**. Mensaje sugerido para abrir la conversación: «Continúo el proyecto CECOM SISOL. Conecta el repositorio riveragonzales1996-coder/cecom-sisol, cambia a la rama muro-inicio y lee docs/TRASPASO.md (primera entrada), docs/REVISION_SEGURIDAD_2026-12-12.md y DECISIONES.md. No pases nada a main sin mi visto bueno.»

### Dónde está todo
| Qué | Dónde | Estado |
|---|---|---|
| Código | GitHub `riveragonzales1996-coder/cecom-sisol`, rama `muro-inicio` | 9 filtros en verde (22cbb1a; después solo cambió un color y los documentos). Fuera de `main` hasta el visto bueno del usuario. |
| Servidor real | https://cecomcontrol.com | **Sigue con `alerta-fuera-zona` (49e4aa9): el muro no está instalado.** Base con V1 a V34 (el muro no trae migración). |
| App de los agentes | https://cecomcontrol.com/app/ | 0.6.4 (versionCode 17). El muro no la cambia. |
| Decisiones | `DECISIONES.md` | Al día hasta **D231** |

### Qué se hizo esta tarde: el muro de Inicio (D231)
Pedido del usuario (19:22 y 19:28): que lo que mandan los agentes se vea en la pantalla principal «como un grupo de WhatsApp», con las fotos y de qué sede son, «amplio y fácil de identificar». Inicio, que ahora es la pantalla de entrada, muestra las ocurrencias con sus fotos (copia de 720 px; la original al tocarla; cada apertura queda en la bitácora), las emergencias en rojo y los reportes de ronda en una línea cada uno, a la derecha. Cada mensaje lleva la sede en grande y el color de su zona; lo más nuevo va arriba y lo recién llegado se marca «Nuevo»; hay filtros por zona, sede y tipo, y se actualiza cada 15 s. En el servidor: `GET /api/v1/muro` (PULSO_VER) y `?lado=` en las fotos de ocurrencias; prueba `MuroIT`. Revisado a la vista con datos de ejemplo en PC y celular; el usuario recibió las capturas.

### Lo primero que sigue
1. **Instalar `muro-inicio` en el servidor.** Hoy no se pudo: la PC del usuario no respondía (ni el navegador integrado ni Chrome). Con la app de Claude abierta en su PC, desde Cloud Shell (el correo está en el historial: `grep -o 'crear-servidor-gcp.sh) [^ ]* [^ ]*' ~/.bash_history | tail -1`): `CECOM_RAMA=muro-inicio bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/muro-inicio/despliegue/crear-servidor-gcp.sh) cecomcontrol.com <CORREO>`. Debe terminar en «FIN OK». El SSH va solo con `--tunnel-through-iap` (D230).
2. **Comprobarlo en vivo:** entrar a la consola y ver el muro en Inicio; que el usuario mande una ocurrencia con foto desde el Redmi A5 (agente «PRUEBA Base Central», S20) y la vea aparecer como «Nuevo» en unos 15 s; abrir la foto y atenderla desde el muro.
3. **Que confirme lo tomado por defecto en D231:** fotos a la vista (sin botón), lo más nuevo arriba, rondas en una línea y entrar por Inicio en vez de «Sedes y relevos».
4. **Su visto bueno para `main`:** ahora `muro-inicio` (lleva `alerta-fuera-zona`), por avance rápido; después, actualizar el servidor desde `main`.
5. Lo demás sigue como en la lista de las 13:35: la prueba de la 0.6.4 en el Redmi A5, los hallazgos 140, 137, 138 y 130, la verificación en dos pasos, lo de antes del personal real y lo que viene de antes.

## Guardado el 2026-12-12, 13:35 (hora de Lima), a pedido del usuario, para seguir mañana

> **Para retomar:** este archivo está al día en la rama **`alerta-fuera-zona`** (lleva encima todo lo de `f1.9-servidor`, `f1.10-acabados`, `arreglo-relevos-hora` y `f1.11-dominio-app`; **nada de eso está en `main`** todavía). Mensaje sugerido para abrir la conversación: «Continúo el proyecto CECOM SISOL. Conecta el repositorio riveragonzales1996-coder/cecom-sisol, cambia a la rama alerta-fuera-zona y lee docs/TRASPASO.md (primera entrada), docs/REVISION_SEGURIDAD_2026-12-12.md y DECISIONES.md. No pases nada a main sin mi visto bueno.»

### Dónde está todo
| Qué | Dónde | Estado |
|---|---|---|
| Código | GitHub `riveragonzales1996-coder/cecom-sisol`, rama `alerta-fuera-zona` (49e4aa9 y este traspaso) | 9 filtros en verde. Fuera de `main` hasta el visto bueno del usuario. |
| Servidor real | https://cecomcontrol.com (Google Cloud, `cecom-servidor`, Santiago, IP 34.176.36.144) | Instalado desde `alerta-fuera-zona` (49e4aa9, 13:33, «FIN OK»). Base con V1 a **V34**. |
| App de los agentes | https://cecomcontrol.com/app/ | App de pruebas **0.6.4** (versionCode 17), firmada con la llave de pruebas. |
| Decisiones | `DECISIONES.md` | Al día hasta **D230** |
| Revisión de seguridad | `docs/REVISION_SEGURIDAD_2026-12-12.md` | Hallazgos 134 a 140 |

### Qué se hizo hoy (12/12)
- **D226** cambio de sede por fuerza mayor (V32), ya instalado.
- **D227** alerta «salió de su puesto»: si un agente que ya estuvo dentro de su geocerca queda fuera en 2 lecturas confiables seguidas, salta en «Reportes y alertas» (operador, supervisores y administrador la atienden con nota; si vuelve, se cierra sola). V33.
- **D228** se confirma en segundos: tras la primera lectura fuera, el celular envía cada 30 s (60 s con la alerta abierta); la app pide una ubicación de este momento si la del GPS tiene más de 30 s. El intervalo normal (120 s) se cambia en Configuración.
- **D229** (pedido del usuario): la alerta **solo** la ve el centro de control (el celular no suena ni avisa) y la app oculta «Tu ubicación en el turno» cuando el envío funciona.
- **Revisión de seguridad** (hallazgos 134 a 140): 134 sesiones anónimas de 30 días (alta, **corregido**, V34), 139 cabeceras de la página de la app (**corregido**), 135 SSH abierto a internet (**corregido**, D230).
- **D230**: SSH del servidor solo por Google (IAP); se borraron `default-allow-ssh` y `default-allow-rdp`.
- Prueba en campo con el agente «PRUEBA Base Central» (DNI 00000008, Redmi A5 del usuario) en S20 · BASE CENTRAL: la alerta saltó (12:04) y el usuario la atendió.

### Lo primero que sigue
1. Que el usuario instale la **0.6.4** en el Redmi A5 (encima, no pierde la activación) y repita la prueba: salir de S20 (radio 40 m) → alerta solo en la consola; la tarjeta «Tu ubicación en el turno» ya no aparece.
2. Su **visto bueno para `main`** (hallazgo 136): `alerta-fuera-zona` por avance rápido; después actualizar el servidor desde `main`.
3. **140**: una frase de la alerta de salida en el aviso de ubicación (versión nueva del texto) y revisión del abogado (Ley 29733).
4. **137**: la llave real de la app y la app real en la página; publicar la app solo desde `main`.
5. **138** (escáner completo de dependencias del servidor con SBOM) y **130** (actualizar el Android Gradle Plugin, el plugin de Kotlin y `org.json`).
6. Recordarle la **verificación en dos pasos** en Google y GitHub (quien entre a esas cuentas maneja el servidor).
7. **Antes del personal real:** dar de baja los 8 agentes de prueba (DNI 00000001 a 00000008), devolver S20 a 0 agentes de día, Mirones a 105 m de radio y revisar S16 (movida a «Mariategui», radio 300 m).
8. Siguen de antes: las 13 sedes sin punto; pasar Google Cloud a cuenta pagada antes del 26/02/2027; decidir si el repositorio pasa a privado (hoy rompe el comando del servidor, la página de la app y los minutos de los filtros); avisos por n8n; revisión legal y auditoría independiente.

### Cómo se trabaja con el servidor (notas para Claude)
- **Actualizar:** en Cloud Shell (navegador integrado de la PC del usuario, pestaña `shell.cloud.google.com`): `CECOM_RAMA=<rama> bash <(curl -fsSL https://raw.githubusercontent.com/riveragonzales1996-coder/cecom-sisol/<rama o commit>/despliegue/crear-servidor-gcp.sh) cecomcontrol.com <CORREO>`. El correo no se escribe en el repositorio (es público): está en el historial de Cloud Shell (`grep -o 'crear-servidor-gcp.sh) [^ ]* [^ ]*' ~/.bash_history | tail -1`). Justo después de subir un cambio del propio script, usar el **commit completo** en la dirección (GitHub guarda la copia vieja unos minutos).
- **Entrar al servidor:** solo con `gcloud compute ssh cecom-servidor --zone southamerica-west1-a --tunnel-through-iap --command '…'`. La base: `sudo docker exec -i cecom-sisol-bd-1 psql -U postgres -d cecom` (consultas de solo lectura con un heredoc). `/opt/cecom-sisol` solo lo abre root: `sudo bash -c 'cd /opt/cecom-sisol && …'`.
- **Cloud Shell desde el navegador integrado:** el teclado simulado no llega a la terminal; pegar con un evento `paste` sobre `.xterm-helper-textarea` (JavaScript) y pulsar Enter con la herramienta de teclado. Si aparece «Autoriza Cloud Shell», lo pulsa el usuario.
- **La consola** en el navegador integrado ya tiene la sesión del administrador: las rutas de la API se usan con `fetch` y la ficha de `/api/v1/sesion/csrf` (`{cabecera, ficha}`).
- **Filtros de GitHub:** si falla solo el formato, el parche viene en el registro del trabajo Java entre `=== FORMATO-INICIO ===` y `=== FORMATO-FIN ===` (quitar la hora del comienzo de cada línea, `base64 -d | gunzip`, `git apply`). Fallos de descarga (Maven Central 429, «plugin not found» de Gradle, puertos ocupados en el filtro servidor) son pasajeros: volver a ejecutar los trabajos fallidos. Maven Central no se alcanza desde el entorno de Claude: compilar y probar va por los filtros.
- **El usuario:** no programa; pide que Claude haga él mismo los pasos (navegador, servidor) y que le avise cuándo conviene usar la máxima potencia.

**2026-12-12, 13:30: SSH del servidor solo por Google (D230, hallazgo 135).** Para entrar desde Cloud Shell: `gcloud compute ssh cecom-servidor --zone southamerica-west1-a --tunnel-through-iap --command '...'` (sin `--tunnel-through-iap` ya no conecta). El comando de actualización (`crear-servidor-gcp.sh`) ya lo usa.

**2026-12-12, 13:15: revisión de seguridad y auditoría** (`docs/REVISION_SEGURIDAD_2026-12-12.md`): hallazgo 134 (alta) corregido e instalado (a74e382, V34; Caddy reiniciado a mano con su configuración nueva; desde 41c3efe el instalador lo reinicia solo). Pendientes que necesitan al usuario: 135 (cerrar SSH a internet: su visto bueno), 136 (visto bueno para `main`), 137 (llave real de la app), 140 (frase del aviso y abogado); y 138 y 130 (dependencias).

**2026-12-12, 12:41: servidor actualizado con `alerta-fuera-zona` (01cd12d, «FIN OK»): D229, la alerta de salida solo en el centro de control (el celular ya no suena ni avisa) y la app 0.6.4 oculta «Tu ubicación en el turno» cuando el envío funciona.** Falta: que el usuario reinstale la 0.6.4 y su visto bueno para `main`.

**2026-12-12, 12:18: servidor actualizado con `alerta-fuera-zona` (696ba8b, «FIN OK»): D227 y D228 (tras salir, el celular envía cada 30 s; con la alerta abierta, cada 60 s; la app pide una ubicación de este momento antes de enviar). App de pruebas 0.6.3 en https://cecomcontrol.com/app/.** Agente de prueba «PRUEBA Base Central» (DNI 00000008, Redmi A5) titular de día en S20 · BASE CENTRAL (dotación de día subida a 1; radio 40 m), turnos 12/12 y 13/12. Falta: que el usuario reinstale la 0.6.3 y repita la prueba; su visto bueno para `main`. Al terminar las pruebas: dar de baja los agentes de prueba y devolver S20 a 0 agentes.

**2026-12-12, 11:40: alerta «salió de su puesto» (D227) en la rama `alerta-fuera-zona`** (sale de `f1.11-dominio-app`, que ya tiene el cambio de sede por fuerza mayor, D226). Servidor con la V33 y app de pruebas **0.6.2** (ya en `apk-pruebas`); los 9 filtros en verde (5f8d107), con una prueba nueva en `AppUbicacionIT` («salioDeSuPuesto»). **Fuera de `main`** hasta el visto bueno del usuario. **Sin instalar en el servidor**: actualizar con `CECOM_RAMA=alerta-fuera-zona` (corta unos 5 minutos) cuando el usuario diga; después, que instale la 0.6.2 desde https://cecomcontrol.com/app/ y la pruebe: entrar a su sede, alejarse más que el radio unos 4 minutos (2 envíos) y volver.

**2026-12-12, 10:50: prueba en campo con el servidor real, en Mirones.** El usuario probó desde la sede Mirones.

- **Funcionó:** activación, llegada validada por la app (S12, 09:51, a 195 m; el usuario subió el radio de Mirones a 215 m con el motivo «modo de prueba»; hay que volverlo a 105 m), GPS «en su puesto» y un reporte aceptado. La app 0.6.0 con R8 no dio problemas en lo que se probó.
- **Agentes de prueba en el servidor** (todos se dan de baja al terminar): 1 «PRUEBA App» (DNI 00000001; su app quedó bloqueada y luego se le dio el código de las 10:14; desde el 13/12 su sede es Mirones), 2 «PRUEBA Mirones» (00000002, app activa en el Xiaomi del usuario), 3 a 6 «PRUEBA, Diana / Hugo / Luis» (día) y «PRUEBA, Juan» (noche) en S02 · CAMANA con celulares 900000003 a 900000006 (Diana tiene un código de las 10:16), 7 «PRUEBA Mirones Dos» (00000007, app activa en un segundo celular). Cantidades por sede que se pusieron para la prueba: S02 3 de día y 1 de noche, S12 2 de día, S03 0.
- **Hallazgo de la prueba:** con el Wi-Fi apagado, el Xiaomi dejó de llegar al servidor (último contacto 10:06), mientras el segundo celular siguió. El servidor responde desde internet. Se le pidió probar cecomcontrol.com/app en el navegador con datos móviles y, si abre, permitir los datos móviles a la app en Ajustes de Xiaomi. **Falta su respuesta.** La app 0.6.1 corrige el mensaje (ya no aconseja el Wi-Fi de la PC cuando apunta al servidor en internet).
- **Pedido nuevo del usuario (D226): cambio de sede por fuerza mayor** con el turno empezado. Respondió las cuatro preguntas (solo el administrador; vuelve a marcar llegada; el puesto queda sin asignar; todo el turno en la sede nueva en el tareo). **Por construir** en una sesión con uso suficiente: toca los candados de la base (`relevo_coherente_trg`, `asignacion_programacion_reglas_trg`, `relevo_asignacion_vigente_trg`) y el tareo (las horas antes del cambio deben contar en la sede nueva). Probablemente: tabla nueva de solo agregar con el cambio, que los candados acepten esa transición, y la hora de entrada del tareo tomada de la llegada original.
- **Sin instalar en el servidor:** el tope del hallazgo 131 y la app 0.6.1. Actualizar (corta unos 5 minutos) cuando el usuario termine de probar.

**2026-12-12, 09:40: rama `f1.11-dominio-app` (sale de `arreglo-relevos-hora`), instalada en el servidor.** El usuario siguió en la misma conversación.

- **Sedes:** las 19 con punto ya estaban en el servidor (S01 a S19; el usuario las cargó con el Excel). S16 · SAN JUAN DE LURIGANCHO la movió el usuario el 11/12 a las 20:33 (motivo «Mariategui») con radio de **300 m**, el máximo: se le sugirió bajarlo a 80–120 m si es un solo local. Faltan las 13 sin punto (D94).
- **Respuestas del usuario:** D221 (identificador `pe.cecom.agente`), D222 (la app se instala desde https://cecomcontrol.com/app/) y D223 (agente ficticio en el servidor).
- **Agente de prueba en el servidor:** «PRUEBA App, Agente», DNI 00000001, titular de día en S03 (S03 pide 1 de día por la prueba), con turno el 12/12 y el 13/12. Se le generó un código el 12/12 a las 09:03 (vence el 13/12 a las 09:03); a las 09:20 todavía no lo había activado. Al terminar la prueba: darlo de baja y corregir la cantidad de S03.
- **App 0.6.0** (D224): servidor fijo `https://cecomcontrol.com` y R8 (hallazgo 133); pesa 1,4 MB (antes unos 9 MB). Los 9 filtros en verde (43e62ac) y la app de pruebas publicada en `apk-pruebas`. **Falta probarla completa en el celular** (R8 puede romper algo que solo se ve al usarla).
- **Servidor actualizado** con `CECOM_RAMA=f1.11-dominio-app` (09:35, «FIN OK»): la página https://cecomcontrol.com/app/ entrega la app de pruebas 0.6.0 con su huella. Para publicar una app nueva: volver a pegar el comando de Cloud Shell con la rama que corresponda.
- **Cloud Shell:** hoy pidió autorizar de nuevo con una ventana de Google, que el navegador de la app solo abre con un clic del usuario. Si aparece «Autoriza Cloud Shell», pedirle que pulse «Autorizar».
- **Otra sesión** subió esta mañana `arreglo-relevos-hora` (las pruebas esperan si empiezan justo cuando se abre la ventana del turno, hallazgo 24). `f1.11-dominio-app` la incluye. Ninguna de las dos está en `main`.

> **Lo que sigue:** (1) que el usuario instale la 0.6.0 desde cecomcontrol.com/app en su Xiaomi; como ya tenía la de pruebas con la dirección de la PC, debe tocar «Cambiar la dirección del servidor» y escribir https://cecomcontrol.com; luego activarla con DNI 00000001 y su código, y probar reporte, ocurrencia con foto, emergencia y «Mi semana»; (2) si algo falla por R8, corregir con la skill `cecom-reporte-fallas`; (3) su visto bueno para pasar a `main` (`f1.10-acabados`, `arreglo-relevos-hora` y `f1.11-dominio-app`); (4) la llave real de la app y la app real en la página (D222); (5) pendientes 130 y 131 antes de cargar el personal real; (6) las 13 sedes sin punto; (7) pasar Google Cloud a cuenta pagada antes del 26/02/2027. Si el usuario pregunta por hacer privado el repositorio: hoy rompe los filtros (sin minutos gratis en diciembre), el comando del servidor y la página de la app; habría que poner una llave de solo lectura en el servidor.

**2026-12-11, 19:06: guardado otra vez a pedido del usuario («guarda todo para mañana»), con las sedes del servidor a medias.** Todo lo de la entrada de las 18:50 sigue valiendo.

- **Sedes en https://cecomcontrol.com:** solo está creada **S01 · ATE** (Claude la creó con «Nueva sede…», con el punto de Google Maps). Las otras 18 con punto (las de `datos/sedes_coordenadas_google.csv`, con la zona de `datos/sedes_demo.csv`; MIRONES con radio de 110 m) están en el archivo `sedes-cecom-19.xlsx`, que se le envió al usuario por el chat. El usuario lo eligió en «Importar sedes desde Excel» y la vista previa dio 18 «Se cargará», 1 «Ya registrado» (ATE) y 0 con error, pero **no se cargaron**: el botón «Crear 18 sedes nuevas» abre una confirmación del navegador (`window.confirm`) que Claude no puede pulsar. **Para seguir:** que el usuario elija de nuevo el archivo, pulse «Revisar archivo», luego «Crear 18 sedes nuevas» y «Aceptar». Los códigos saldrán S02 a S19 en el orden del archivo (no coinciden con los de la PC de pruebas; por ejemplo, Chorrillos será S03).
- **Faltan 13 sedes sin punto** (D94: las ubica el usuario con «Nueva sede…»): SDJ-EXPRES, SURQUILLO ANEXO, FLOR DE AMANCAES, FLOR DE AMANCAES AMBULANCIA, SJL ARCHIVO, SAN ISIDRO - ANTONIO PEZET, SAN ISIDRO - CARLOS CONCHA, SAN MIGUEL - ALMACEN CENTRAL, EL NAZARENO - SJM, PUEBLO LIBRE, MANCHAY I, MANCHAY II y SECT BARRIOS ALTOS. Usar los mismos nombres (las abreviaturas del tareo salen de ahí).
- **Límites del navegador de la app en cecomcontrol.com:** después de que el usuario escribió su clave con la tarjeta de ingreso, ese sitio no deja ejecutar JavaScript, así que Claude no puede adjuntar archivos ahí. Tampoco puede pulsar las confirmaciones del navegador. Sí funcionan los clics, `form_input` y `find`. Al pegar coordenadas en «Nueva sede…», el punto se coloca cuando el campo pierde el foco.
- **Clave de `admin.cecom`:** el usuario entró a las 18:53 con la tarjeta de ingreso. Confirmar que ya cambió la clave temporal en «Mi clave».

**2026-12-11, 18:50: guardado a pedido del usuario para seguir mañana (12/12)** («ya guárdalo para mañana continuar»). **El sistema ya está en internet: https://cecomcontrol.com**, con la rama `f1.10-acabados` (hoy en la tarde no cambió el código).

- **Dominio:** `cecomcontrol.com`, comprado por el usuario en Porkbun; vence el 11/12/2027 y tiene la renovación automática activa. Los primeros tres pedidos no se procesaron por una falla de Porkbun (14:26 a 15:11, hora del Pacífico) y no se cobraron; el banco ya devolvió dos retenciones y falta la tercera. La cuenta de Porkbun todavía no tiene la verificación en dos pasos: recomendársela.
- **DNS en Porkbun:** el registro raíz quedó `A @ → 34.176.36.144` (antes era un ALIAS a la página de estacionamiento de Porkbun). Siguen los registros que trae Porkbun: `CNAME *` al estacionamiento (por eso `www.cecomcontrol.com` todavía muestra la página de Porkbun: decidir si se apunta al servidor), MX y SPF del reenvío de correo y dos TXT `_acme-challenge` de Porkbun.
- **Google Cloud:** el usuario pagó el prepago de S/ 100 que Google pedía para activar la cuenta (queda como saldo a favor). Prueba gratuita activa: el 11/12 quedaban S/ 3 041,83 de crédito y **77 días (vence alrededor del 26/02/2027)**. Hay que pasar a cuenta pagada antes.
- **Servidor:** lo creó Claude desde Cloud Shell con `CECOM_RAMA=f1.10-acabados` y `despliegue/crear-servidor-gcp.sh` para `cecomcontrol.com`: `cecom-servidor` en `southamerica-west1-a` (e2-medium, Debian 12, 30 GB), IP fija `cecom-ip` = 34.176.36.144, cortafuegos `cecom-web` y copia diaria del disco `cecom-copia-diaria`. La instalación terminó con «FIN OK» (18:40), el HTTPS tiene certificado válido y `/actuator/health` responde `UP`. La base está **vacía**.
- **Clave temporal de `admin.cecom`:** salió en la ventana de Cloud Shell y pasó por la pantalla de Claude al revisar la instalación, así que el usuario debe entrar y cambiarla. Nunca escribirla ni pedirla por chat.
- **Cloud Shell desde el navegador de la app:** el teclado simulado no llega a la terminal; sí funciona pegar el comando con un evento `paste` sobre `.xterm-helper-textarea` (JavaScript) y después pulsar Enter.

> **Lo primero que sigue, en orden:**
> 1. Preguntar si ya entró a https://cecomcontrol.com y cambió la clave temporal.
> 2. **La app con el dominio fijo:** `SERVIDOR = https://cecomcontrol.com` en `app-android/app/build.gradle.kts`, más los pendientes 130 (Android Gradle Plugin y org.json de las pruebas), 131 (tope por dirección en el proxy: el Caddy estándar no lo trae; ver un módulo o hacerlo en el servidor) y 133 (R8 con sus reglas). Doble filtro e instalarla en su Xiaomi. Con Opus 5.5 en Máximo.
> 3. Su visto bueno expreso para pasar `f1.10-acabados` a `main`.
> 4. Cargar las sedes en el servidor (sus ubicaciones son públicas). El personal real, solo después de la revisión del abogado y de la persona técnica externa.
> 5. Prueba en campo con 1 o 2 sedes reales.
> 6. Pasar Google Cloud a cuenta pagada antes del 26/02/2027.
>
> El usuario prefiere que Claude haga él mismo lo que pueda (navegador, correo, servidor). Su uso semanal se reinicia el domingo 13/12 a las 7:00 y hoy se gastó bastante: ser económico.

**2026-12-11, 11:30: acabados (F1.10) en la rama `f1.10-acabados`** (sale de `f1.9-servidor`). El usuario respondió las preguntas de los acabados (D215 a D220): la consola no se cierra sola; varias alarmas con una nota; supervisores con varias zonas (el de noche, las cuatro; V31); a los 3 meses solo se borran ubicaciones y fotos (ya estaba; el tareo, 5 años por ley); horario de los turnos editable desde mañana (tabla `horario_turno`); «Descargar todo el sistema» en un ZIP. Dominio: lo comprará en Porkbun (se le recomendó; DuckDNS gratis solo para la prueba). **Sigue:** filtros en verde; que diga el dominio y crear el servidor con `CECOM_RAMA=f1.10-acabados` (incluye todo lo de `f1.9-servidor`); su visto bueno para `main`. Pendientes de antes: 130, 131 y 133; la app real con el dominio fijo (`SERVIDOR` en `app-android/app/build.gradle.kts`).

**2026-12-11, 09:00: F1.9 (servidor en internet) en la rama `f1.9-servidor`.** El usuario siguió en la misma conversación. Respuestas: no tiene dominio (lo compra), la prueba de Google Cloud ya está activa, los avisos por n8n van después de la prueba en campo (D214). Hecho: `despliegue/` (crear el servidor en Google Cloud con un comando en Cloud Shell, instalar o actualizar con HTTPS de Caddy, respaldo diario con prueba de restauración) y la guía `docs/GUIA_SERVIDOR.md`. **Sigue:** filtros en verde; que el usuario compre el dominio y pegue el comando de la guía; apuntar el dominio; entrar con la clave temporal (que no la escriba en el chat); después, la carga de sedes y su visto bueno para `main`. Las tres preguntas de los acabados siguen sin responder.

**Guardado el 2026-12-10, 18:35, a pedido del usuario, para seguir mañana (11/12)** («GUARDA TODO MAÑANA SEGUIMOS»). Todo está en GitHub: la F2 completa en `main` (acb483f, siete filtros en verde); esta entrada, en la rama **`acabados`** (sale de `main`, solo documentos). Copiado en `C:\cecom-sisol`.

> **Para retomar:** mensaje sugerido para abrir la conversación: «Continúo el proyecto CECOM SISOL. Conecta el repositorio riveragonzales1996-coder/cecom-sisol, cambia a la rama acabados y lee docs/TRASPASO.md (la primera entrada), DECISIONES.md (sección Estado) y docs/INFORME_PRUEBAS_F2.md §10. Mis respuestas a las tres preguntas de los acabados: 1…, 2…, 3…. Después vemos el dominio y el servidor en Google Cloud. No pases nada a main sin mi visto bueno.»
>
> **En la PC:** servidor 0.13.0-F2.5 con la V30; modo Wi-Fi **encendido** (se apaga solo al reiniciar o apagar la PC, o con `modo-wifi.bat` y la letra S); la app 0.5.2 en la página de descarga (`http://192.168.18.20:8081`, la dirección puede cambiar). El celular del usuario seguía con la 0.5.1 a las 18:06.
>
> **Lo primero que sigue, en orden:**
> 1. Modelo: el usuario avisó (10/12, 18:39) que **solo le queda Opus 5.5 en Máximo**: se usa ese para todo (acabados, servidor y dominio). No recomendarle Fable 5.2 mientras no diga que volvió a tenerlo. **Uso:** el 10/12 a las 18:42 llevaba el 73 % de su uso semanal; se reinicia el **domingo 13/12 a las 7:00**. Ser económico (pocas capturas, cambios agrupados, mensajes cortos) y, si se pone justo, hacer **primero el servidor y el dominio** y después los acabados.
> 2. Pedir sus respuestas a las **tres preguntas de los acabados** (quedaron sin responder): (1) muchas alarmas a la vez (hallazgo 32): A) marcar varias y atenderlas con una sola nota (recomendado) o B) juntarlas en una sola alarma por sede; (2) hora de inicio de los turnos (hallazgo 48): A) fija, 07:00 y 19:00 (recomendado), o B) editable desde la consola, desde el día siguiente; (3) algo que haya notado en la página o la app.
> 3. **Acabados**, en la rama `acabados`: supervisores con varias zonas y por turno (D88, D99: unir la lista de Programación → Supervisores con sus cuentas; el de noche, las cuatro zonas; hoy cada cuenta tiene una sola zona); alarmas en grupo (32); conectar el radio por defecto de la geocerca, el cierre de sesión por inactividad y los días de retención de las ubicaciones (48); reloj fijo en `RelevosIT` (24); lo que diga en la pregunta 3. Doble filtro, instalar en la PC y su visto bueno antes de `main`.
> 4. **Dominio y servidor.** El usuario tiene la prueba gratuita de Google Cloud (US$ 300 por 90 días) y preguntó si sirve: sirve para instalar y para la prueba en campo, con estos cuidados ya explicados: pasar a cuenta pagada antes de que termine (si no, Google apaga y puede borrar el servidor; al pasar se conserva todo), Google no la recomienda para operación real (sin garantía de servicio), la región más cercana es Santiago (`southamerica-west1`) y los datos quedarían fuera del Perú (revisión del abogado, Ley 29733). El dominio se compra aparte.
>
> **Pendientes de antes:** que el usuario instale la app 0.5.2 y haga sus pruebas de la F2.4 y la F2.5 (informe F2 §8 a §10); devolver la confirmación de asistencia a 120 y la alerta a 50 (siguen en 720 y 690 para las pruebas); al terminar las pruebas, apagar el modo Wi-Fi y dar de baja S35; antes del despliegue, 130, 131 y 133; las pruebas de campo de 101, 102 y 111; el abogado y la revisión técnica externa.

**2026-12-10, 18:10: la F2 completa está en `main`** (avance rápido desde `f2.5-semana` con el visto bueno del usuario, «SI PASA A F2.5», 18:05). En la PC: servidor 0.13.0-F2.5 con la V30 (instalado 17:58), modo Wi-Fi **encendido** y app 0.5.2 en la página de descarga; el celular del usuario sigue con la 0.5.1 hasta que la instale. **Lo primero que sigue:** (1) que el usuario instale la app 0.5.2 y cuente cómo le fue (informe F2 §10, «Para la prueba del usuario»); (2) sus pruebas pendientes de la F2.4 y la F2.5 (§8 y §9) y las de campo (101, 102, 111); (3) preguntarle qué sigue: los pendientes de la consola (§3, punto 3; Fable 5.2, Alto) o el despliegue (F1.9, cuando contrate el servidor y el dominio). Pendientes de antes: devolver la confirmación de asistencia a 120 y la alerta a 50; al terminar las pruebas, apagar el modo Wi-Fi y dar de baja S35; antes del despliegue, 130, 131 y 133.

**2026-12-10, 18:00: revisión de seguridad de toda la F2 hecha** (rama `f2.5-semana`, todavía **fuera de `main`**): informe F2 §10, D213, hallazgos 124 a 133 (105 y 110 cerrados, 109 aceptado). Servidor 0.13.0-F2.5 con la **V30** (retención de 90 días de los intentos de activación), topes de reportes y ocurrencias, fotos de la app hasta 2048 px, tablero con solo las lecturas del turno; app de pruebas **0.5.2** (la emergencia no se pierde si el servidor pide esperar un minuto; el reporte se guarda con el tope). Lista de huellas de las dependencias de la app en `app-android/gradle/verification-metadata.xml` (para cambiar una versión: borrar el archivo, el filtro de la app imprime la lista nueva entre `=== HUELLAS-INICIO ===` y `=== HUELLAS-FIN ===`, y se sube). **Instalado en la PC a las 17:58** (6a46a16, con la V30; modo Wi-Fi encendido; app 0.5.2 en `C:\cecom-sisol\app-pruebas`). **Lo primero que sigue:** (1) que el usuario instale la app 0.5.2 en su celular; (2) pedir al usuario su visto bueno explícito para pasar `f2.5-semana` a `main` (no se pasa sin un «sí» claro); (3) sus pruebas pendientes (§8 y §9) y la prueba de campo de 101, 102 y 111. Pendientes antes del despliegue: 130 (actualizar el Android Gradle Plugin y org.json de las pruebas), 131 (tope por dirección en el proxy HTTPS) y 133 (R8). Siguen los pendientes de antes: devolver la confirmación de asistencia a 120 y la alerta a 50; al terminar las pruebas, apagar el modo Wi-Fi y dar de baja S35.

**2026-12-10, 17:45: app de pruebas 0.5.1** (rama `f2.5-semana`, servidor sin cambios: la PC sigue con 0.13.0-F2.5 y el modo Wi-Fi encendido): pantallas siempre claras y botones de colores distintos (D212, hallazgo 122, pedido del usuario) y el texto de la ubicación de la emergencia sin señal (hallazgo 123). Sigue lo mismo de la entrada de las 17:30.

**2026-12-10, 17:30: F2.5 terminada en la rama `f2.5-semana`** (encima de `main` = 59b5165): servidor 0.13.0-F2.5 (rutas de la app `GET /semana` y `GET /horas`; el tareo puede leer a un solo agente; «La pulsó a las…» de la emergencia tardía) y app de pruebas 0.5.0 («Mi semana», «Mis horas» y «¿Cómo se usa esta pantalla?»); D209 a D211; informe F2 §9; los 7 filtros en verde. **Lo primero que sigue:** (1) instalar en la PC y la app 0.5.0 en el celular; (2) la prueba del usuario (§9) y lo que le falta de la F2.4 (§8); (3) con su visto bueno, pasar `f2.5-semana` a `main`; (4) **la revisión de seguridad de toda la F2 con la máxima potencia**: avisarle antes para que la cambie (hallazgos abiertos 105, 109, 110, 111; bloqueo de versiones de dependencias y huellas de la app). Pendientes de antes: devolver la confirmación de asistencia a 120 y la alerta a 50 (siguen en 720 y 690), apagar el modo Wi-Fi y dar de baja S35 al terminar las pruebas.

**2026-12-10, 16:35: F2.4 en `main`** (avance rápido con el visto bueno del usuario, «Sí, pasa a la F2.4», 16:29). En la PC: versión 0.12.0-F2.4 (instalada 16:22), modo Wi-Fi **encendido** (`http://192.168.18.20:8081`), app 0.4.0 en `C:\cecom-sisol\app-pruebas` y en el celular del usuario (16:26). Su emergencia en turno llegó con su ubicación y se atendió (16:27 a 16:28). **Lo primero que sigue:** (1) sus pruebas pendientes de la F2.4 (informe F2 §8: ocurrencia con 2 fotos, emergencia fuera de turno después de las 19:00, ocurrencia sin Wi-Fi, teléfono de la central); si algo falla, corregir en una rama nueva con la skill `cecom-reporte-fallas` y pasar a `main` con su visto bueno; (2) la F2.5 (D38 «Mi semana», D46 «Mis horas», D64 ayuda en cada pantalla, hallazgo 115 y la revisión de seguridad de toda la F2): avisar modelo y esfuerzo (construir: Alto; la revisión: Extra alto) y máximo 3 preguntas. Pendientes de antes: devolver la confirmación de asistencia a 120 y la alerta a 50 (siguen en 720 y 690; suenan a las 19:00 del 10/12), apagar el modo Wi-Fi y dar de baja S35 al terminar las pruebas.

**2026-12-10, 16:15: F2.4 terminada en la rama `f2.4-ocurrencias`** (encima de `main` = 8b2b777, que ya tiene la F2.2 y la F2.3 con el visto bueno del usuario): servidor 0.12.0-F2.4 con V29 y app de pruebas 0.4.0 (ocurrencia con fotos y emergencia; D204 a D208; informe F2 §8). **Lo primero que sigue:** (1) instalar en la PC y la app 0.4.0 en el celular; (2) la prueba del usuario (§8 «Para la prueba del usuario»); (3) con su visto bueno, pasar `f2.4-ocurrencias` a `main`; (4) antes de la F2.5 (semana, horas, ayuda y revisión de seguridad de toda la F2), avisar modelo y esfuerzo (la revisión: Extra alto) y máximo 3 preguntas. Pendientes de antes: devolver la confirmación de asistencia a 120 y la alerta a 50 (siguen en 720 y 690), apagar el modo Wi-Fi y dar de baja S35 al terminar las pruebas; el número real de la central lo pone el usuario en Configuración.

**2026-12-10, 15:40: la alarma de la app 0.3.3 sonó fuerte en vibrador.** El usuario pidió seguir con la F2.4. Reportes de día devueltos a 180 min; **falta devolver la confirmación de asistencia a 120 y la alerta a 50** (siguen en 720 y 690 para la prueba de las 19:00) y, al final de las pruebas, apagar el modo Wi-Fi y dar de baja S35. `f2.2-ajustes` y `f2.3-reportes` **no están en `main`**: pasarlas solo con un «sí» explícito del usuario. Antes de programar la F2.4: aviso de modelo y esfuerzo y máximo 3 preguntas.

**2026-12-10, 15:40: app de pruebas 0.3.3** en la rama `f2.3-reportes` (D203: la alarma la toca la propia app con sonido fuerte y vibración, porque en el Xiaomi del usuario en vibrador solo salía la notificación; hallazgo 114). Falta: que el usuario la instale encima, pruebe «Probar la alarma» en la revisión del celular y la oiga en la ronda siguiente con la app cerrada y el celular en vibrador.

**2026-12-10, 14:55: app de pruebas 0.3.2** en la rama `f2.3-reportes` (D202: el aviso de ubicación sale solo la primera vez; hallazgo 113). El servidor no cambia. El celular del usuario quedó activo con la 0.3.1 a las 14:34 y su primer reporte (ronda de 14:30) se aceptó a las 14:35. Falta: copiar el APK 0.3.2 a `C:\cecom-sisol\app-pruebas` cuando lo entreguen los filtros, que el usuario lo instale encima (no pierde la sesión) y seguir con sus pruebas (§ siguiente).

**2026-12-10, 14:10: F2.3 terminada en la rama `f2.3-reportes`** (encima de `f2.2-ajustes`; ninguna de las dos está en `main`): servidor 0.11.0-F2.3 con V28 y app de pruebas 0.3.0 (reporte en cada ronda y confirmación de asistencia, con alarmas de despertador; D198 a D201; informe F2 §7). **Lo primero que sigue:** (1) instalar `f2.3-reportes` en la PC y la app 0.3.0 en el celular del usuario; (2) su prueba de las alarmas (pantalla apagada, app cerrada, sin Wi-Fi, confirmación «sí» y «no») y las 4 pruebas pendientes de la F2.2; (3) con su visto bueno, pasar `f2.2-ajustes` y luego `f2.3-reportes` a `main`; (4) antes de la F2.4 (ocurrencias y emergencia), avisar modelo y esfuerzo (§9: Extra alto la emergencia) y hacer máximo 3 preguntas (la de §15: ¿la emergencia fuera de turno envía la ubicación?); (5) al terminar las pruebas, **devolver los tiempos que se cambiaron para probar** (reportes de día cada 30 min → 180, de noche 150 y espera 10; confirmación 720 → 120 y alerta 690 → 50, en «Reportes y alertas»), apagar el modo Wi-Fi y dar de baja la sede S35. Instalada en la PC a las 14:07 (versión 0.11.0-F2.3, app 0.3.0 en `app-pruebas`, modo Wi-Fi encendido); el agente ficticio Iván quedó programado también el 11/12 de día en S35 para probar la confirmación (suena a las 19:00 del 10/12 con esos tiempos).

**2026-12-10, 13:20: F2.2 (e) instalada en la PC** (rama `f2.2-ajustes`, versión 0.10.2-F2.2e: agentes en el mapa, D196, y botones de la app según el servidor, D197; app de pruebas 0.2.2 en `C:\cecom-sisol\app-pruebas`). Modo Wi-Fi **encendido** (`http://192.168.18.20:8081`). El Xiaomi del usuario tiene la app 0.2.0. **Lo primero que sigue:** (1) que el usuario instale la 0.2.2 encima (misma llave, no hace falta desinstalar) y confirme que «Reportar mi llegada» ya no aparece con la llegada registrada; (2) anotar las 4 pruebas del celular (bloqueado, sin Wi-Fi, app cerrada, batería) en el informe F2 §6; (3) si todo va bien, pasar `f2.2-ajustes` a `main` (el usuario lo autorizó con «si va bien prosigue con todo»); (4) antes de la F2.3, avisar modelo y esfuerzo (§9: Fable 5.2 Alto) y hacer máximo 3 preguntas; (5) al terminar las pruebas, apagar el modo Wi-Fi y dar de baja la sede S35.

**2026-12-10, 12:20: F2.2 (c) en `main` e instalada en la PC; prueba de campo en curso; F2.2 (d) en la rama `f2.2-ajustes`** (agentes en el mapa, D196; app 0.2.1; versión 0.10.1-F2.2d). En la PC: versión 0.10.0-F2.2c, modo Wi-Fi **encendido** (`http://192.168.18.20:8081`), sede de prueba **S35 · PRUEBA APP (OFICINA)** en la oficina del usuario (1 agente de día) y el agente ficticio «Aguilar Huamán, Iván» con turno de día el 10/12 en S35 y la app activada en el Xiaomi del usuario. **Lo primero que sigue:** (1) anotar los resultados de las pruebas del celular que hace el usuario (bloqueado, sin Wi-Fi, app cerrada, batería) en el informe F2 §6; (2) instalar `f2.2-ajustes` en la PC (reinicia el servidor unos 3 minutos: avisar antes) y la app 0.2.1 encima de la actual; (3) su visto bueno para pasar `f2.2-ajustes` a `main`; (4) al terminar, apagar el modo Wi-Fi y dar de baja la sede S35 si ya no se usa.

**2026-12-10, 11:25: F2.2 parte (c), la app de pruebas 0.2.0, terminada y revisada a fondo en la rama `f2.2-llegada`** (envío de la ubicación en el turno, cola sin señal, espera sin GPS, avisos, «Reportar mi llegada» y relevo de equipos; D190 a D195; hallazgos 85 a 102 en el informe F2 §5). **Lo primero que sigue:** (1) el visto bueno del usuario para pasar `f2.2-llegada` a `main`; (2) instalar la versión 0.10.0-F2.2c en `C:\cecom-sisol` con el método seguro del Explorador y traer la app nueva de la rama `apk-pruebas` a `C:\cecom-sisol\app-pruebas`; (3) preparar la prueba de campo: una sede de prueba con un pin en el lugar de la PC (el celular debe estar en el mismo Wi-Fi), un agente ficticio con turno y el modo Wi-Fi encendido; (4) el usuario desinstala la app de pruebas anterior de su Xiaomi (la llave cambió, D186), instala la nueva, la activa con un código nuevo y prueba lo del informe F2 §5. Después: F2.3.

**2026-12-10, 10:33: F2.2 partes (a) y (b) terminadas y en `main`** (llegada del retén y del cambio de sede por la app, relevo de equipos, estado del celular; V27). Sigue la parte (c): la app.

**2026-12-10, 10:02: F2.2 parte (a), servidor, terminada en la rama `f2.2-llegada` con los 7 filtros en verde.** El repositorio es **público** desde hoy (D185) y la llave de la app de pruebas es un secreto de GitHub que creó el usuario (D186). Sigue la parte (b): llegada del retén y del cambio de sede, y estado del celular en la consola.

**2026-12-10, 09:00: F2.1 terminada y en `main`** (el usuario probó la app en su Xiaomi y dio su visto bueno). Sigue la F2.2; sus tres preguntas ya están respondidas (D177 a D179).

**Guardado el 2026-12-08, 17:10, a pedido del usuario, para continuar al día siguiente** (primera vez a las 16:50; después se preparó la prueba del celular, ver abajo). Todo está subido a GitHub (rama `f2.1-app`, commit `6c16d70`, siete filtros en verde) y copiado en `C:\cecom-sisol`.

> **Para retomar:** este archivo está al día **en la rama `f2.1-app`** (en `main` todavía está la versión anterior, porque nada pasa a `main` sin el visto bueno del usuario). Mensaje sugerido para abrir la conversación: «Continúo el proyecto CECOM SISOL. Conecta el repositorio riveragonzales1996-coder/cecom-sisol, cambia a la rama f2.1-app y lee docs/TRASPASO.md, docs/INFORME_PRUEBAS_F2.md y DECISIONES.md. Te cuento cómo me fue con la app en mi Xiaomi: … No pases nada a main sin mi visto bueno.»
>
> **Prueba del celular, ya preparada (08/12, 17:01):** Claude encendió el modo Wi-Fi en la PC y comprobó desde la PC que por el puerto 8081 salen la página de descarga, la app (200, 9.201.438 bytes) y las rutas del celular, y que la consola no pasa (404). El cortafuegos de Windows ya dejaba pasar el 8081 en redes privadas: no pidió permiso. Dirección de la PC ese día: `http://192.168.18.20:8081` (puede cambiar: `modo-wifi.bat` la muestra al encenderse). Para la prueba se generó un código para el agente ficticio **«Aguilar Medina, Andrés»** (nunca usó la app; vence el 09/12 a las 16:54; si venció, generar otro en Programación → Personal → «App…»). El usuario **todavía no hizo la parte del celular** (Claude no tiene acceso a su teléfono). Al guardar, Claude apagó el modo Wi-Fi ejecutando `instalar.bat`: para la prueba hay que volver a encenderlo con un doble clic en `modo-wifi.bat`.
>
> **Lo primero que sigue:** (1) el resultado de la prueba del usuario en su Xiaomi Redmi Note 15 Pro (manual §7.10); si algo falló, corregirlo con la skill `cecom-reporte-fallas`; (2) con su visto bueno, pasar `f2.1-app` a `main` por avance rápido; (3) empezar la F2.2 (llegada y ubicación): **sus tres preguntas ya están respondidas (D177 a D179)**, se programa directo, avisando antes el modelo. Fable 5.2 se agotó el 08/12: el usuario trabajará con **Opus 5.5 en Máximo** y no le importa gastar su límite.

Actualizado el 2026-12-08, 16:30: **F2.1 casi completa.** La primera parte (servidor y consola) está en `main`. La segunda (app Android, séptimo filtro y modo Wi-Fi) está en la rama `f2.1-app`, con los siete filtros en verde: falta que el usuario la pruebe en su celular (Xiaomi Redmi Note 15 Pro) y dé su visto bueno.

Leer primero, en este orden: este archivo, **`docs/DISENO_F2.md`** (el plano de la app), **`docs/INFORME_PRUEBAS_F2.md`** (lo hecho en la F2 y el contrato de las rutas del celular), `DECISIONES.md` (decisiones D1 a D176 y la sección «Estado»), `docs/INFORME_PRUEBAS_F1.8.md`, `docs/INFORME_PRUEBAS_F1.7.md` y `docs/PLAN_CONSTRUCCION.md`.

## 1. Dónde está todo

| Qué | Dónde | Estado |
|---|---|---|
| Código | GitHub, repositorio **público desde el 10/12** (D185) `riveragonzales1996-coder/cecom-sisol`, rama `main` | versión 0.10.0-F2.2b (F2.2 partes a y b), en `main` desde el 10/12 |
| App Android (F2.2 c) | rama `f2.2-llegada` (`app-android/`) | versión 0.10.0-F2.2c (app de pruebas 0.2.0); **esperando el visto bueno del usuario y su prueba de campo** |
| Archivo instalable de la app | rama `apk-pruebas` (la deja el séptimo filtro) y `C:\cecom-sisol\app-pruebas` | 0.2.0-pruebas en `apk-pruebas`; en la PC sigue la 0.1.0 hasta instalar la nueva |
| Instalación de pruebas | PC del usuario, `C:\cecom-sisol` (Docker), http://localhost:8080 | ver §8 |
| Decisiones | `DECISIONES.md` | al día hasta D195 |
| Diseño de la app | `docs/DISENO_F2.md` | en `main` |
| Pruebas y hallazgos | `docs/INFORME_PRUEBAS_F1.1.md` a `F1.8.md` y `F2.md` | hallazgos 1 a 102 |
| Manual | `docs/MANUAL_DE_USO.md` | al día hasta §7.11 (la app en el turno) |

Base de datos: migraciones V1 a V27. Pruebas: 496 de base de datos, las de Java (unidad e integración) y las de la app, todas en verde en GitHub.

## 2. Qué está construido (consola, F1.1 a F1.8)

Ingreso y usuarios; relevos con geocerca calculada en el servidor y excepción con motivo; doble turno, retén, cambio de sede y cobertura con autorización; mapa con sedes, pines e historial; importar agentes y sedes desde Excel; programación semanal, descanseros, supervisores y feriados; tareo con correcciones y Excel; reportes periódicos con alarma por omisión; confirmación de asistencia con alertas; emergencia; ocurrencias con foto; pantalla de configuración con tabla de permisos (solo lectura); parte diario; bitácora de solo agregar.

**Omitido por decisión del usuario:** el modo televisor (D158).

Todo lo que hará el celular hoy se prueba con la pestaña **Simulador** de la consola.

## 3. Qué sigue, en orden recomendado

1. ~~Tarea que borra las ubicaciones de más de 90 días~~ (hallazgo 49): **hecha** el 08/12 (D162, V24, informe F1.8 §5). Quedan para el despliegue la rotación de respaldos (56) y, para el abogado, el plazo del registro de consultas (55).
2. **F2: app Android: hecha y en `main` (F2.1 a F2.5 y la revisión de seguridad de toda la F2, 10/12; informe F2 §10).** Historia: F2.1 (ingreso): (a) servidor y consola, **hecho y en `main`**; (b) app Android, séptimo filtro y entrega del archivo instalable, y (c) modo Wi-Fi, **hechos en la rama `f2.1-app`**. Falta: que el usuario pruebe en su celular (manual §7.10) y, con su visto bueno, pasar `f2.1-app` a `main`. **Después, F2.2 (llegada y ubicación, Extra alto)**, que empieza con sus tres preguntas de `docs/DISENO_F2.md` §15. Luego F2.3 a F2.5 (`docs/DISENO_F2.md` §6). Antes de programar cada parte: resumir y hacer como máximo 3 preguntas.
3. **Pendientes de la consola (cerca de un día):** supervisor con varias zonas y por turno (D88, D99); agrupar o atender varias alarmas a la vez (hallazgo 32); conectar los cinco valores de configuración que el sistema todavía no lee (48); reloj fijo en dos pruebas de `RelevosIT` (24).
4. **F1.9: despliegue:** servidor y dominio contratados por el usuario, HTTPS, respaldos probados, avisos por n8n (emergencia y parte diario).
5. **Cierre:** prueba en campo, auditoría externa y revisión legal (Ley 29733).

**El sistema NO está listo para datos reales de personal.** Ninguna revisión hecha por Claude reemplaza una auditoría independiente.

## 4. Autorizaciones del usuario

- A `main` solo se pasa con su visto bueno expreso. La autorización «continúa con la F1.8 y súbelo a GitHub» valía solo para la F1.8, que ya terminó.
- **Respondida (08/12, 13:53):** nada pasa a `main` sin su visto bueno expreso, parte por parte (también en la F2).
- Nunca pedir ni aceptar el archivo `.env`. El usuario no escribe su contraseña en el chat y Claude no escribe contraseñas en ninguna pantalla.
- En la PC de pruebas, solo datos ficticios (sin DNI ni celulares reales) hasta el despliegue.
- **Wi-Fi (D165, 08/12):** autorizó abrir el sistema de su PC de pruebas a los equipos de su misma red, para probar la app en un celular. Debe ser una opción aparte; la instalación normal sigue cerrada. Construido así (D175): `modo-wifi.bat` abre **solo** las rutas del celular. La primera vez, Windows pide permiso de administrador para el cortafuegos: **ese «Sí» lo pulsa el usuario**, no Claude.
- El acceso de Claude a la carpeta `C:\cecom-sisol` y al Explorador de archivos se pide de nuevo en cada conversación.
- El repositorio es **público desde el 2026-12-10** (decisión del usuario, D185: los filtros de GitHub son gratis en repositorios públicos). Por eso **nunca** se suben datos reales (personas, DNI, celulares, dotación real), claves, el `.env` ni llaves de firma; la llave de la app de pruebas es un secreto del repositorio (D186). Los ajustes de seguridad de GitHub los cambia el usuario.

## 5. Preguntas abiertas al usuario

- ¿Sonó el aviso de emergencia en su prueba de las 12:47 del 08/12? (Claude no puede oír la PC.)
- ¿Al parte diario le falta algo de lo que él reporta a SISOL?
- D141, D154; D155 (¿el supervisor ve y atiende todas las ocurrencias o solo su zona, D58?); D160 (¿tabla de permisos editable?); D149 (¿atiende alertas de cualquier zona o solo la suya?).
- Anteriores: D118, D120, D115, D116, D100, D102; revisar las 32 abreviaturas de sedes; si el supervisor conserva `CAMBIO_SEDE_SOLICITAR`.
- De la app: las de `docs/DISENO_F2.md` §15 (se preguntan al empezar cada parte); D167 (cada 2 minutos), D172 (código de 24 horas), D174 (identificador de la app); el teléfono del centro de control.

## 6. Lo que le toca al usuario

- **Probar la app de pruebas en su celular** (Xiaomi Redmi Note 15 Pro), siguiendo el manual §7.10, y contar qué vio.
- Contratar el servidor y el dominio (referencia dada: US$ 30 a 90 al mes).
- Elegir las sedes y los agentes de la primera prueba en campo.
- Conseguir al abogado para el texto de consentimiento y la revisión legal.
- Ubicar en el mapa las sedes que faltan.

## 7. Lo que Claude no pudo comprobar

El sonido de la emergencia; las sesiones de supervisor y de operador en la PC (solo se probó con la del administrador); la impresión del parte diario. **La app en un celular real** (Claude no puede instalarla; riesgo 7 del diseño) y **el modo Wi-Fi en Windows**: el cortafuegos, la red «privada» y la conexión desde el celular solo los puede probar el usuario (en el filtro de GitHub se probó en Linux, sin cortafuegos).

## 8. Datos de prueba que quedaron en la PC (todos ficticios)

Turno de prueba del 08/12 con dos relevos validados en S01; turno nocturno siguiente programado con 71 confirmaciones, un «no iré» atendido y dos alertas «No confirmó» sin atender (para que el usuario pruebe); alarmas de reporte de las 13:10 y 16:10 de dos agentes; emergencias atendidas; una ocurrencia atendida con 2 fotos. La configuración quedó en sus valores por defecto (180/150/10; 120/50; 3 fotos). **App del agente (08/12, versión 0.9.0-F2.1c instalada hacia las 16:40):** el agente ficticio «Aguilar Huamán, Iván» se activó y se bloqueó varias veces en las pruebas de Claude (queda «Sin celular registrado» y con el aviso 0.1 aceptado); los otros 147 agentes, «Sin activar». El modo Wi-Fi se encendió para preparar la prueba (17:01) y quedó **apagado** al guardar (17:10). Código pendiente para «Aguilar Medina, Andrés» hasta el 09/12 a las 16:54. La app de pruebas está en `C:\cecom-sisol\app-pruebas` (compilada del commit `8ea7fe2`, SHA-256 `274953e2…a020`).

## 9. Modelo recomendado al usuario para la app

Por parte de la F2: **F2.1 Extra alto · F2.2 Extra alto · F2.3 Alto · F2.4 Extra alto la emergencia y Alto lo demás · F2.5 Alto y Extra alto la revisión de seguridad** (siempre Fable 5.2; `docs/DISENO_F2.md` §6). Si se agota, Opus 5.5 en Extra alto. Probar en celulares reales desde la F2.1. El diseño inicial ya se hizo en Máximo (08/12).

**Pedido del usuario (2026-12-08): avisarle cuándo conviene subir la potencia**, para que él cambie el modelo o el esfuerzo antes de empezar esa parte. Al iniciar cada parte, decirle en una línea qué modelo y qué esfuerzo conviene y por qué. Guía:

| Cuándo | Modelo y esfuerzo |
|---|---|
| Textos, manual, ajustes pequeños de pantalla | Opus 5.5, Medio |
| Pantallas y funciones normales de la app o la consola | Fable 5.2, Alto |
| Ubicación en segundo plano, envío sin señal, ingreso y sesiones, emergencia, revisión de seguridad de cada fase | Fable 5.2, Extra alto |
| Una falla que sigue sin resolverse después de dos intentos; la revisión final antes de datos reales; el diseño inicial de la app | Fable 5.2, Máximo (solo para esa parte, luego volver a bajar) |

## 10. Notas técnicas para quien continúe

**Entorno.** Java 21, Spring Boot 4.2.0, JdbcClient, Flyway, PostgreSQL 16 con candados por disparadores. Consola en JavaScript sin librerías: todo texto se pinta con `textContent` mediante `CECOM.nodo`; las llamadas van por `CECOM.api`.

**Pruebas con hora controlada.** Los servicios tienen métodos públicos que reciben la hora (`Instant ahora`). Las pruebas de integración insertan sus filas en fechas que ninguna otra usa (2031-03-10 reportes, 2031-04-07 asistencia, 2021-03-15 parte diario). El revisor automático (`RevisorDeReportes`) está apagado en el perfil de pruebas.

**App Android (`app-android/`).** Se compila solo en el séptimo filtro. La lógica sin Android se prueba aquí: `bash herramientas/probar_logica_app.sh` (usa el Kotlin y el JUnit que trae `/opt/gradle/lib`). El archivo instalable se trae con `git fetch origin apk-pruebas:refs/remotes/origin/apk-pruebas` y `git archive refs/remotes/origin/apk-pruebas | tar -x -C /tmp/apk`; antes de entregarlo, comprobar su huella (`sha256sum -c`) y que la firma sea la de la llave de pruebas (huella en `app-android/firma-pruebas/LEEME.md`; desde el 10/12 es otra llave, que el usuario crea con `crear-llave-pruebas.bat` y que solo existe como secreto del repositorio; Claude nunca la ve ni la mueve; la app firmada con la antigua se desinstala antes). Se deja en `C:\cecom-sisol\app-pruebas\cecom-agente-pruebas.apk`, desde donde el celular la descarga con el modo Wi-Fi. Compose 1.13 exige compilar con Android 37.1 (`compileSdk { version = release(37) { minorApiLevel = 1 } }`).

**Los nueve filtros (GitHub Actions, `doble-filtro.yml`).** El noveno, «celular», enciende un Android virtual contra el sistema recién instalado en la máquina de pruebas (nunca el servidor real) y toca la app como una persona (`herramientas/celular_virtual.py`, D265): corre al pasar a `main` y cuando se pide a mano, no en cada subida a una rama. Guarda las capturas de pantalla en el archivo `celular-virtual` de la corrida. Actualiza desde la app que hoy tienen los agentes: cuando ya tengan otra, hay que cambiar ese commit en el filtro.
- Estado: `gh run list -R riveragonzales1996-coder/cecom-sisol --branch RAMA --limit 1 --json databaseId,headSha,status,conclusion`.
- Si `gh run view --log-failed` sale vacío: `gh api repos/riveragonzales1996-coder/cecom-sisol/actions/jobs/ID/logs`.
- Casi todo commit nuevo de Java falla una vez por formato. El registro trae el parche entre las marcas `FORMATO-INICIO` y `FORMATO-FIN` (base64 de un gzip): quitar las marcas de hora, decodificar, descomprimir y aplicar con `git apply`.
- La prueba `ProhibicionesTest.sinSecretos` rechaza cualquier línea donde una palabra como contraseña, secreto o token (en español o inglés) vaya seguida de dos puntos o del signo igual y de seis o más letras o números. Elegir otros nombres de variable.
- A `main` se pasa por avance rápido: comprobar que `origin/main` es ancestro del commit y empujar ese commit a `main`; después esperar los filtros de `main`.

**Base de datos local.** `bash herramientas/bd_local.sh` (desde la raíz del repositorio) y luego `python3 -I db/pruebas/probar_bd.py --host /tmp/pgsock --port 55432`. Maven y Gradle no están disponibles fuera de GitHub: Java y la app Android se compilan solo en los filtros.

**Lo que la conexión de Claude con GitHub no permite** (comprobado el 08/12): descargar los archivos que guarda GitHub Actions (`gh run download`), crear o leer secretos de Actions, y las órdenes de `gh` que usan GraphQL (por ejemplo `gh release list`; usar `gh api repos/...`). Sí permite: `git` (traer y subir ramas), `gh run list`, `gh run view` y leer registros con `gh api .../actions/jobs/ID/logs`. Por eso el archivo instalable de la app se entregará por una rama aparte (`docs/DISENO_F2.md` §13).

**Instalar en la PC del usuario.** Copiar los archivos cambiados a `C:\cecom-sisol` (misma estructura; un archivo que ya existe hay que leerlo antes con `device_stage_files` para poder reemplazarlo; la carpeta `.github` de la PC está protegida y no se puede escribir, y no hace falta; `app-android/` tampoco se copia: la PC no la usa) y ejecutar `instalar.bat` desde el Explorador de archivos. El servidor tarda cerca de 160 segundos en volver. Recargar la página antes de comprobar. La sesión del administrador se mantiene entre instalaciones.

**Cuidado al usar el Explorador (incidentes del 08/12, dos veces):** puede haber **dos** ventanas del Explorador (una en `cecom-sisol` y otra en «Inicio»). La captura muestra una y el primer clic trae la otra al frente: un doble clic a ciegas cae sobre un archivo reciente del usuario (la primera vez se abrió un Excel suyo; la segunda quedó seleccionado otro; ninguno se modificó). **La captura previa no basta.** Método que funciona: 1) un clic simple en «Disco local (C:)» del panel izquierdo y captura; 2) doble clic en la carpeta `cecom-sisol` y captura; 3) **un clic simple** sobre la fila `instalar` («Archivo por lotes») y captura para ver que quedó seleccionada en esa ventana; 4) recién entonces el doble clic. La captura siguiente debe avisar que se ocultó «Símbolo del sistema» o «Terminal»: esa es la señal de que el instalador arrancó. Después, soltar el control (`computer_release_lock`). Si el antivirus del usuario (Qhsafetray) queda al frente, bloquea los clics: volver a traer el Explorador al frente.

**Reglas de negocio que no se rompen:** ver la skill `cecom-reglas-proyecto` y el inicio de `DECISIONES.md`.
