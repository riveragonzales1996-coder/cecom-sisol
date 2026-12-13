# Informe: ¿la app de los agentes puede publicarse en Google Play?

Hecho el 2026-12-13 (hora de Lima) a pedido del usuario. Revisada la app **0.6.4** (versionCode 17) de la rama `muro-inicio` contra las reglas de Google Play vigentes ese día. Las reglas de Google cambian: **volver a comprobar las fuentes (§8) antes de enviar la app.**

**Decisión del usuario (D232):** la publicación en Google Play se deja para la semana del 14/12. Mientras tanto, la app se sigue instalando desde https://cecomcontrol.com/app/ para la prueba en campo.

## 1. Respuesta corta

**Todavía no cumple.** La app no necesita rediseño: lo que falta está alrededor de ella (una marca en la app, la política de privacidad, declaraciones ante Google, una cuenta de demostración, la versión definitiva firmada y la cuenta de desarrollador). Además hay tres puntos donde Google podría objetar aunque todo lo demás esté completo (§4).

Este informe no garantiza la aprobación: la decide Google al revisar la app.

## 2. Lo que ya cumple

| Requisito | Cómo lo cumple la app | Dónde se ve |
|---|---|---|
| Versión de Android objetivo: nivel 36 para apps nuevas desde el 31/08/2026 | `targetSdk = 36` | `app-android/app/build.gradle.kts` |
| No pedir ubicación «todo el tiempo» sin necesidad | No declara `ACCESS_BACKGROUND_LOCATION`. Envía solo durante el turno, con un servicio en primer plano de tipo ubicación | `AndroidManifest.xml`, `ServicioTurno` |
| Aviso fijo mientras la app rastrea | El servicio del turno muestra su notificación mientras envía | `ServicioTurno` |
| Explicación y consentimiento dentro de la app | Pantalla «Uso de tu ubicación» con «He leído», «Acepto», «No acepto» y «Ya no acepto» | `ui/Pantallas.kt` (`PantallaAviso`) |
| Solo conexión cifrada | `cleartextTrafficPermitted="false"` en la app real | `res/xml/red.xml` |
| Permisos mínimos | No pide cámara, contactos ni almacenamiento. La foto la toma la cámara del sistema | `AndroidManifest.xml` |
| Sin publicidad ni librerías de terceros | Solo AndroidX, Compose y corrutinas de Kotlin (D169) | `build.gradle.kts` |
| Sin copias de los datos fuera del celular | `allowBackup="false"` y reglas de extracción que lo excluyen todo | `AndroidManifest.xml`, `res/xml/extraccion.xml` |
| Páginas de memoria de 16 KB | La app no trae código nativo | — |

## 3. Lo que falta

