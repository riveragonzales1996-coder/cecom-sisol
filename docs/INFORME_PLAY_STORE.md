# Informe: ¿la app de los agentes puede publicarse en Google Play?

Hecho el 2026-12-13 (hora de Lima) a pedido del usuario. Revisada la app **0.6.4** (versionCode 17) de la rama `muro-inicio` contra las reglas de Google Play vigentes ese día. Las reglas de Google cambian: **volver a comprobar las fuentes (§8) antes de enviar la app.**

**Decisión del usuario (D232):** la publicación en Google Play se deja para la semana del 14/12. Mientras tanto, la app se sigue instalando desde https://cecomcontrol.com/app/ para la prueba en campo.

## 0. Actualización del 2026-12-30 (manda sobre lo de abajo)

Revisada la app **0.6.19** (versionCode 32), a pedido del usuario: «ahora lo que sigue es quiero ponerlo en la play store». Decidió (D285): **cuenta de la empresa**, unos **200 agentes** y después venderla. La empresa **todavía no tiene número D-U-N-S**.

**Límite de esta revisión:** desde esta sesión no se pudieron abrir `support.google.com` ni `play.google.com`; lo que sale de ahí se leyó a través del buscador. Lo de `developer.android.com` sí se leyó directo. Antes de pagar o enviar, volver a leer las páginas.

### Cómo repartirla
- **Pública en Google Play, limitada a Perú.** La prueba interna admite 100 personas: sirve para el piloto, no para 200. La app privada de empresa (Google Play administrado) exige un sistema de gestión y un perfil de trabajo en cada celular, y no se puede pasar a pública: no sirve si se va a vender.
- «Pública» quiere decir que cualquiera la ve en la tienda; sin el código de activación nadie entra.

### La cuenta (lo más lento)
- El **D-U-N-S es gratis** y puede demorar **hasta 30 días hábiles** (unas seis semanas). Para el Perú atiende CIAL Dun & Bradstreet. Antes de pedirlo, buscar si la empresa ya tiene uno.
- Nombre legal y dirección deben ser **idénticos** en el D-U-N-S, los documentos y el perfil de pagos. Piden el documento de registro de la empresa, el del representante y una página web de la empresa. Hay que comprobar que la web es suya en Google Search Console, antes de comprobar el teléfono. La portada actual del sistema no sirve: solo muestra el ingreso.
- Google **muestra al público** el nombre legal, la dirección, un correo y un teléfono: usar los de la empresa, no personales. Que muestre también el D-U-N-S no se pudo confirmar.
- Si el titular es un consorcio, confirmar antes con el contador y el abogado que pueda tener la cuenta y de quién queda la app cuando termine el contrato.

### Qué cambia de lo que decía el informe
| Tema | Antes | Ahora |
|---|---|---|
| §4.1, justificación de la ubicación | «Relevo validado por geocerca» | Desde el **27/01/2027** la geocerca deja de ser un uso aprobado para el servicio en primer plano. Justificarla como **ubicación en tiempo real durante el turno**. Ese día es obligatoria también la declaración de ubicación precisa |
| §4.1, quién inicia el envío | «El agente la inicia al marcar su llegada» | **No es así:** empieza sola al abrir la app desde unos 10 minutos antes del turno (`EstadoApp.kt`, `revisarTurno`). Google pide una acción del usuario: decidir si se pone un botón o se declara tal cual. **Decidido (D289):** botón «Empezar mi turno», en la app 0.6.21 |
| §4.2, alarma | Notificación o justificar «reproducción de medios» | Usar el tipo **`systemExempted`**, que Android permite a las apps con permiso de alarma exacta. **Hecho en la 0.6.20 (D286)**, con un segundo intento para quien no dio ni ese permiso ni la batería sin restricciones |
| §3, punto 4, tipos que se declaran | «Ubicación y reproducción de medios» | Desde la 0.6.20: **ubicación**, `systemExempted` y `shortService`. Confirmar en la ayuda de Google Play cuáles piden declaración y video |
| §4.3, batería | Quitar el permiso si lo objetan | Conviene quitarlo antes: el control de personal no está en la lista de usos aceptados y la app ya tiene la otra salida. **Hecho en la 0.6.20 (D286)** |
| §2, 16 KB | «No trae código nativo» | Sí trae una librería de AndroidX, ya alineada a 16 KB. El resultado no cambia |
| §5, versión mínima | «El servidor exige una versión mínima» | Hoy es 1: no se exige nada a nadie. **No subirla hasta que todos tengan la nueva:** quien quede atrás pierde la llegada, las rondas y la EMERGENCIA |

