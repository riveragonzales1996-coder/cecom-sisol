# CHANGELOG

## [Sin publicar] F1.11 la app con el dominio cecomcontrol.com

### Servidor
- **2026-12-30, 15:20: `main` (38f3840) instalado en el servidor**, con D282, D283 y D284 (pull request 29, 30 y 32). El intento de las 12:41 no llegó a instalar nada. La app sigue en la 0.6.19.
- **2026-12-30, 10:12: `main` (a4ed595) instalado en el servidor**, con el arreglo de «Editar su semana». A las 09:43 se había instalado bfdbd18 (actualizaciones, D281). La app sigue en la 0.6.19.
- **2026-12-29, 12:34: `main` (1ee0039) instalado en el servidor**, con el arreglo del feriado; la app sigue en la 0.6.19.
- **2026-12-29, 11:13: `main` (c1879cb) instalado en el servidor**, con la app 0.6.19 en la página de descarga. Quedan en uso D276 a D280 (D275 ya estaba desde el 23/12).
- **2026-12-21, 21:44: `main` (fea4f6d) instalado en el servidor**, con la app 0.6.12 en la página de descarga. Quedan en uso la revisión integral (V39), los puestos automáticos (D264) y la llegada desde una hora antes (D265, V40). Informe de la falla de campo de ese día: `docs/INFORME_FALLA_2026-12-21.md` (hallazgos 208 a 210).

### Cambiado
- **Lo que encontró la revisión a fondo de «Semana» y «Descanseros», 02/01** (D289, corrige D278, D287 y D288; sin migración y la app no cambia): si la red se corta al guardar o al volver a cargar, siempre se dice qué pasó; repetir un guardado que ya se hizo dice «ya están así»; en «Descanseros» se guarda en el día que se ve y un doble clic en «Quitar» quita uno solo; poner una ausencia y «Guardar la semana» a la vez ya no se pisan; tras un rechazo la página no se corre; un formulario a medio llenar no se cierra ni pierde lo escrito; y en pantallas táctiles grandes se distingue «Descanso» de «Descanso médico».
- **Siete fallas menores de «Semana» y «Descanseros», 02/01** (D288, corrige D278; sin migración y la app no cambia): «Salir», recargar o cerrar la pestaña preguntan si hay días sin guardar; con la red lenta se ve «Cargando…» y tocar la tabla no empieza la carga otra vez; la tabla ya no se mueve al guardar; lo que el día ya tiene lleva un borde oscuro, distinto del foco del teclado; los siete días de «Editar su semana» entran en PC y la lista de sedes entra en el celular; y los días después del límite de 62 ya no se ofrecen: se dice hasta qué fecha se puede.
- **Cinco fallas de «Semana» y «Descanseros», 31/12** (D287, corrige D278; sin migración y la app no cambia): «Guardar la semana» ya no borra lo que otro administrador puso mientras tanto (avisa qué día cambió); la sede de un descansero ya no cambia sola; si falla la carga no se pierde lo elegido; un doble clic ya no dice «no se guardó» ni deshace el cambio en «Supervisores», y lo que de verdad no se guardó se sigue avisando; «Guardando…» y el motivo de un rechazo salen junto a los botones.
- **La app se prepara para Google Play, 30/12** (D286, app 0.6.20; sin migración): lleva la marca de app de seguimiento que Google exige, la alarma usa el tipo de servicio de las alarmas y la batería sin restricciones se cambia a mano, con los pasos según la marca en «Revisión del celular» y un botón que abre los ajustes. La forma de tomar y enviar la ubicación no cambia.
- **Configuración muestra la versión instalada, 30/12** (D284, hallazgo 209; sin migración y la app no cambia): el último pull request que incluye el servidor, cuándo se aprobó y cuándo se instaló. Queda grabada en el sistema al instalar.
- **Inicio avisa los turnos sin nadie programado, 30/12** (D283, hallazgo 208; sin migración y la app no cambia): arriba del muro sale un recuadro con las sedes que no tienen a nadie en el turno en curso o en el siguiente y, hasta 3 días antes, los turnos que falta programar.
- **Actualizaciones de piezas internas, 29/12** (D281; sin migración y la app no cambia): Spring Boot 4.2.1, Tomcat 11.0.30, Jackson 3.1.10, OSV-Scanner 2.8.0 y download-artifact 8.0.2.
- **La pregunta de asistencia suena menos, 29/12** (D280, app 0.6.19; sin migración): «¿Asistirás a tu turno?» suena a la mitad del volumen del celular (antes, al máximo), 20 segundos (antes, 60) y como mucho 2 veces por turno: al abrirse y 15 minutos después (antes, cada 15 minutos hasta la alerta). Las rondas suenan igual de fuerte. Cada agente tiene que actualizar su app.
- **«Editar su semana» ya no pregunta de más, 29/12** (corrige D278; solo la consola): al cambiar de semana, de sede o de sección mientras se guardaba, preguntaba «¿Salir sin guardarlos?» por días que ya se estaban guardando.
- **Programación más fácil, 28/12** (D278; sin migración y la app no cambia): en Semana, al tocar un día aparece debajo de la fila un menú con un botón por opción (día, noche, retén, descanso, permiso, descanso médico, vacaciones, feriado libre, sin programar) y un toque lo guarda. «Editar su semana», debajo del nombre de cada persona, cambia varios días y los guarda juntos: todos o ninguno, y si uno no se puede, dice cuál.
- **Programación, 26/12** (D277; sin migración y la app no cambia): al cambiar en Personal la sede, el turno, el tipo o los descansos de un agente, se muestran los días ya programados que cambian y el administrador decide si se aplican. En Semana, «Vacaciones, descanso médico o permiso…» pone una ausencia por rango de fechas y lista los puestos que quedan libres.
- **Agentes sin celular, 23/12** (D275, migración V43; la app no cambia): el administrador marca a quien no tiene celular («No tiene celular», en Personal) y el operador o el administrador le registra el ingreso a mano en «Sedes y relevos», con la hora en que llegó y el motivo. El puesto sale cubierto, pero dice «Ingreso a mano · sin ubicación comprobada»: nunca lleva ubicación ni distancia. Se corrige o se anula con otro motivo y lo anterior queda a la vista, también con el turno terminado (el operador hasta 2 días después; el administrador, siempre). Vale para el doble turno y la cobertura por horas, solo mientras duran. No se le piden rondas ni confirmación. El tareo, el parte y el Excel (hoja nueva «Ingresos a mano») lo dicen aparte, y avisan si nadie lo registró. Quien tiene su app entra igual que siempre.
- **El doble turno se marca, 23/12** (D273, migración V42, app 0.6.18): autorizar un doble turno ya no cubre el puesto. Lo cubre el agente cuando toca «Reportar mi llegada» dentro de la sede, y recién ahí entran sus horas extras. Si no lo marca, el puesto sigue pendiente y se cubre con otro. Al terminar sus horas, si el turno sigue, el puesto vuelve a pendiente y se puede cubrir otra vez, sin pagar dos veces las mismas horas. Lo mismo con la cobertura por horas en la misma sede donde el agente acaba de trabajar. El ingreso normal no cambia.

### Corregido
- **El feriado al programar la semana, 29/12** (sin migración y la app no cambia): en «Programar la semana automáticamente…», si se elegía «Todos quedan libres» y después se cambiaba «Ver la semana de» (o se pulsaba otra vez el botón), volvía solo a «Todos trabajan» y se guardaba eso. Ahora la elección se conserva hasta guardar o cancelar.
- **Programación, 5 fallas de D277, 29/12** (D279; sin migración y la app no cambia): al cambiar en Personal el descanso de un descansero, el nuevo ya se pone en las semanas armadas (antes solo se quitaba el viejo); si una ausencia de varios días no se puede guardar, el aviso dice qué día es; el formulario de ausencia no pierde lo escrito al cambiar de sede o de día; y si en Personal se corrige un dato mientras se revisa la semana, no se guardan los datos de antes. La quinta era una prueba automática que habría fallado en mayo de 2027.
- **Cambio de sede por fuerza mayor de un puesto pendiente, 23/12:** se abría además el formulario de «Pedir autorización»; ahora se abre solo el suyo.
- **El doble turno, 22/12** (D272, hallazgos 301 a 306, app 0.6.17, sin migración; sección 12 de `docs/AUDITORIA_APP_GPS_2026-12-22.md`): la app lo muestra y reanuda el envío al abrirla; la ubicación se sigue solo las horas autorizadas, también si se pidió como cobertura; quien dobla sale en el Mapa; y puede marcar su siguiente llegada desde una hora antes.
- **El ingreso primero, 22/12** (D271, hallazgos 293 a 300, app 0.6.16, sin migración; sección 11 de `docs/AUDITORIA_APP_GPS_2026-12-22.md`):
  - **Lista de quienes no mandan su ubicación (300):** nombre, sede, motivo y qué hacer, al tocar el número en el Mapa.
  - **App:** el «Llegada validada» de ayer ya no tapa el botón de hoy (293); «Sin conexión» reintenta sola (294); avisa si falta el permiso de ubicación precisa (295); busca al GPS hasta 100 segundos seguidos (299).
  - **Servidor:** código vencido visible en Personal (296); mensaje claro tras corregir una geocerca (297); la compilación ya no depende solo de Maven Central (298).