| # | Qué falta | Qué pide Google | Estado hoy | Quién | Esfuerzo |
|---|---|---|---|---|---|
| 1 | Marca de «app de monitoreo» y decirlo en la tienda | Solo admite apps que vigilan a otra persona si son de padres a hijos o de empresa a empleados. Exige la marca `isMonitoringTool` en la app (valor `enterprise_management`), aviso fijo, icono propio y que la descripción de la tienda declare el rastreo. No puede presentarse como herramienta de espionaje ni ocultarse | La marca no está en el manifiesto | Claude | Menos de una hora |
| 2 | Política de privacidad pública y enlace dentro de la app | Enlace en la ficha de la tienda y dentro de la app, en una dirección pública, que no sea un PDF y que diga qué datos se recogen, para qué y con quién se comparten | No existe la página. El aviso de la app todavía se muestra como «Borrador pendiente de revisión legal» | Claude monta la página; el abogado aprueba el texto | Medio día, más la revisión legal |
| 3 | Declaración de ubicación | Declaración en la consola de Play para usar la ubicación; la de ubicación precisa pasa a ser obligatoria para todos | Sin hacer (no hay cuenta) | Claude redacta; el usuario la envía | Una hora |
| 4 | Declaración de los servicios en primer plano, con video | Una declaración por cada tipo de servicio en primer plano (aquí: ubicación y reproducción de medios), con su caso de uso y un video corto que lo muestre | Sin hacer | Claude redacta; el usuario graba el video en su celular | Una hora, más el video |
| 5 | Cuenta de demostración para el revisor | Datos de acceso que sirvan en cualquier momento, que se puedan volver a usar y que funcionen desde cualquier país | Hoy se entra con un código de un solo uso y la llegada exige estar dentro de la geocerca de una sede de Lima | Claude | Medio día (necesita diseño: no debe abrir una puerta en el sistema real) |
| 6 | La app definitiva | Formato de Play (paquete AAB) y firma con llave propia | Lo que se reparte es la versión **de pruebas**: identificador `pe.cecom.agente.pruebas`, llave de pruebas y modo de pruebas encendido. El filtro de GitHub no compila la definitiva | Claude; el usuario crea y guarda la llave (no pasa por Claude, como en D186) | Medio día |
| 7 | Formulario «Seguridad de los datos» | Declarar qué datos recoge la app y para qué | Sin hacer. Ayuda que la app no tenga librerías de terceros | Claude prepara las respuestas | Una hora |
| 8 | Ficha de la tienda | Icono de 512 px, capturas de pantalla, descripción corta y larga, clasificación de contenido y público objetivo | Sin hacer | Claude prepara; se llena con el usuario | Dos horas |
| 9 | Cuenta de desarrollador de Google | Pago único de US$ 25. Cuenta de organización: número D-U-N-S de la empresa y documentos. Cuenta personal nueva: antes de publicar, prueba cerrada con al menos 12 personas durante 14 días seguidos | Sin abrir | El usuario | Depende de Google y de la entidad que da el D-U-N-S |

## 4. Tres puntos donde Google podría objetar