### Lo que no estaba en el informe
1. **El nombre SISOL** sale en el encabezado de todas las pantallas y en el aviso de ubicación. Si publica una empresa privada, Google puede verlo como hacerse pasar por una entidad pública. Quitarlo o tener autorización escrita. También conviene para venderla. **Decidido (D289):** el nombre es «CECOM Control». Falta el aviso de ubicación, que cambia con el texto del abogado.
2. **El aviso de ubicación** trae «BORRADOR PARA REVISIÓN LEGAL» y corchetes sin llenar. El texto definitivo lo aprueba el abogado y entra con una migración; ese día **todos deben aceptar otra vez** y, hasta que acepten, no se envía su ubicación. Debe decir que sigue con la app cerrada o la pantalla apagada, la hora previa al turno y la emergencia.
3. **Pasar a la app definitiva:** un código nuevo por agente (uno por uno, 24 horas de vigencia). Lo que quede sin enviar en la app de pruebas se borra. Hacerlo por sedes, fuera de turno y con internet. Es otra app para el celular: cada agente repite también toda la «Revisión del celular», con la batería a mano.
4. **Aviso de Google en el celular:** aunque todo cumpla, Google avisa al agente que hay una app de monitoreo. Explicarlo antes.
5. **Acceso para el revisor de Google:** debe servir siempre, desde cualquier país y sin vencer. Propuesta: un **servidor de demostración aparte**, con datos inventados, para que nada toque los datos reales. Costaría unos US$ 24 al mes con precios de lista. Cambia D224 y D233: por decidir con el usuario.
6. **Datos que hay que declarar:** la lista completa, con las respuestas propuestas, está en `docs/play-store/FICHA_Y_FORMULARIOS.md` §2. Faltaban aquí la asistencia y su motivo, las rondas, y los equipos y el arma que se registran en el relevo.
7. **Dónde se firma la app definitiva:** `DISENO_F2.md` §13 dice fuera de GitHub y el §6 de este informe dice en el filtro. Por decidir.
8. **Fechas de 2027:** 27/01 (ubicación precisa), abril (restaurar la sesión al cambiar de celular; ver si la app queda exenta) y agosto (`targetSdk` 37).
9. Ni la ficha ni la app deben enlazar a https://cecomcontrol.com/app/.

### Avance del 2027-01-02
- **Respuestas del usuario (D289):** la cuenta será de la empresa; la empresa **no tiene página web** (Google la pide: Claude la prepara cuando estén sus datos); el nombre es **«CECOM Control»**, sin SISOL; se venderá a otras empresas; y el envío empieza con el botón **«Empezar mi turno»** (app 0.6.21).
- **Falta que el agente pueda detener el envío:** Google también lo pide. Hoy solo se detiene al terminar el turno o si retira su aceptación. Por decidir.
- **Ficha, respuestas a los formularios y guion del video:** en borrador, en `docs/play-store/FICHA_Y_FORMULARIOS.md`. Icono y gráfico destacado en `docs/play-store/graficos/`. Nada se ha enviado a Google.
- **Aviso de ubicación y política de privacidad:** borradores para el abogado, entregados al usuario fuera del repositorio. No cambian nada en la app ni en el servidor.
- **Guía del D-U-N-S y de la cuenta:** entregada al usuario.
- **La app definitiva compila** en el formato de Google Play (`bundleRelease`), sin firmar. La llave la crea y la guarda el usuario.
- **El aviso nuevo debe decir, además de lo del punto 2 de arriba:** dónde se guardan los datos, qué otros datos se usan y el plazo de cada uno.
- **Para vender la app:** Google recomienda que cada cliente tenga su propia cuenta de desarrollador y no admite fichas repetidas. Decidir si será una sola app para varias empresas o una por cliente.
- **Lugar de la marca `isMonitoringTool`:** hay indicios de que el ejemplo de Google la pone fuera de `<application>`, y Android la admite dentro. No moverla hasta leer la página de Google (`answer/12955211`).

### Orden de trabajo
1. **Usuario:** pedir el D-U-N-S de la empresa titular y pasar los datos para su página web.
2. **Usuario y abogado:** textos del aviso y de la política de privacidad.
3. **Claude, mientras tanto:** ~~marca `isMonitoringTool` (`enterprise_management`), alarma y permiso de batería~~ (**hechos en la 0.6.20, D286**). Nombre y botón, hechos en la 0.6.21 (D289). Faltan el enlace y la página de privacidad, y la página web de la empresa. Al enviar la primera versión, confirmar en la ayuda de Google Play la forma exacta de la marca: `support.google.com` no se pudo abrir desde aquí.
4. **Claude y usuario:** servidor de demostración, llave y app definitiva.
5. **Usuario, con el D-U-N-S:** abrir la cuenta. Claude prepara la ficha, las declaraciones y el guion del video.
6. Piloto en prueba interna, después revisión de Google y publicación. Recién entonces se cambia a los agentes.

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