- **Último filtro de la ubicación del 22/12** (D270, hallazgos 280 a 292, app 0.6.15, sin migración; sección 10 de `docs/AUDITORIA_APP_GPS_2026-12-22.md`):
  - **El punto salía corrido a cielo abierto (291, reportado con foto):** la app mandaba la ubicación del Wi-Fi si el GPS tardaba más de 18 segundos y después descartaba la del GPS. Ahora la del GPS sale apenas llega.
  - **«Turno en curso» pero sin ubicación (280):** en Android 11, 12 y 13 el envío podía empezar con la app oculta. Ahora pide abrir la app.
  - **Emergencia (281):** con la hora del celular mal puesta podía verse la ubicación vieja en vez de la nueva.
  - **Consola sin conexión (282 y 283):** franja roja fija que avisa y se quita sola; el Mapa y «Sedes y relevos» dicen de qué hora es lo que se ve.
  - **Otros:** cambio de sede en el tablero (284), hora real de la salida en la bitácora (285), limpieza diaria de lo guardado sin internet (286), celular sin espacio (287), «Tu turno sigue» con la hora del servidor (288), llegada antes de la hora (289), pruebas que cuidan las reglas críticas (290) y falsos «saltos imposibles» del GPS (292).
- **Auditoría de la app y de la ubicación del 22/12** (`docs/AUDITORIA_APP_GPS_2026-12-22.md`, D268, hallazgos 213 a 262, app 0.6.14, migración V41): 40 fallas corregidas y 5 mejoras de la ubicación.
  - **«Marca fuera estando dentro»:** «Reportar mi llegada» pide la ubicación al GPS y a la red a la vez y manda la más nueva; si no consigue ninguna nueva lo dice, y el mensaje del servidor dice de hace cuántos minutos es la ubicación con la que midió.
  - **«No llega o llega tarde»:** bajo techo la ubicación de la red sale al llegar (antes esperaba hasta 2 minutos); las fotos y los reportes guardados ya no frenan la ubicación; el envío arranca solo al volver a la app sin señal; aviso cuando el «Ahorro de batería» puede cortar el GPS.
  - **«El punto salta»:** el mapa deja el punto en la última ubicación confiable y dibuja aparte la imprecisa; ámbar y rojo solo cuando es seguro que está fuera («por confirmar» en la duda); la app toma una ráfaga corta y guarda una sola lectura real, la más precisa.
  - **Alerta «salió de su puesto»:** ya no junta dos lecturas fuera separadas por horas (ventana de 15 minutos, en Configuración) y su contador ya no puede bloquear los envíos de un agente.
  - **Emergencia:** el botón está también en «Sin conexión» y con un aviso de ubicación sin responder; bajo techo sale con la ubicación de la red; tocar una notificación ya no reinicia la pantalla ni corta el envío; si el servidor ya no reconoce el celular, avisa que NO salió.
  - **Rondas y alarmas:** la alarma de ronda se repite cada minuto exacto; un reporte que solo quedó guardado ya no dice «enviado»; la revisión del celular comprueba las alarmas exactas y «No molestar».
  - **Guardado en el celular:** una falla pasajera al leer el registro ya no borra la sesión ni lo pendiente; lo guardado sin señal ya no se descarta sin avisar; la pantalla no se congela al guardar.
  - **Solo durante el turno:** sin señal al terminar el turno, la app deja de tomar ubicación a la hora de salida; también en un doble turno autorizado (hallazgo 267: el servidor no le mandaba a la app la hora de fin).
  - **Segunda revisión cruzada de lo corregido** (hallazgos 264 a 270): tocar la alarma de la ronda vuelve a llevar al inicio (269; lo había roto una corrección); el envío ya no arranca solo cuando el servidor lo terminó (266); un aviso de reporte «no aceptado» ya no lo tapa el siguiente (268); la emergencia enviada desde «Sin conexión» con la hora del celular adelantada sí pasa a «Atendida» (270); y la ayuda del Mapa explica «por confirmar» y el círculo punteado, y dice que los retenes en espera son de todas las zonas (264, 265).
  - **Doble turno (hallazgo 279):** el aviso «Tu turno sigue» ya no se repite cada 5 minutos cuando no hay nada que reanudar. Sigue abierto, como etapa propia, que en un doble turno abrir la app no reanuda el envío.
- **Descarga de librerías** (hallazgo 263): cuando Maven Central responde 429 («demasiados pedidos»), el filtro Java de GitHub y la compilación de la imagen del sistema (la que se arma al instalar en el servidor) esperan y repiten en vez de fallar sin haber compilado. Una prueba que falla no se repite.
- **Pulsar EMERGENCIA otra vez sin señal ya no se pierde** (D267, hallazgo 201, app 0.6.13): la segunda pulsación sale con su propio número y lleva lo que el agente escribió antes y a qué hora pulsó. Antes podía llegar como un reintento de la primera y no sonar.
- **La pantalla de la emergencia ya no dice de más** (D267, app 0.6.13): «Tu ubicación se envió» solo si de verdad salió (hallazgo 203); «Atendida» solo si el centro de control atendió esa emergencia, no otra de poco antes (hallazgo 206); y con la pantalla de la emergencia abierta el celular ya no suena «Tu emergencia llegó» (hallazgo 204).
- **Lo guardado sin señal se sigue reintentando** después de reiniciar el celular o del refresco de cada hora (hallazgo 205, app 0.6.13). Antes hacía un solo intento.
- **Consola: los botones ya no se quedan sin responder** mientras se guarda otro puesto, y una respuesta atrasada del tablero no tapa a la más nueva (hallazgo 202).
- **A quien se iba con su relevo ya en el puesto le saltaba «Salió de su puesto»** (D265, hallazgo 196): en la última hora del turno, si ya llegó su relevo, se va sin alerta y el sistema deja de seguirlo. Cada llegada libera a uno solo de los que salen.
- **A algunos agentes no les aparecía «Reportar mi llegada»** (D264, solo el servidor): los puestos de cada turno solo se creaban al abrir «Sedes y relevos» en la consola. Ahora los crea el servidor solo, desde una hora y cuarto antes de cada turno.
- **El aviso «Tu emergencia NO salió» llega aunque el celular siga sin señal** (D263, hallazgo 194, app 0.6.11): a los 30 minutos lo despierta una alarma del celular, también con la app cerrada o el celular en el bolsillo. Antes esperaba a que volviera internet.
- **Revisión integral del 17/12** (`docs/REVISION_INTEGRAL_2026-12-17.md`, hallazgos 151 a 193, migración V39):
  - **Emergencia en la app 0.6.10** (D259): dice «Recibida» solo si el servidor la confirmó; si en 30 minutos no salió, avisa «Tu emergencia NO salió: llama a la central» (pantalla y notificación); se envía sola cuando vuelve la señal, también fuera del turno; un 429 o un error pasajero ya no la borran; una segunda pulsación se junta con la primera; y si una ubicación extra no se guardó, la app lo dice.
  - **Hora del celular adelantada** (D253): ya no congela el estado del agente ni apaga sus alertas.
  - **El borrado de ubicaciones a los 90 días ya no se traba** con los relevos validados por el sistema (D254), y el texto del aviso de ubicación ya no se puede cambiar desde la aplicación (D255).
  - **Seguridad:** los respaldos ya no llevan las sesiones abiertas (D256); «Mi clave» bloquea tras 5 intentos (D257); un usuario de baja no se puede bloquear ni desbloquear; nunca se queda el sistema sin administrador; el modo Wi-Fi usa la dirección real (D258).
  - **Consola** (D260): no se borra lo que se está escribiendo al refrescar (motivos y nota de la emergencia); sin doble envío; aviso si no hay conexión; «Salir» avisa si no pudo cerrar la sesión; el supervisor con varias zonas puede pedir cambios de sede en todas.
  - **«Sin señal»** ya no salta para quien no aceptó el aviso de ubicación (D261), y el **tareo** ya no pierde a quien está de baja con solo días libres en el mes (D262).
- **Dos turnos el mismo día** (D251): si una persona hace doble turno (de día y de noche el mismo día), la Semana de la consola dice los dos («D + N · S07») y «Mi semana» de la app muestra los dos. Antes cada una mostraba uno distinto.
- **Mapa: el aviso «No se pudo leer la ubicación de los agentes» ya no se queda pegado** (14/12, prueba en campo): si una lectura falla (por ejemplo, mientras el servidor se reinicia) y la siguiente funciona, el aviso rojo se quita solo. Si falla, ahora dice el código del error o que no hay conexión, y que se reintenta cada 30 s.