1. **Ubicación durante un turno de 12 horas.** La política dice que la ubicación tomada con un servicio en primer plano debe iniciarla el usuario y ser temporal. El agente la inicia al marcar su llegada, pero dura todo el turno. Google podría tratarla como ubicación en segundo plano, que tiene su propia declaración y una revisión más estricta. Preparar desde el inicio la explicación: seguridad del agente, relevo validado por geocerca, rastreo solo en turno y con consentimiento.
2. **La alarma que suena como despertador (D203).** Usa un servicio en primer plano de tipo «reproducción de medios», pensado para música o video. Puede ser objetado. Alternativas a evaluar: una notificación de alarma con sonido propio, o justificar el uso en la declaración.
3. **El permiso para saltar el ahorro de batería** (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`). Android lo reserva a casos de uso aceptables y el análisis de la app ya lo avisa. Si lo objetan, la alternativa es llevar al agente a la pantalla de ajustes de batería sin usar ese permiso (un paso más para el agente).

Ninguno de los tres obliga a cambiar cómo trabaja el agente; sí pueden obligar a cambiar cómo lo hace la app por dentro.

## 5. Instalar sin Google Play: riesgos

Instalar uno por uno o desde https://cecomcontrol.com/app/ es lo mismo desde el punto de vista técnico. Sirve para la prueba en campo. Riesgos:

| # | Riesgo | Qué hacer |
|---|---|---|
| 1 | **Google exigirá registro también fuera de Play.** La verificación de desarrolladores empieza a extenderse a todo el mundo en enero de 2027 y durante 2027 alcanzará a todas las formas de instalar. Sin registro, el celular bloqueará la instalación salvo un paso avanzado en los ajustes | Abrir la cuenta de desarrollador de todos modos |
| 2 | **Hoy se reparte la app de pruebas.** Si los 140 agentes la instalan y luego se pasa a la definitiva, todos deben desinstalar, instalar y activarse de nuevo | Preparar la app definitiva (punto 6 de §3) antes del reparto a los 140 |
| 3 | **Actualizaciones a mano.** El servidor exige una versión mínima: quien no actualice se queda sin usar la app | Avisar con días de margen antes de subir la versión mínima |
| 4 | **Avisos de seguridad al instalar** y permiso de «instalar apps desconocidas»; alguien podría pasar un archivo falso | Regla: instalar solo desde cecomcontrol.com/app, nunca un archivo reenviado |
| 5 | **Para vender el sistema**, otra empresa esperará la app en Google Play | Mantener Play como meta |

Lo que no cambia: la app habla solo con el servidor por conexión cifrada, y Android rechaza una actualización firmada con otra llave.

## 6. Plan para la semana del 14/12

En este orden. Todo en una rama aparte; nada pasa a `main` sin el visto bueno del usuario.

1. **Usuario:** pedir el número D-U-N-S de la empresa y abrir la cuenta de desarrollador (organización). Es lo más lento; empezar primero.
2. **Claude:** marca `isMonitoringTool` y enlace a la política dentro de la app (puntos 1 y 2).
3. **Claude:** página pública de la política de privacidad en cecomcontrol.com; **abogado:** texto definitivo del aviso y de la política.
4. **Claude, con preguntas al usuario antes de programar:** cuenta de demostración para el revisor (punto 5).
5. **Claude y usuario:** llave definitiva y compilación de la app real en el filtro de GitHub (punto 6).
6. **Claude:** decidir con el usuario qué hacer con la alarma y con el permiso de batería (§4, puntos 2 y 3) antes de enviar, no después de un rechazo.
7. **Claude y usuario:** declaraciones, video, formulario de datos y ficha de la tienda (puntos 3, 4, 7 y 8).
8. Enviar primero a **prueba interna** de Play; a producción, después de la revisión completa de pruebas y seguridad que pidió el usuario.

Modelo recomendado para este trabajo: Fable 5.2 en esfuerzo Alto; Extra alto para la cuenta de demostración (toca el ingreso) y para la llave definitiva.

## 7. Qué debe validar una persona responsable

- **Abogado:** el texto del aviso y de la política de privacidad (Ley 29733 y su reglamento), y si el consentimiento basta como base legal en una relación laboral.
- **Auditor externo:** la app y las rutas del celular antes de usar datos reales del personal.
- Publicar en Google Play no reemplaza ninguna de las dos cosas. La revisión de Google mira sus propias reglas, no la seguridad del sistema ni la ley peruana.

## 8. Fuentes (consultadas el 2026-12-13)

- Nivel de Android objetivo: <https://support.google.com/googleplay/android-developer/answer/11926878>
- Ubicación y declaración en la consola: <https://support.google.com/googleplay/android-developer/answer/16585319> y <https://support.google.com/googleplay/android-developer/answer/9799150>
- Ubicación precisa y botón de ubicación: <https://support.google.com/googleplay/android-developer/answer/17033915>
- Servicios en primer plano: <https://support.google.com/googleplay/android-developer/answer/13392821> y <https://support.google.com/googleplay/android-developer/answer/16559646>
- Apps de monitoreo y la marca `isMonitoringTool`: <https://support.google.com/googleplay/android-developer/answer/12955211>
- Política de privacidad, acceso para la revisión y permisos: <https://support.google.com/googleplay/android-developer/answer/9859455> y <https://support.google.com/googleplay/android-developer/answer/15748846>
- Seguridad de los datos: <https://support.google.com/googleplay/android-developer/answer/10787469>
- Tipos de cuenta y D-U-N-S: <https://support.google.com/googleplay/android-developer/answer/13634885>
- Prueba de 12 personas y 14 días (cuentas personales nuevas): <https://support.google.com/googleplay/android-developer/answer/14151465>
- Pago de registro: <https://support.google.com/googleplay/android-developer/answer/6112435>
- Ahorro de batería: <https://developer.android.com/training/monitoring-device-state/doze-standby>
- Verificación de desarrolladores en 2027: <https://developer.android.com/blog/posts/android-developer-verification-2027> y <https://developer.android.com/developer-verification>
