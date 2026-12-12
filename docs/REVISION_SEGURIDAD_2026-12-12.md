# Revisión de seguridad y auditoría · 12/12/2026

A pedido del usuario («pasa otro filtro de seguridad y auditoría a todo», 12:48). Alcance: **todo lo que cambió desde la última revisión completa** (F2, 10/12: informe F2 §10) y **lo que importa ahora que el sistema está en internet**: servidor y despliegue (F1.9), acabados (F1.10: D215 a D220), dominio y app (F1.11: D221 a D226) y la alerta «salió de su puesto» (D227 a D229). Son 27 commits y unos 4.400 líneas en 80 archivos sobre `main`. Además se revisó **el servidor real** (cecomcontrol.com) desde fuera y por dentro (solo lectura).

> Esta revisión la hace el mismo equipo que construye el sistema: **no reemplaza una auditoría independiente**, que sigue pendiente antes de cargar el personal real.

## Filtro 1: estructura y ejecución

| Comprobación | Resultado |
|---|---|
| Compila y arranca | Sí: los 9 filtros de GitHub en verde (01cd12d) y el servidor responde (`/actuator/health` UP). |
| Pruebas de base de datos | 569 de 569 |
| Pruebas Java | 99 de unidad y 95 de integración (todas pasan) |
| App Android | compila, pruebas en verde, análisis de Android con 30 avisos (los mismos de antes; ninguno de seguridad) |
| Prototipo (mockup) | todas pasan |
| Secretos (gitleaks, 238 commits) | ninguno |
| Marcadores de relleno, funciones sin definir | ninguno |

## Filtro 2: seguridad y reglas de negocio

| # | Punto | Estado | Nota |
|---|---|---|---|
| 1 | Permisos en el servidor | OK | Las rutas nuevas exigen permiso en el servidor: descargar todo (solo ADMIN), horario de los turnos (CONFIG_EDITAR), fuerza mayor (solo ADMIN, comprobado dos veces), alertas de salida (ver: PULSO_VER; atender: ALERTA_SILENCIAR). El televisor no entra. Los supervisores con varias zonas (D217) se comprueban con `esDeSuZona` en todas las autorizaciones. |
| 2 | Autenticación | **FALLA → corregida** | Argon2id, bloqueo por intentos y límites por conexión y por celular, sin cambios. En el servidor hay un solo usuario de consola (admin.cecom) y ya cambió su clave temporal. **Hallazgo 134** (abajo): cada visita sin ingresar dejaba una sesión en la base por 30 días. |
| 3 | Inyección | OK | Consultas parametrizadas (la exportación arma el nombre de la tabla desde el catálogo y lo valida). Sin `innerHTML` ni `eval` en la consola; CSP estricta sin scripts en línea. El CSV neutraliza las fórmulas (`=`, `+`, `-`, `@`) y el Excel guarda los textos como texto. |
| 4 | Geocerca | OK | La calcula el servidor. D228 pide al celular una ubicación más reciente, pero nunca cambia una lectura; las de mala precisión no abren ni cierran alertas; la hora real se guarda. |
| 5 | Bitácora | OK | Quedan registradas la salida del puesto, el regreso, la atención (con nota), la descarga completa, el horario de los turnos y la fuerza mayor. |
| 6 | Excepciones | OK | La fuerza mayor exige ADMIN y motivo (10 letras o más), y la base tiene sus propios candados (V32). |
| 7 | Secretos | OK | `.env` del servidor solo para root (600), claves al azar; el respaldo pasa la clave por la entrada estándar. La llave de pruebas de la app es un secreto de GitHub. |
| 8 | Datos personales | OK, con un pendiente legal | Rastreo solo en el turno; ubicaciones y fotos se borran a los 90 días; registro de quién consulta ubicaciones. **Hallazgo 140**: el aviso de uso de la ubicación debería mencionar la alerta de salida. |
| 9 | Transporte y respaldo | OK | Solo TLS 1.2 y 1.3; HTTP pasa a HTTPS (308); HSTS de 1 año; cookies `__Host-`, Secure, HttpOnly, SameSite=Strict. Respaldo diario y restauración comprobada en cada actualización (hoy, 12:40) y cada domingo. Copia diaria del disco en Google Cloud. |
| 10 | Casos límite | OK | Sin señal no abre alerta; reloj del celular desfasado: vale la hora del servidor; cambio de sede: la alerta empieza de cero; últimos 10 minutos del turno sin alertas; usuario bloqueado: pierde la sesión en la siguiente petición. |
| 11 | Dependencias | **Pendiente** | Servidor: Spring Boot 4.2.0 y Bouncy Castle 1.87 al día, pero **hallazgo 138**: el escáner del servidor solo revisa 1 de sus 15 dependencias. App: **hallazgo 130** (herramientas de compilación con avisos conocidos). |
| 12 | Exportaciones | OK | El ZIP deja fuera sesiones, claves, huellas y secretos; solo el ADMIN lo descarga y queda en la bitácora. Lleva datos personales: el LEEME lo advierte. |

## Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 134 | Cada visita **sin ingresar** a una ruta protegida creaba una sesión en la base **por 30 días** (D215). En el servidor había 398 sesiones y 395 eran de visitas anónimas (robots de internet), en un solo día. Un abuso podía llenar el disco y dejar sin consola al centro de control. | **Alta** | `SeguridadConfig`, `application.yml` | Las peticiones rechazadas ya no crean sesión. Las sesiones sin ingresar vencen a los 30 minutos; las de quien ingresa siguen durando 30 días (D215). V34 acorta las que ya existían. Prueba nueva en `IngresoYUsuariosIT`. | **Corregido** |
| 135 | El cortafuegos de Google Cloud deja abierto **SSH (22) a todo internet**, y una regla de **escritorio remoto (3389)** que no se usa. En 24 horas hubo **820 intentos fallidos** de entrar por SSH. El servidor solo acepta llaves (sin contraseña, sin root), así que no entraron. | Media | Google Cloud, reglas `default-allow-ssh` y `default-allow-rdp` | Con el visto bueno del usuario (13:23, «sí, cierra esa puerta»): regla nueva `cecom-ssh-iap` (SSH solo desde Google, 35.235.240.0/20, con la cuenta de Google del proyecto), borradas `default-allow-ssh` y `default-allow-rdp`, y `crear-servidor-gcp.sh` entra por IAP (`--tunnel-through-iap`) y deja así cualquier proyecto nuevo. | **Corregido** |
| 136 | El servidor real corre una **rama que todavía no está en `main`** (`alerta-fuera-zona`), y la página de la app publica lo que deja **la última subida de cualquier rama**. | Media | `instalar-servidor.sh`, trabajo `entregar-app` | Con el visto bueno, pasar a `main` y actualizar el servidor desde `main`. Antes del personal real: publicar la app solo desde `main`. | **Pendiente** |
| 137 | La página de la app entrega la **versión de pruebas**: acepta http en la red local, deja cambiar la dirección del servidor y usa la llave de pruebas. | Media | `cecomcontrol.com/app` (D222) | Crear la llave real y publicar la app real (servidor fijo, solo https). | **Pendiente** (conocido, D222) |
| 138 | El escáner de dependencias del servidor (OSV) **solo revisa 1 de 15**: las demás toman su versión de Spring Boot y el escáner no las resuelve. «Sin problemas» no prueba nada. | Media | `doble-filtro.yml` (filtro seguridad) | Escanear la lista completa (SBOM con CycloneDX) en el filtro. | **Pendiente** |
| 130 | La app se compila con herramientas que tienen avisos conocidos (Guava, Bouncy Castle 1.80, jose4j, jdom2, el plugin de Kotlin y `org.json` de las pruebas: 1 crítico y 4 altos). Son de la **compilación**, no viajan en la app del celular. | Baja | `app-android/gradle/verification-metadata.xml` | Actualizar el Android Gradle Plugin, el de Kotlin y `org.json`. | **Pendiente** (desde el 10/12) |
| 139 | La página de la app (la sirve Caddy) no llevaba HSTS ni protección contra marcos. Además, al actualizar, Caddy seguía con su configuración vieja: un cambio del Caddyfile no se aplicaba. | Baja | `despliegue/Caddyfile`, `instalar-servidor.sh` | Se agregaron HSTS, `X-Frame-Options` y `Referrer-Policy`; el instalador reinicia Caddy en cada actualización. | **Corregido** |
| 140 | La alerta de salida (D227 a D229) es un uso nuevo de la ubicación del turno. El aviso que acepta el agente no la menciona. | Media (legal) | Texto del aviso (`texto_consentimiento`) | Agregar una frase al aviso (versión nueva, el agente la vuelve a aceptar) y que lo revise el abogado (Ley 29733). | **Pendiente**: lo decide el usuario con su abogado |

## Qué se corrigió
- **Hallazgo 134** (alta): sesiones sin ingresar (código, V34 y prueba automática).
- **Hallazgo 139** (baja): cabeceras de seguridad de la página de la app.
- **Hallazgo 135** (media): SSH ya no está abierto a internet; solo se entra desde Google (IAP).
- Recomendación al usuario: verificación en dos pasos en sus cuentas de Google y de GitHub (quien entre a ellas puede manejar el servidor).

## Qué queda pendiente
1. **136 y 137**: pasar a `main` lo aprobado, actualizar el servidor desde `main` y publicar la app real con la llave real.
2. **138 y 130**: escáner completo de dependencias del servidor y actualizar las herramientas de la app.
3. **140**: frase de la alerta en el aviso de ubicación y revisión legal.
4. **Antes del personal real**: dar de baja los agentes de prueba (DNI 0000000x), devolver S20 a 0 agentes y los radios de prueba (Mirones a 105 m).
5. Siguen de antes: auditoría independiente, revisión legal (Ley 29733) y el plazo del registro de consultas (hallazgo 55).

## Qué debe revisar una persona técnica externa
- La configuración de Google Cloud (IAM, SSH, copias del disco) y del servidor (Debian, Docker, Caddy).
- El riesgo aceptado de D215 (la consola no se cierra sola): quien robe la cookie de sesión tiene hasta 30 días; hay que bloquear la PC al alejarse.
- Una prueba de intrusión de la consola y de las rutas de la app.