### Agregado
- **La llegada se puede marcar desde una hora antes del turno** (D265, migración V40, app 0.6.12): para las sedes que se relevan a las 06:00 o a las 06:30. Tan temprano no se marca sola: el agente toca «Reportar mi llegada» y la app usa una sola ubicación. El tareo usa como salida de cada uno la llegada que lo liberó, y quien ya llegó no tiene que confirmar su asistencia. Desde que marca responde por el puesto: si se va o su celular deja de enviar, salta la alerta.
- **Prueba de la app en un celular virtual** (`herramientas/celular_virtual.py`, filtro «celular»): antes de publicar, un Android virtual en la máquina de pruebas instala la app que hoy tienen los agentes, la actualiza a la nueva y marca la llegada temprana tocando la pantalla como una persona. Nunca toca el servidor real. No reemplaza la prueba en un celular de verdad.
- **Carnet de extranjería** (D252, app 0.6.9): al registrar un agente se elige su documento, DNI o carnet de extranjería (de 9 a 12 números). El agente extranjero activa la app con el número de su carnet. También entra por el Excel de importación (columna «Documento») y sale en el Excel del tareo (columna «DNI / CE»).
- **Alerta «sin señal»** (D249): salta en «Reportes y alertas» cuando un agente en servicio con la app activada deja de enviar su ubicación 10 minutos (se cambia en Configuración); se cierra sola cuando vuelve.
- **Pitido en la consola** (D250): mientras haya alguien fuera de su puesto, sin señal o con GPS falso sin atender, suena un aviso corto cada medio minuto en cualquier pantalla.
- **Alerta «ubicación simulada» (GPS falso)** (D247): salta en «Reportes y alertas» cuando un celular envía una ubicación simulada; no se cierra sola. El mapa la pinta negra con borde rojo.
- **La alerta de «salió de su puesto» solo cuenta lo que es seguro** (D246): «fuera» cuando la distancia menos el margen de error supera el radio; con la ubicación aproximada (Wi-Fi o antenas) hace falta el doble de lecturas. El mapa distingue la ubicación aproximada de la del GPS.
- **El reporte usa siempre la ubicación del GPS de ese momento** (D248, app 0.6.8).
- **Una ubicación simulada ya no vale para el reporte de ronda ni cierra la alerta de «salió de su puesto»** (D245, solo el servidor). Revisión del GPS y las geocercas en `docs/REVISION_GPS_2026-12-17.md`.
- **«Enviar mi reporte» ya no parece trabado** (D244, app 0.6.7): la app dice qué está haciendo y cuántos segundos faltan mientras busca la ubicación; no espera si la ubicación ya es de este momento; y el reporte queda guardado si el agente cierra la app antes de la respuesta.
- **Activar o desactivar los reportes de ronda** (D243): en «Reportes y alertas», solo el administrador. Desactivados, los celulares no piden reportarse y no salta la alarma de reporte omitido; al activarlos, cuentan las rondas que empiezan desde ese momento.
- **Configuración → «Exportar»** (D242): el administrador elige un mes y descarga el Excel del tareo o el de la programación (una fila por persona, una columna por día con turno y sede; hojas por sede, supervisores y detalle).
- **Vigilante del servidor y aviso por correo** (D241): cada 2 minutos el servidor revisa que el sistema responda y se arregla solo (enciende, reinicia hasta 2 veces por hora, limpia el disco); publica `/estado-servidor`. Google Cloud lo mira desde fuera cada 5 minutos y manda un correo si algo falla 5 minutos seguidos. Guía: `docs/GUIA_SERVIDOR.md`.
- **Nada que pulsar por error en la app** (D234, app 0.6.5): se quitó «Quitar mi cuenta de este celular» del inicio; «Ya no acepto» pide confirmación antes de retirar la aceptación del aviso; la etiqueta del encabezado dice solo «VERSIÓN DE PRUEBAS».
- **La app ya no muestra ni deja cambiar la dirección del servidor** (D233, app 0.6.5): se quitaron «Servidor de pruebas: …» y «Cambiar la dirección del servidor» de activar, inicio y sin conexión. La app que se reparte se conecta siempre a `https://cecomcontrol.com`, no hace caso de una dirección guardada y ya no acepta conexiones sin cifrar. El modo Wi-Fi de la PC deja de servir con esta app.
- **Muro de Inicio** (D231): lo que mandan los agentes (ocurrencias con fotos, emergencias y reportes de ronda de las últimas 24 horas) como un grupo de mensajes, con la sede en grande y el color de su zona. Inicio es la pantalla con la que se entra. La app no cambia.
- **La alerta «salió de su puesto» solo la ve el centro de control** (D229): el celular del agente ya no suena ni muestra aviso. En la app, la tarjeta «Tu ubicación en el turno» solo aparece si el agente tiene que hacer algo (permiso, envío detenido, sin GPS o sin conexión). App 0.6.4.
- **La alerta «salió de su puesto» se confirma en segundos** (D228): tras la primera lectura fuera, el celular envía cada 30 s (cada 60 s con la alerta abierta). La app pide una ubicación de este momento antes de enviar si la del GPS tiene más de 30 s (app 0.6.3). El intervalo normal de envío se cambia en Configuración.
- **Alerta «salió de su puesto»** (D227): si un agente que ya estuvo en su puesto queda fuera de la geocerca en 2 lecturas confiables seguidas, salta en «Reportes y alertas» (operador, supervisores y administrador la atienden con nota) y le suena en su celular (app 0.6.2). Si vuelve, se cierra sola.
- **Página para instalar la app:** https://cecomcontrol.com/app/ (D222). La sirve Caddy desde `descarga-app/`; el instalador del servidor baja la app de la rama `apk-pruebas`, comprueba su huella SHA-256 y muestra la versión. El filtro del servidor comprueba la página y el tipo del archivo.
- **Cambio de sede por fuerza mayor** (D226): en Sedes y relevos, solo el administrador, con el turno empezado y a cualquier sede. El agente vuelve a marcar su llegada; su puesto queda sin asignar; el tareo cuenta el turno completo en la sede nueva.

### Cambiado
- **Se retira «Descargar todo el sistema (ZIP)»** (D220 → D242), a pedido del usuario: el botón y la función del servidor.
- **Disco del servidor** (D240): se guardan 7 respaldos diarios (antes 14); las fotos nuevas se guardan a 1280 píxeles de lado (antes 1600); el administrador ve un aviso en la consola cuando el disco pasa del 70 % ocupado.
- **App 0.6.6** (versionCode 19): ya no borra su registro por un error del servidor. Solo lo hace cuando el sistema le dice, con su código, que ese celular no está registrado o fue bloqueado; cualquier otro 401 lo trata como una falla pasajera (D235). Lleva también lo de la 0.6.5 (D233, D234).
- **Errores del servidor con su código real** (D235): un dato mal formado responde 400, una ruta que no existe 404 y una falla interna 500, con un texto fijo y páginas de error propias en español. Antes todo salía como 401.
- **Ingreso:** con muchos ingresos a la vez, lo que no cabe recibe «El servidor está atendiendo muchos ingresos a la vez» (429) en vez de quedarse esperando (D236). Lo mismo al activar la app y al enviar fotos (D237; la app reintenta sola).
- **App 0.6.0:** trae fijo el servidor `https://cecomcontrol.com` (D224). La de pruebas lo usa por defecto y deja cambiarlo.
- **App 0.6.1:** sin conexión, la de pruebas ya no aconseja el Wi-Fi de la PC cuando apunta al servidor en internet; pide revisar los datos móviles y su permiso.
- **R8 encendido** en la app real y en la de pruebas: la app se reduce y se ofusca (hallazgo 133). Se conservan el archivo y la línea de cada error.
- El instalador del servidor tiene 7 pasos (el 6 es la página de la app).

### Corregido
- «Descargar todo el sistema» ya no falla si existe un día programado anterior a 2024 (hallazgo 149).
- La configuración ya no promete una cookie de sesión de 30 días que nunca se aplicó: la cookie se va al cerrar el navegador; en el servidor, la sesión sigue valiendo hasta 30 días sin uso (hallazgo 150, D215).

### Base de datos
- V41: `estado_agente_actual.fuera_ultima_en` (la hora real de la última lectura que probó «fuera») y el valor de configuración `gps.fuera_ventana_min` (15; de 5 a 120) (D268).
- V33: `alerta.regreso_en` y, en `estado_agente_actual`, la última vez que el agente estuvo dentro de su geocerca y de qué sede (D227).
- V32: `cambio_fuerza_mayor` (solo se agrega) y candados del relevo y de la asignación que solo se abren con esa constancia, en la misma transacción.

### Seguridad
- **Auditoría OWASP del 13/12** (`docs/AUDITORIA_OWASP_2026-12-13.md`, hallazgos 141 a 150), sobre todo el sistema: de 12 puntos, 7 aprobados y 5 con vulnerabilidades, todas corregidas. Un error del servidor ya no hace que la app borre su registro (141, alta). El bloqueo por intentos ya no se salta con intentos a la vez y hay un tope de comprobaciones de clave simultáneas (142). Tope de 2 fotos abiertas a la vez y sin imágenes de 16 bits (148). Un Excel con un número de exponente gigante ya no agota la memoria (144). La configuración que oculta los detalles de los errores vuelve a aplicarse (143). El CSV de la descarga completa neutraliza todas las fórmulas (145). La zona de una sede se valida antes de llegar a la base (146). La página de la app lleva política de contenido (147). `.dockerignore` nuevo: el `.env` no puede entrar a una imagen.
- **Revisión del 12/12** (`docs/REVISION_SEGURIDAD_2026-12-12.md`): las visitas sin ingresar ya no dejan una sesión en la base (hallazgo 134, V34: las anónimas vencen a los 30 minutos; las de quien ingresa siguen durando 30 días, D215). La página de la app suma HSTS y protección contra marcos (hallazgo 139).
- **Tope de secretos falsos por dirección de red** en las rutas de la app: 30 en 10 minutos; después, 429 hasta que termine la ventana (hallazgo 131, D225).

## [Sin publicar] F1.9 servidor en internet (primera parte)

### Agregado
- `despliegue/crear-servidor-gcp.sh`: en Cloud Shell, crea en Google Cloud (Santiago) la IP fija, el cortafuegos, la copia diaria del disco y el servidor, e instala el sistema (D214).
- `despliegue/instalar-servidor.sh`: instala o actualiza el sistema en un servidor Debian 12: producción, HTTPS automático con Caddy, claves al azar en el servidor, respaldo diario con prueba de restauración, parches de seguridad automáticos y registros con tope.
- `despliegue/respaldar.sh` y `despliegue/probar-restauracion.sh` (respaldo con el usuario de solo lectura; la restauración se comprueba con la bitácora).
- Filtro nuevo en GitHub: «Filtro servidor», que instala como en el servidor y prueba HTTPS, el ingreso con cookie segura, el respaldo y la reinstalación.
- Guía para el usuario: `docs/GUIA_SERVIDOR.md`.

## [0.13.0-F2.5] · 2026-12-10 (F2.5: mi semana, mis horas y ayuda en la app)
### Añadido
- **App de pruebas 0.5.0:** **«Mi semana»**, su programación de hoy y los 7 días siguientes (turno de día o de noche con sede, dirección y horario, retén, días libres y feriados; D209), y **«Mis horas»**, su mes en curso del 1 a hoy, semana por semana, con ingreso, salida, faltas y días libres como en el tareo, 12 horas normales por día trabajado y las extras de sus dobles turnos (D210). Ve solo lo suyo y, de un día corregido, que lo corrigió el centro de control, sin quién ni por qué (D211).
- **«¿Cómo se usa esta pantalla?»** en cada pantalla de la app: para qué sirve y los pasos (D64, D211).
- Rutas `GET /api/app/v1/semana` y `GET /api/app/v1/horas` (solo el celular registrado, siempre con lo de su propio agente). «Mis horas» usa el mismo cálculo del tareo, leído solo para ese agente.
- **Consola:** una emergencia que salió tarde (sin señal) muestra «La pulsó a las HH:MM según su celular» en la barra roja y en «Reportes y alertas» (hallazgo 115).
### Cambiado
- **App de pruebas 0.5.1:** pantallas siempre claras (fondo blanco), aunque el celular esté en modo oscuro, y cada tipo de botón de un color distinto: principal azul lleno, secundario gris con borde, enlaces azules subrayados y emergencia roja (D212, hallazgo 122, pedido del usuario: en modo oscuro «todo era azul»).
### Corregido
- **App de pruebas 0.5.1:** sin señal, la pantalla de la emergencia decía «Tu ubicación se envió» antes de que la emergencia llegara. Ahora dice «Tu ubicación irá con la emergencia» hasta que llega, y «se envió» cuando el centro de control la recibe (hallazgo 123, encontrado por el usuario).
- **App de pruebas 0.5.2:** si el servidor pedía esperar un minuto (tope de pedidos del celular), la app daba la emergencia por rechazada y no la volvía a intentar; ahora la sigue intentando, igual que su ubicación mejor (hallazgo 125). La sexta emergencia en 10 minutos sigue recibiendo «Si sigues en peligro, llama a la central» (D206).
### Seguridad (revisión de toda la F2, D213, informe F2 §10)
- Topes por agente: **20 reportes en 15 minutos** y **10 ocurrencias por hora**; al pasarlos, el servidor pide esperar y la app los guarda y los envía después (hallazgos 110 y 126). La app 0.5.2 guarda el reporte en ese caso.
- Las fotos de la app se abren solo si miden hasta 2048 píxeles por lado (hallazgo 127).
- El tablero usa solo las lecturas de este turno para «última lectura hace N min» (hallazgo 105).
- Prueba automática de la regla 2 (nunca mover una ubicación) también en el código de la app (hallazgo 128).
- Dependencias de la app comprobadas por su huella (`app-android/gradle/verification-metadata.xml`, 343 paquetes) y revisadas por OSV; las 10 vulnerabilidades conocidas que encontró están en herramientas de compilación y de pruebas que no van dentro de la app (hallazgos 129 y 130).
### Base de datos
- V30: los intentos de activación (con la dirección de red del celular) se borran a los 90 días con la tarea de retención; la base no deja cambiarlos ni borrar uno más nuevo, y el borrado queda en la bitácora (hallazgo 124).

## [0.12.0-F2.4] · 2026-12-10 (F2.4: ocurrencias con fotos y emergencia desde la app)
### Añadido
- **App de pruebas 0.4.0:** botón rojo **«EMERGENCIA»** siempre a la vista (también fuera de turno y sin el aviso aceptado), con confirmación; en turno va con la ubicación de ese momento y fuera de turno el agente elige (D204). El agente ve «Recibida» y «Atendida» con lo que escribió el centro de control (D205). «Llamar a la central» abre el teléfono con el número marcado (D208).
- **Ocurrencia desde la app:** texto y hasta 3 fotos de la cámara (sin permiso de cámara); cada foto viaja sola y la ocurrencia las junta (D207). Sin señal, la ocurrencia y la emergencia quedan guardadas y se envían solas.
- Rutas `POST /api/app/v1/ocurrencias/{uuid}/fotos/{orden}`, `POST /api/app/v1/ocurrencias`, `POST /api/app/v1/emergencia` y `POST /api/app/v1/emergencia/{uuid}/ubicacion`; el inicio de la app trae su emergencia, sus ocurrencias, el teléfono de la central y cuántas fotos se aceptan.
- **Consola:** la barra roja muestra dónde está el agente (hora, precisión y distancia a su sede) y «Ver en el mapa», solo a quien puede ver ubicaciones, y lo anota en el registro de accesos. En Configuración, el teléfono de la central.
- Límite de 5 emergencias en 10 minutos por agente (D206, hallazgo 40).
### Base de datos
- V29: fotos que esperan a su ocurrencia (se borran solas a las 24 horas), ubicación de las emergencias (aparte de las del turno, solo agregar, mismo plazo de retención) y teléfono de la central.

## [0.11.0-F2.3] · 2026-12-10 (F2.3: reportes y confirmación de asistencia en la app)
### Añadido
- **App de pruebas 0.3.0:** la alarma de cada ronda suena como despertador (aunque el celular esté en silencio, D199) y vuelve a sonar cada minuto hasta que el agente toca **«Enviar mi reporte»**; la confirmación de asistencia suena 2 horas antes del turno aunque la app esté cerrada, y cada 15 minutos hasta la alerta (D200), con **«Sí, asistiré»** y **«No asistiré»** (con motivo).
- **Reporte sin señal** (D198): se guarda con la hora en que se hizo y se envía solo; si llega con la ronda cerrada, lo decide el operador y la consola lo muestra con la alarma («Reporte tardío…», ⏱ en la tabla).
- Rutas `POST /api/app/v1/reportes` y `POST /api/app/v1/asistencia`; el inicio de la app y cada envío de ubicaciones dicen las rondas que le tocan y la confirmación de su próximo turno.
- Revisión del celular: sonido de las alarmas y volumen de alarma.
### Base de datos
- V28: motivo «llegó tarde» (nunca cuenta como aceptado) y demora medida por el celular en cada reporte.
### Corregido
- **App de pruebas 0.3.1:** la 0.3.0 se cerraba al abrirse en Android 14 o más nuevo: al programar el refresco de cada hora, Android exige el permiso de estado de la red y la app no lo declaraba (hallazgo 112, encontrado por el usuario en su Xiaomi). Ahora lo declara, y si el celular no deja programar el refresco o las alarmas, la app sigue funcionando y lo avisa. Prueba nueva que revisa los permisos del manifiesto.
### Cambiado
- **App de pruebas 0.3.2:** el aviso de uso de la ubicación sale solo la primera vez (o cuando cambia su texto). Con el aviso aceptado, el inicio muestra solo el enlace «Aviso de uso de la ubicación» al final, para leerlo o retirar el consentimiento, y la pantalla del aviso ya no pide aceptar otra vez (D202, hallazgo 113, pedido del usuario).
- **App de pruebas 0.3.3:** la alarma de la ronda y de la asistencia la toca la propia app, con su sonido fuerte de alarma y vibración, aunque el celular esté en vibrador o en silencio; mientras suena, el volumen de alarma sube al máximo y después vuelve a como estaba. Revisión del celular: botón «Probar la alarma (5 segundos)» (D203, hallazgo 114: en un Xiaomi en vibrador solo salía la notificación, sin sonido).

## [0.10.2-F2.2e] · 2026-12-10 (F2.2: botones de la app según el servidor)
### Corregido
- **App de pruebas 0.2.2:** «Reportar mi llegada» desaparece del inicio cuando la llegada ya está registrada, y no aparece si el agente no tiene un puesto al que llegar (por ejemplo, su puesto ya lo cubrió otro). «Relevo de equipos» aparece solo después de llegar y hasta registrarlo. Lo decide el servidor (D197): la pantalla de inicio de la app (`GET /api/app/v1/inicio`) trae dos datos nuevos del turno, `llegada` (PENDIENTE, REGISTRADA o vacío) y `equiposPendientes`. Pedido del usuario en la prueba de campo.

## [0.10.1-F2.2d] · 2026-12-10 (F2.2, cuarta parte: prueba de campo y agentes en el mapa)
### Añadido
- **Los agentes con turno en el Mapa** (D196): cada uno en la última ubicación que mandó su celular en ese turno, con el color de su estado y la precisión del GPS. Solo para quien puede ver ubicaciones; cada consulta queda registrada (regla 8). Ruta nueva `GET /api/v1/mapa/agentes`.
### Corregido
- **App de pruebas 0.2.1:** la tarjeta del turno se actualiza apenas se valida la llegada o se registra el relevo de equipos (antes seguía diciendo «Tu llegada todavía no está registrada» hasta la siguiente actualización). Encontrado en la prueba de campo.
- La ayuda del Mapa decía que se veían los agentes, pero no se mostraban.

## [0.10.0-F2.2c] · 2026-12-10 (F2.2, tercera parte: la app en el turno)
### Añadido
- **App de pruebas 0.2.0: envía la ubicación durante el turno** (D190), en primer plano y con la notificación fija «CECOM · Turno en curso». Empieza con la app a la vista (durante el turno o desde 10 minutos antes) y termina sola al acabar el turno. Cada 2 minutos, junto con el estado del celular.
- **Sin señal se guarda y se envía después** (D191): hasta 2 000 ubicaciones y un día, solo en el celular. Se borran al llegar al servidor, al vencer, al quitar la cuenta, si el celular deja de estar registrado o si el agente no acepta el aviso.
- **En espera, sin GPS** (D192): el retén al que todavía no envían no gasta batería; la app empieza sola cuando lo envían.
- **Avisos al agente** (D193): «Tu turno sigue: toca para continuar», «Tu turno empieza pronto» (9 minutos antes), «Llegada validada» y «Este celular ya no está registrado».
- **«Reportar mi llegada»** (D194) y **relevo de equipos** (D195) en la app.
- El filtro «App Android» muestra en su registro el resumen de las pruebas de la app.
### Seguridad
- Revisión a fondo de la app (hallazgos 85 a 102): el envío se cierra sin carreras; al no aceptar el aviso o al perder el registro se borra todo en el acto; una sola cola, que borra sobrescribiendo con ceros.
### Servidor
- Sin cambios: la versión cambia solo para identificar esta entrega (servidor de la F2.2b y app 0.2.0).

## [0.10.0-F2.2b] · 2026-12-10 (F2.2, segunda parte: coberturas, equipos y estado del celular — servidor y consola)
### Añadido
- **La llegada del retén y la del cambio de sede también se validan solas** con la app, con las mismas reglas que la del titular (D179, D188). Quedan en la bitácora como «Llegada del retén validada por la app» y «Llegada por cambio de sede validada por la app».
- **Relevo de equipos** (`POST /api/app/v1/equipos`, D187): quien llegó al puesto marca lo que recibió; lo que falta se ve resaltado en el tablero y queda en la bitácora. El relevo sigue su curso.
- **Estado del celular** (D189): con cada envío la app informa GPS, permiso de ubicación, ahorro de batería y versión; la consola lo muestra en el tablero y en Personal → App, resaltado si puede cortar el envío.
### Base de datos
- V27: una sola regla en la base para «lectura válida para que el sistema decida»; el sistema puede registrar la llegada del retén, su contingencia y cubrir el puesto (retén o cambio de sede), siempre con esa lectura; tabla `relevo_equipos` (solo agregar; la base calcula lo faltante); estado del celular en `app_dispositivo`.

## [0.10.0-F2.2a] · 2026-12-10 (F2.2, primera parte: ubicación y llegada — servidor)
### Añadido
- **La app puede enviar la ubicación durante el turno** (`POST /api/app/v1/lecturas`, hasta 50 lecturas por envío). Solo si el agente aceptó el aviso de uso de la ubicación y solo durante su turno (regla 8): fuera del turno, nada se guarda y la app recibe la orden de dejar de enviar. El servidor indica cada cuánto enviar (Configuración: `gps.intervalo_envio_seg`, 120 segundos).
- **La llegada del titular se valida sola** cuando la última ubicación de su app es de su celular registrado, confiable, no simulada, de hace menos de 5 minutos según la hora del servidor y dentro de la geocerca. Queda en la bitácora como «Llegada validada por la app» y en el tablero como validado «por sistema (app)».
- **«Reportar mi llegada»** (`POST /api/app/v1/llegada`): responde qué pasa con un código fijo (DENTRO, FUERA, GPS_DEBIL, SIN_LECTURA, UBICACION_SIMULADA, FUERA_DE_VENTANA, YA_VALIDADO, SIN_PUESTO, LO_DECIDE_EL_OPERADOR) y un mensaje para el agente.
### Cambiado
- Las lecturas de la app se ordenan y se juzgan con la hora del servidor (D180). Una ubicación simulada nunca es confiable (D181).
### Seguridad
- El repositorio pasa a ser público (D185). La llave de la app de pruebas ya no está en el código: se crea en la PC con `crear-llave-pruebas.bat`, se guarda como secreto del repositorio y el filtro comprueba su huella antes de entregar la app (D186). La app de pruebas firmada con la llave anterior se desinstala.
- Ahorro de minutos de GitHub sin quitar filtros (D184).
### Base de datos
- V26: datos nuevos en `lectura_ubicacion` (hora de la toma, edad del envío, número de envío, simulada, proveedor, celular) y `relevo.validado_por_sistema`. **Candado:** el sistema solo puede marcar «validado» un puesto pendiente, con una lectura del mismo agente enviada por su celular vigente, confiable, a tiempo, reciente y dentro de la geocerca; lo que validó el sistema no se cambia después.

## [0.9.0-F2.1c] · 2026-12-08 (F2.1, segunda parte: app Android y modo Wi-Fi)
### Añadido
- **App Android del agente, versión de pruebas 0.1.0** («CECOM Agente (pruebas)», Android 8 o superior): activar el celular con DNI y código, aviso de uso de la ubicación (aceptar o no aceptar), revisión del celular (notificaciones, ubicación precisa, batería, alarmas, hora automática y los pasos de cada marca) e inicio con la hora del servidor y el turno. El secreto del celular se guarda cifrado con una llave que no sale del equipo. Todavía no reporta la llegada ni envía la ubicación (F2.2).
- **Modo de pruebas por Wi-Fi** (`modo-wifi.bat`): abre a la red local **solo** las rutas del celular y una página para descargar la app, por el puerto 8081. La consola sigue respondiendo solo en la PC. Se apaga con otro doble clic, al reiniciar la PC, con `instalar.bat` y con `apagar.bat`.
- **Séptimo filtro, «App Android»**: compila la app, ejecuta sus pruebas, pasa el análisis de Android y guarda el archivo instalable con su huella. Un trabajo aparte lo deja en la rama `apk-pruebas`.
- `herramientas/probar_logica_app.sh`: prueba la lógica de la app sin internet.
### Corregido
- En Programación → Personal, el código recién generado deja de mostrarse cuando el agente ya lo usó (hallazgo 67).

## [0.9.0-F2.1b] · 2026-12-08 (F2.1, primera parte: correcciones de las pruebas)
### Corregido
- Generar el código para un agente **sin sede asignada** fallaba (lo detectaron las pruebas automáticas antes de instalar).
- La columna «App» no se enteraba de que el agente ya había activado la app. Ahora el estado se vuelve a leer al abrir «App…», el panel dice el estado de ese momento y tiene el botón **«Actualizar estado»**.
### Añadido
- Cuando la base rechaza algo que no es uno de los candados previstos, queda una nota en el registro del servidor para diagnosticarlo (sin datos de personas).

## [0.9.0-F2.1a] · 2026-12-08 (F2.1, primera parte: ingreso del agente — servidor y consola)
### Añadido
- **Código de activación de la app:** en Programación → Personal, botón «App…» → «Generar código para la app». El código se muestra una sola vez, vale 24 horas y sirve una vez. El agente no tiene contraseña.
- **Celular registrado:** al activar la app con su DNI y el código, el celular queda registrado a nombre del agente. Un agente tiene un solo celular: activar otro bloquea el anterior.
- **Bloquear la app** de un agente desde la consola (celular perdido). Dar de baja a un agente la bloquea sola.
- **Columna «App»** en Personal: sin activar, código pendiente, activa (modelo del celular, último contacto, aviso de ubicación) o sin celular registrado.
- **Rutas para el celular** (`/api/app/v1`): activar, inicio (agente, aviso de ubicación y próximo turno), responder el aviso y salir. Separadas de la consola: no usan cookies.
- **Aviso de uso de la ubicación:** la respuesta del agente (acepta o no acepta) se guarda con fecha y versión del texto.
- Configuración, grupo «App del agente»: vigencia del código y días sin conexión.
### Seguridad
- Del código y del secreto del celular solo se guardan huellas. Cinco intentos fallidos anulan el código (lo decide la base). Tope de intentos por conexión y de peticiones por celular.
### Base de datos
- V25: tablas `app_activacion`, `app_dispositivo` y `app_intento`, con sus candados; la baja de un agente revoca su celular.
### Pendiente de la F2.1
- La app Android todavía no existe: sigue el proyecto de la app y el modo de pruebas por Wi-Fi.

## [0.8.0-F1.8e] · 2026-12-08 (borrado de ubicaciones vencidas)
### Añadido
- **Las ubicaciones de los celulares se borran solas a los 90 días** (regla 8, Ley 29733; hallazgo 49). Una vez por hora el servidor borra las que ya cumplieron el plazo, en grupos, y deja una sola anotación en la bitácora con cuántas borró (sin nombres ni coordenadas). Relevos, reportes, excepciones, envíos de retén, cambios de sede y avisos se conservan con su distancia y su resultado; solo pierden el enlace a la ubicación.
### Seguridad
- **El plazo de 90 días ya no se puede bajar.** Antes, la aplicación podía cambiar el valor a 1 día y con eso borrar una ubicación reciente y enviar otra en su lugar (saltándose la regla 2). Ahora la base pone un piso de 90 días: se puede guardar más tiempo, nunca menos.
### Base de datos
- V24: piso de 90 días en el candado de borrado de ubicaciones; el mínimo del valor `datos.retencion_ubicacion_dias` pasa a 90.

## [0.8.0-F1.8d] · 2026-12-08 (F1.8, cuarta parte: parte diario)
### Añadido
- **Pestaña «Parte diario»:** el resumen de un día (turno de día y de noche): relevos, coberturas, reportes, alarmas, asistencia, ocurrencias y emergencias, con la lista de puestos sin relevo y de excepciones. Se imprime desde el navegador.

## [0.8.0-F1.8c] · 2026-12-08 (F1.8, tercera parte: configuración)
### Añadido
- **Pestaña «Configuración»** (solo el administrador): todos los valores del sistema en un lugar. Se cambian de a uno, con el motivo escrito; cada cambio queda en la bitácora.
- **«Qué puede hacer cada rol»:** tabla de permisos, solo para mirar.
### Decidido
- El modo televisor no se construye (D158).

## [0.8.0-F1.8b] · 2026-12-08 (F1.8, segunda parte: ocurrencias con foto)
### Añadido
- **Pestaña «Ocurrencias»:** lo que los agentes reportan, con texto y hasta 3 fotos. Se atienden escribiendo una respuesta. La pestaña muestra cuántas faltan atender.
- **Fotos protegidas:** el servidor reescribe cada foto (sin los datos ocultos de la cámara), cada apertura queda en la bitácora y a los 90 días la imagen se vacía sola.
- **Simulador:** «Enviar una ocurrencia de prueba (con 2 fotos)».
### Base de datos
- V23: tablas `ocurrencia_foto` y `ocurrencia_atencion`; permiso `OCURRENCIA_ATENDER`; número de fotos y días de retención en la configuración.

## [0.8.0-F1.8a] · 2026-12-08 (F1.8, primera parte: emergencia)
### Añadido
- **Emergencia:** cuando un agente la envía, aparece una barra roja arriba de todas las pantallas del administrador, el operador y los supervisores, con sonido, hasta que alguien la atiende escribiendo qué se hizo.
- En «Reportes y alertas» quedan las emergencias de las últimas 24 horas.
- **Simulador:** «Enviar una emergencia de prueba» (solo en la PC de pruebas).
### Base de datos
- V22: permiso `EMERGENCIA_ATENDER` (administrador, operador y supervisor).

## [0.7.0-F1.7c] · 2026-12-08 (el supervisor atiende alertas y alarmas)
### Cambiado
- El supervisor atiende las alertas de asistencia de **cualquier zona** (antes, solo las de la suya) y también las **alarmas por reporte omitido** (antes, solo operador y administrador).
### Base de datos
- V21: el supervisor recibe el permiso de atender alarmas de reportes.

## [0.7.0-F1.7b] · 2026-12-08 (F1.7, segunda parte: confirmación de asistencia)
### Añadido
- **Confirmación de asistencia** (pestaña «Reportes y alertas»): 2 horas antes del turno los agentes programados confirman si asistirán. Quien avisa que no irá escribe el motivo y aparece de inmediato. A los 50 minutos antes del turno salta la alerta de quien no respondió.
- **Atender alertas de asistencia:** supervisor (las de su zona), operador y administrador, escribiendo qué se hizo.
- **El administrador cambia los dos tiempos.**
- **Simulador:** «Próximo turno: confirman todos menos dos» y «Próximo turno: uno avisa que no irá». «Crear turno de prueba» ahora también programa el turno que viene.
### Cambiado
- La pestaña «Reportes» pasa a llamarse «Reportes y alertas»; su número suma las alarmas de reportes y las alertas de asistencia sin atender.
### Base de datos
- V20: tabla `confirmacion_asistencia` (solo agregar, sin ubicación); tipos de alerta `SIN_CONFIRMAR` y `NO_ASISTIRA`; permiso `ASISTENCIA_ATENDER`; dos tiempos en la configuración.

## [0.7.0-F1.7a] · 2026-12-08 (F1.7, primera parte: reportes de los agentes)
### Añadido
- **Pestaña «Reportes»:** todos los agentes en servicio se reportan cada 180 minutos de día y cada 150 de noche. La pantalla muestra las rondas del turno, quién cumplió y quién no.
- **Alarma por reporte omitido:** a los 10 minutos sin reporte aparece una alarma y la pestaña se pone roja con el número de alarmas sin atender. El operador la atiende escribiendo qué pasó.
- **El administrador cambia los minutos** entre reportes y la espera antes de la alarma.
- **Simulador:** «Enviar el reporte de todos» (solo en la PC de pruebas).
### Base de datos
- V19: la ronda del reporte ya no se limita a tres horas fijas; el reporte guarda turno y origen; intervalos de reporte en la configuración; nota y ronda en las alarmas.

## [0.6.0-F1.6i] · 2026-12-08 (cierre de la F1.6)
### Añadido
- **Importar sedes desde Excel** (pestaña Mapa, solo el administrador): plantilla, vista previa que no guarda nada y creación de las sedes nuevas. Cada fila lleva su punto (latitud y longitud).
- **El supervisor ve la programación**: «Semana» y «Descanseros» de todas las sedes, solo para mirar, sin DNI ni celulares y sin distinguir permiso de descanso médico.
### Cambiado
- **Bitácora del supervisor:** ve los registros de las sedes de todas las zonas (antes, solo su zona). No ve los registros de administración.
### Base de datos
- V18: permiso nuevo `PROGRAMACION_VER` (administrador y supervisor).

## [0.6.0-F1.6h] · 2026-12-08 (el supervisor mira todo y no edita)
### Cambiado
- **El supervisor ve todas las sedes** en el Mapa (con los agentes), en Sedes y relevos y en Solicitudes, además del Tareo. Tiene el filtro por zona para ordenarse.
- **El supervisor ya no edita geocercas**, ni de su zona: solo el administrador.
- **Sigue autorizando** dobles turnos, cambios de sede y coberturas, solo en su zona.
### Base de datos
- V17: se quita al supervisor el permiso de editar geocercas.

## [0.6.0-F1.6g] · 2026-12-07 (fase F1.6, cuarta parte: importar agentes desde Excel)
### Nuevo
- **Programación → Personal → «Importar agentes desde Excel»** (solo el administrador): descarga la plantilla, súbela llena y mira la **vista previa** fila por fila; nada se guarda hasta pulsar «Cargar».
- Solo se cargan las filas nuevas y sin observaciones. Un agente que ya existe no se modifica; lo repetido se marca y no se carga.
- El archivo subido se lee con límites estrictos (tamaño, filas, sin fórmulas ni contenido externo).
### Pruebas
- Java: `LectorExcelTest` (archivos normales, falsos, con fórmulas, con contenido externo y «bombas» de compresión) y `PersonalIT` con la importación completa.

## [0.6.0-F1.6f] · 2026-12-07 (fase F1.6, ajustes pedidos por el usuario)
### Cambiado
- **El supervisor ve el tareo de todas las sedes**, solo para mirar (antes, solo su zona). No corrige ni descarga el Excel.
### Nuevo
- **Personas repetidas marcadas:** si alguien aparece en dos filas (mismo DNI o mismo nombre), lleva «Repetido» en la pantalla y «REPETIDO» en el Excel.
- **Excel con todo el detalle:** dos hojas más, «Correcciones» (historial completo del mes) y «Coberturas» (pedidos de cobertura y dobles turnos de apoyo, con quién pidió y quién autorizó).

## [0.6.0-F1.6e] · 2026-12-07 (fase F1.6, cuarta parte: Excel del tareo)
### Nuevo
- **«Descargar Excel del mes»** en el Tareo (solo el administrador): un archivo con cinco hojas — Tareo (todo el personal con DNI, cada día y los totales), Detalle (día por día), Dobles turnos, Cambios de sede y Leyenda.
- Cada descarga queda en la bitácora. El archivo no contiene fórmulas: todo texto se guarda como texto.
### Técnico
- Generador de Excel propio, sin dependencias nuevas (D126).
### Pruebas
- Java: prueba unitaria `LibroExcelTest`; `TareoIT` descarga el Excel, lo abre y comprueba su contenido y quién puede bajarlo.

## [0.6.0-F1.6d] · 2026-12-07 (fase F1.6, tercera parte: correcciones del tareo)
### Nuevo
- **Corregir el tareo (solo el administrador):** pulsa el día de una persona, elige qué pasó (trabajó, falta, descanso, permiso, descanso médico, vacaciones, feriado libre) y escribe el motivo. No cambia las horas de ingreso y salida. Solo días que ya terminaron.
- **Historial:** cada corrección queda guardada (quién, cuándo, qué figuraba antes y por qué). Se puede quitar la corrección y también queda registrado. El día corregido lleva un lápiz (✎).
- **Aviso en el doble turno de apoyo:** si después del apoyo al agente le toca su turno propio, lo avisa al pedir y al autorizar.
### Base de datos
- V16: tabla `tareo_correccion`, de solo agregar.
### Pruebas
- BD: 402 → 416. Java: `TareoIT` con las correcciones.

## [0.6.0-F1.6c] · 2026-12-07 (fase F1.6, ajuste pedido por el usuario)
### Nuevo
- **Doble turno para cubrir un puesto sin asignar, también en otra sede:** al pedir cobertura, la lista tiene un segundo grupo «En doble turno (salen del turno anterior)» con la sede de donde sale cada agente; se indican las horas extras (1 a 12). Se autoriza igual. Las horas entran al tareo cuando llega al puesto y se valida su relevo.
### Cambiado
- **Tareo:** la sede se muestra por su nombre abreviado («S. Mirones», «S. V. Salvador») en cada día y en la fila de cada persona. El doble turno de apoyo muestra «+N h» y la sede.
### Base de datos
- V15: columna `horas` en `cobertura` y sus candados (solo quien trabajó el turno anterior con relevo validado).
### Pruebas
- BD: 394 → 402. Java: prueba unitaria `NombreCortoTest`; `CoberturaIT` con el doble turno.

## [0.6.0-F1.6b] · 2026-12-07 (fase F1.6, segunda parte: cobertura de puestos sin asignar)
### Nuevo
- **Pedir cobertura** (Sedes y relevos → abrir una sede a la que le falta asignar un puesto): el operador elige al agente y escribe el motivo. El agente **no** queda en el puesto hasta que lo autorice el supervisor de la zona o el administrador.
- **Autorizar o rechazar** desde la misma sede o desde la pestaña Solicitudes (sección «Cobertura de puestos sin asignar»). Quien pidió puede retirar su pedido.
- Puede cubrir quien no tiene turno ese día, también en su día de descanso o feriado libre (ese día pasa a ser trabajado). No puede quien está de permiso, descanso médico o vacaciones, ni quien trabaja el turno pegado.
- **Tareo:** el día de una cobertura autorizada sale marcado «cob.» y hay una columna «Cob.» en los totales.
### Corregido
- Tareo: al elegir un mes fuera de rango, el contador de personas quedaba con el número anterior.
### Base de datos
- V14: tabla `cobertura` con sus candados (quién pide, quién decide, zona del supervisor, una solicitud resuelta no se cambia, no se borra); permisos `COBERTURA_SOLICITAR` y `COBERTURA_AUTORIZAR`.
### Pruebas
- BD: 365 → 394. Java: prueba nueva `CoberturaIT` con el flujo completo.

## [0.6.0-F1.6a] · 2026-12-07 (fase F1.6, primera parte: tareo de asistencia)
### Nuevo
- **Pestaña Tareo:** la asistencia del mes, una fila por persona y una columna por día. En cada día trabajado: hora de ingreso (la del relevo validado), hora de salida (cuando llegó su relevo) y sede. Faltas automáticas, días libres, feriados trabajados, dobles turnos y totales del mes.
- Lo ven el administrador y el operador (todo) y el supervisor (solo su zona). A quien no corrige el tareo, permiso y descanso médico se le muestran juntos.
### Actualizado
- Spring Boot 4.1.2 → 4.2.0 y Spotless 2.44.4 → 2.46.1 (propuestas de Dependabot, probadas con los seis filtros).
### Base de datos
- V13: permisos `TAREO_VER` y `TAREO_CORREGIR`.
### Pruebas
- BD: 362 → 365. Java: prueba nueva `TareoIT` con un mes completo.

## [0.5.2-F1.5c] · 2026-12-07 (fase F1.5, tercera parte: supervisores por semana y servicios del turno)
### Nuevo
- **Servicios del turno** en «Sedes y relevos»: agentes programados contra los que piden las sedes (en su puesto, por confirmar, sin asignar), con una barra, y supervisores en servicio contra los requeridos.
- **Puestos sin asignar:** la tarjeta de cada sede dice cuántos puestos pide y nadie tiene asignados; esa sede ya no figura «Cubierta». Estado nuevo «Sin asignar» para la sede que pide agentes y no tiene a nadie programado.
- **Semana de los supervisores** (Programación → Supervisores): cada día, trabaja o descansa; avisa cuántos quedan en servicio contra los requeridos.
- **Supervisores requeridos** por turno, editables (vienen 2 de día y 1 de noche).
### Cambiado
- Se puede **agregar** a una persona a un turno que ya empezó, para cubrir un puesto sin asignar. Quitar o cambiar un turno empezado sigue sin poderse.
### Base de datos
- V12: tabla `supervisor_dia` con sus candados; dos valores de configuración para los supervisores requeridos.
### Pruebas
- BD: 348 → 362. Java: 63 unitarias y 51 de integración. Probada en la PC del usuario (informe §14).

## [0.5.1-F1.5b] · 2026-12-07 (fase F1.5, segunda parte: programación semanal y descanseros)
### Nuevo
- **Programación → Semana:** qué tiene cada persona cada día (turno de día o de noche en una sede, retén, descanso, permiso, descanso médico, vacaciones, feriado libre). Se ve por sede, con cuántos hay programados contra los que pide. Se cambia pulsando el día.
- **«Programar la semana automáticamente»:** llena los días sin programar con la sede, el turno y los descansos habituales de cada agente. No toca lo ya programado. En feriados se elige si trabajan o quedan libres.
- **Programación → Descanseros:** los puestos que quedan libres cada día y qué descansero los cubre; reparto automático.
- **Días de descanso habituales** en la ficha de cada agente.
- De esta programación sale el tablero de «Sedes y relevos».
### Reglas que decide el servidor
- Tope: una sede no recibe más agentes que los que pide. Nadie tiene dos turnos el mismo día ni trabaja en su día libre. Un turno que ya empezó no se cambia aquí.
- Dar de baja a un agente o a una sede quita sus turnos futuros de la programación (el mapa avisa cuántos). Solo lo impide un turno en curso.
### Base de datos
- V11: días de descanso del agente; tabla `dia_libre`; en `asignacion`, a quién cubre y motivo; un turno quitado queda como historia y no se reactiva; un puesto quitado no se valida.
### Pruebas
- BD: 314 → 348. Java: 62 unitarias y 50 de integración (2 nuevas en `ProgramacionIT`).

## [0.5.0-F1.5a] · 2026-12-07 (fase F1.5, primera parte: personal, agentes por sede, supervisores y feriados)
### Nuevo
- **Pestaña Programación** (solo el administrador), con cuatro partes:
  - **Personal:** alta, edición y baja de agentes. Cada uno es *titular* (con sede y turno habituales) o *descansero* (sin sede fija, de una zona). Búsqueda por nombre, DNI o sede; filtros por zona y tipo; los de baja se pueden reactivar.
  - **Agentes por sede:** cuántos agentes pide cada sede de día y de noche (0 a 50), comparado con sus titulares asignados.
  - **Supervisores:** lista con todos sus datos editables: apellidos y nombres, DNI, celular, turno, zonas a cargo (una o varias) y días de descanso.
  - **Feriados:** vienen cargados los nacionales (fin de 2026 y 2027); se agregan, se renombran y se quitan.
- Nada se borra: las bajas llevan motivo y todo cambio queda en la bitácora (con el DNI recortado a sus tres últimos dígitos y sin el celular).
### Base de datos
- V10: permiso `PERSONAL_GESTIONAR` (solo ADMIN); `agente` con tipo, sede y turno habituales y datos de baja; tablas `supervisor` y `feriado` con sus candados (permiso, nada se borra, baja con motivo); tope de 50 agentes por sede y turno.
### Datos de prueba
- Los agentes ficticios quedan con su sede y turno habituales; los retenes ficticios, como descanseros.
### Pruebas
- BD: 261 → 314. Java: 62 unitarias y 48 de integración (5 nuevas en `PersonalIT`). Probada en la PC del usuario (ver `docs/INFORME_PRUEBAS_F1.5.md`).

## [0.4.1-F1.4] · 2026-12-07 (fase F1.4, segunda parte: sedes y pines)
### Nuevo
- **Nueva sede** desde el mapa (solo el administrador): nombre, zona, punto y radio; el código se asigna solo.
- **Dar de baja y reactivar una sede**, con motivo. Una sede no se borra; no se da de baja si tiene agentes programados.
- **Pines adicionales** por sede (otras puertas): hasta 5, cada uno con su radio, a 500 m o menos del punto principal. El agente cuenta como «en su puesto» dentro de cualquiera. Se agregan y eliminan con motivo.
- La bitácora anota desde qué pin se validó un relevo o una llegada.
### Base de datos
- V9: permiso `SEDES_GESTIONAR`; tabla `sede_punto` con sus candados; alta y baja de sedes; distancia Haversine en la base; a una sede de baja no se le programan agentes.
### Corregido
- Error interno al abrir el mapa, texto «de el retén» y enlace externo del componente del mapa.
### Corregido (2026-12-07, reporte del usuario)
- «Di de baja a Manchay II y no desaparece»: el sistema rechazaba la baja (la sede tenía agentes programados) pero el aviso salía arriba del mapa, fuera de la vista. Ahora el mapa avisa ANTES de intentarlo (no muestra el botón y explica por qué), el aviso se trae a la vista y el motivo del rechazo se repite junto al botón.
### Pruebas
- BD: 213 → 261. Java: 62 unitarias y 43 de integración.

## [0.4.0-F1.4] · 2026-12-07 (fase F1.4, primera parte: mapa y geocercas)
### Nuevo
- **Pestaña Mapa:** las sedes con su geocerca sobre el mapa de calles de Lima (OpenStreetMap), por zona. El supervisor solo ve su zona.
- **Editar geocercas:** mover el punto (arrastrando, pulsando en el mapa o pegando coordenadas) y cambiar el radio de 40 a 300 m, con motivo. Historial de cambios con quién, cuándo, motivo y metros movidos; volver a cualquier versión anterior o al punto original. El ADMIN edita todas; el SUPERVISOR, las de su zona.
- Los cuadritos del mapa los trae el servidor (con caché, solo Lima): el navegador no sale a internet.
### Cambiado
- **Retén (D76):** enviarlo ya no cubre el puesto. Queda «en camino» hasta que el servidor confirma su llegada con la ubicación de su celular; se puede cancelar el envío con motivo. Si el titular llega antes, el retén queda libre solo.
- **Cambio de sede (D84):** lo autoriza el administrador o el supervisor de la zona.
- Los contenedores se encienden solos con Docker Desktop.
### Base de datos
- V8: historial de geocerca con motivo y verificación (parte del punto actual, permiso y zona, punto en Lima, restauración exacta); punto original fijo; tabla `envio_reten` con sus candados; un puesto «cubierto por retén» exige la llegada confirmada.
### Pruebas
- BD: 171 → 213. Java: pruebas nuevas del mapa (MapaIT, TeselasTest) y del retén con llegada.

## [0.3.0-F1.3] · 2026-12-05 (fase F1.3: relevos y contingencias)
### Nuevo
- **Sedes y relevos:** tablero en vivo por zona (cubierta, parcial, pendiente, sin relevo) con la fase del turno calculada con la hora del servidor; detalle por puesto con la ubicación del celular (solo para quien tiene permiso).
- Validar el relevo con la geocerca que calcula el servidor; excepción con motivo escrito; envío de retén de la misma zona.
- **Solicitudes con autorización:** doble turno (lo autoriza el supervisor de la zona) y cambio de sede (lo autoriza el administrador; el puesto se cubre cuando el servidor confirma la llegada). Autorización urgente por un supervisor de otra zona a los 10 minutos sin respuesta, con motivo.
- **Bitácora en la consola:** consulta por día, notas, anulación con motivo (solo el administrador) y verificación de integridad. Cada acción guarda su sede.
- **Simulador** solo para la PC de pruebas: turno con 148 agentes ficticios y ubicaciones ficticias.
- Base: V7 con solicitudes, 4 permisos nuevos, 3 parámetros nuevos y candados (cobertura respaldada, horas iguales a las autorizadas, origen con al menos un agente).
### Seguridad
- Fuera del turno asignado no se guarda la ubicación de un agente; ver distancias queda registrado.
### Corregido
- Al bloquear a una persona, su pantalla vuelve al ingreso en el siguiente clic de pestaña (antes, hasta 1 minuto).
- «Mi clave» ya no muestra el texto de clave temporal después de cambiarla.
### Pruebas
- BD: 128 → 171. Java: 44 → 54 unitarias; integración con PostgreSQL real 22 → 36.

## [0.2.0-F1.2] · 2026-12-05 (fase F1.2: ingreso y usuarios)
### Nuevo
- Pantalla de ingreso y consola con inicio, usuarios y cambio de clave (sin scripts ni estilos en línea; todo texto se pinta como texto).
- Ingreso: respuesta única ante cualquier fallo, bloqueo a los 5 intentos por 15 minutos, tope de 30 fallos por conexión en 10 minutos, historial de ingresos.
- Sesiones en la base: vencen a los 15 minutos sin uso, máximo 3 por persona, sesión nueva en cada ingreso. El rol y los permisos se leen de la base en cada petición: un bloqueo o cambio de rol surte efecto al instante.
- Clave temporal: se entrega una sola vez, vence en 60 minutos y obliga a elegir una clave propia (mínimo 12 caracteres) antes de usar cualquier otra función.
- Usuarios: crear, bloquear, desbloquear, dar de baja, clave temporal y cambio de rol y zona, con bitácora. El sistema nunca queda sin administrador.
- El instalador crea al primer administrador y muestra su clave temporal.
- Manual de uso: `docs/MANUAL_DE_USO.md`.
### Seguridad
- La cookie de sesión se define de forma explícita (HttpOnly, SameSite=Strict y solo HTTPS fuera de la PC de pruebas). Una prueba detectó que con los valores por defecto del marco no llevaba esas marcas en el entorno de pruebas.
### Pruebas
- Integración con PostgreSQL real: 8 → 22 (14 nuevas de ingreso y usuarios). El filtro de instalación hace un ingreso real de extremo a extremo contra el sistema encendido.

## [0.1.4-F1.1] · 2026-12-05 (revisión 4: doble filtro, refuerzos e instalador)
### Seguridad
- Base: `db/init/01_endurecer.sql` (repetible). La aplicación tiene tiempo máximo por consulta (30 s), por candado (10 s) y por transacción abandonada (60 s), y tope de conexiones; el usuario de respaldos nace en solo lectura; nadie ajeno a los tres usuarios del sistema puede conectarse a la base ni crear tablas temporales; los cambios de estructura quedan en el registro.
- Contenedores: sin permisos especiales de Linux (`cap_drop: ALL`, `no-new-privileges`), disco de solo lectura para el sistema, límites de memoria y procesos. La base de datos ya no publica ningún puerto.
- Servidor: tope de 1 MiB por envío (rechazo 413 antes de leer), subida de archivos apagada hasta que exista el envío de fotos, topes de Tomcat, cabeceras de aislamiento entre sitios (COOP, CORP).
- Filtros automáticos: acciones de GitHub fijadas a su huella exacta, sin credenciales persistentes, con tiempo máximo.
### Instalación
- `instalar.bat` / `instalar.ps1` / `apagar.bat`: instalación de prueba con doble clic. Crea el `.env` con claves al azar de 40 caracteres, enciende todo y verifica salud y cierre (401). Probado de verdad en cada subida: completo en Linux y la preparación en Windows (PowerShell 5.1).
- La comprobación de salud de la base ya no puede dar «lista» antes de tiempo en el primer arranque.
### Prototipo (mockup)
- Copia en `docs/mockup/` con sus pruebas (`docs/mockup/pruebas/correr.sh`) y filtro propio.
- Corregido: el tablero del día ahora sale de la programación (un titular que descansa lo cubre su descansero o el puesto queda «sin asignar»); los dobles turnos se suman por persona y sede, no por nombre.
### Pruebas
- BD: 116 → 128. Java: 44 unitarias; integración con PostgreSQL real 6 → 8 (envío gigante, límites de la base) y la de cabeceras ampliada. Prototipo: 5 guiones de prueba. Filtros en GitHub: 4 → 6.

## [0.1.3-F1.1] · 2026-12-04 (revisión 3)
### Seguridad
- BouncyCastle 1.87 (5 vulnerabilidades en 1.81) y OSV-Scanner 2.7.1.
- V6: candados en la base (retención de lecturas, historial de geocerca, supervisor con zona, retén de la misma zona, horas extras, relevo, matriz de permisos, configuración).
### Integración continua
- Cuarto filtro: instalación con Docker igual que la guía. Acciones actualizadas. Dependabot con Java 21 fijo.
### Pruebas
- BD: 86 → 116.

## [0.1.2-F1.1] · 2026-12-03 (cierre de F1.1)
### Integración continua
- Respaldo y restauración con `pg_dump`/`pg_restore` de la misma versión del servidor (16) y `--exit-on-error`.
- gitleaks ejecutado directamente (binario verificado por SHA-256) sobre todo el historial.
- Código formateado con Google Java Format (solo presentación; verificado token por token). El formato vuelve a bloquear.

## [0.1.1-F1.1] · 2026-12-03 (doble filtro, revisión 2)
### Seguridad
- La verificación de arranque corre antes de migrar la base y de abrir el puerto; rechaza perfiles desconocidos (H1).
- Cabeceras del proxy solo de IP internas (H2). Registro de sesiones en la base (H7).
- `docker-compose`: el sistema ya no recibe la clave del superusuario ni la de respaldos (H5).
- V5: la base exige la excepción con motivo antes de «validado con excepción» (H3); la aplicación ya no usa la secuencia de la bitácora (H6).
### Corregido
- Falso «salto imposible» por el margen de error del GPS (H4).
- Datos de prueba como migración repetible `R__` (H10).
- El formato del código ya no pone en rojo el doble filtro (H8).
### Pruebas
- BD: 79 → 86. Núcleo Java: 37 → 38. Verificación de arranque: +2.

## [0.1.0-F1.1] · 2026-12-03 (fase abierta)
### Agregado
- Modelo de datos completo (V1): usuarios, roles, permisos, zonas, sedes con geocerca e historial, agentes, asignaciones y retenes, lecturas de ubicación, estado vivo por agente, relevos, excepciones, contingencias, horas extras, pulsos, alertas, novedades, consentimientos, registro de acceso a ubicaciones, configuración, eventos para n8n (outbox), importaciones, sesiones.
- Bitácora de solo agregar con cadena de hashes SHA-256, anulación como registro nuevo con motivo, verificación de integridad (V2).
- Privilegios mínimos para `cecom_app` y `cecom_backup` (V3). Datos base y matriz de permisos configurable (V4).
- Núcleo de reglas en Java: Haversine, estados GPS, baja confianza, salto imposible, hora futura, lecturas tardías, fecha operativa, ventana de relevo, pulso nocturno, neutralización de fórmulas Excel.
- Esqueleto Spring Boot 4.1: seguridad HTTP (CSP, HSTS, cookies seguras, CSRF, 401 por defecto), arranque seguro por defecto en producción, reloj del servidor.
- Doble filtro en GitHub Actions; Dependabot; Docker y docker-compose; guía de instalación.
### Corregido (durante las pruebas)
- Anulación de bitácora sin motivo era posible (regla SQL con NULL).
- Agente en el borde exacto de la geocerca quedaba fuera por redondeo.
- Números de bitácora saltaban de 2 en 2.
- Perfil por defecto pasaba a producción (antes desarrollo).
