# Informe de pruebas · Fase F1.8 (ocurrencias, emergencia y cierre de la consola)

Este informe se llena por partes. **Esta revisión no reemplaza una auditoría independiente. El sistema no está listo para datos reales de personal.**

## 1. Primera parte: emergencia (D150 a D154) · 2026-12-08

**Qué se construyó.**

- Cuando un agente envía una emergencia, le llega a **todos a la vez**: administrador, operador y supervisores de cualquier zona.
- En la consola aparece una **barra roja** arriba de todas las pantallas, con sonido cada 2,5 segundos, hasta que alguien la atiende. El título de la pestaña del navegador pasa a «(1) EMERGENCIA».
- La atiende cualquiera de los tres, escribiendo qué se hizo. No se borra: queda con quién y a qué hora, y pasa a la bitácora.
- Las emergencias de las últimas 24 horas quedan en «Reportes y alertas».
- Una emergencia nunca se rechaza por estar fuera de turno. No se pide ninguna ubicación nueva.
- Simulador (solo PC de pruebas): «Enviar una emergencia de prueba».

**Lo que NO está todavía.** El botón de emergencia del celular (llega con la app, F2). Avisos fuera de la consola, por WhatsApp o llamada (n8n, con el despliegue F1.9): **hoy la emergencia solo se ve y se oye si alguien tiene la consola abierta.** El televisor no la muestra.

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.8-emergencia` (commit `2009096`). Base de datos: 439 de 439.

| Prueba | Qué comprueba |
|---|---|
| `EmergenciaIT.emergencia` | Un agente fuera de turno envía la emergencia y se recibe. Si pulsa otra vez, el aviso se guarda pero no hay una segunda alarma. La ven administrador, operador y supervisores del Norte y del Sur; el televisor no (403); sin sesión, 401. La respuesta no trae coordenadas, DNI ni celular. El texto del agente se guarda tal cual y se muestra como texto. Atender: televisor 403; nota corta 400; un supervisor la atiende; nadie puede atenderla otra vez (409). Una emergencia nueva después de atendida sí crea otra alarma. Recibir y atender quedan en la bitácora. El aviso del agente no se puede cambiar en la base. Un agente que no existe no envía nada (404). El simulador es solo del administrador. |
| `ProhibicionesTest` | Sin librerías externas ni archivos de audio de terceros: el sonido lo genera el navegador. Sin HTML crudo en el JavaScript. |
| `probar_bd.py` | El permiso de atender emergencias lo tienen administrador, operador y supervisor; la aplicación no puede borrar los avisos de los agentes. |

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. Ver: `PULSO_VER`. Atender: `EMERGENCIA_ATENDER`. En la ruta y otra vez en el servicio. |
| 2 | Autenticación | Abierto el hallazgo 31 de la F1.7: la ruta del celular llega con la app. Ver hallazgo 40. |
| 3 | Inyección | OK. Consultas con parámetros; texto y nota por `TextoSeguro`; la consola usa `textContent`. |
| 4 | Geocerca | OK. No se pide, mueve ni corrige ninguna ubicación; solo se enlaza la última lectura que ya existía. |
| 5 | Bitácora | OK. `EMERGENCIA_RECIBIDA` (sistema) y `EMERGENCIA_ATENDIDA` (persona). El aviso es de solo agregar. |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK (la prueba de secretos detectó un nombre de variable dudoso y se cambió). |
| 8 | Datos personales | OK. La barra muestra nombre, sede y texto; no muestra ubicación. |
| 9 | Transporte y respaldo | NO APLICA (F1.9). |
| 10 | Casos límite | OK los probados: fuera de turno, sin sede, pulsar varias veces, atender dos veces. Ver hallazgos 41 y 42. |
| 11 | Dependencias | OK (sin dependencias nuevas). |
| 12 | Exportaciones | NO APLICA. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 40 | Cuando exista la app, habrá que limitar cuántas emergencias puede enviar un mismo celular por minuto, para que nadie sature la consola. | Media | F2 | Se construye con la ruta del celular. | Planificado |
| 41 | La emergencia solo avisa dentro de la consola. Si nadie la tiene abierta, o el volumen está apagado, nadie se entera. | **Alta** | Operación | Con el despliegue (F1.9): aviso por WhatsApp o llamada con n8n. Mientras tanto: una PC del centro de control siempre con la consola abierta y el volumen encendido. **Decisión y contrato del usuario.** | Abierto |
| 42 | Los navegadores bloquean el sonido hasta que la persona toca la página. La barra lo avisa, pero una pantalla recién abierta que nadie tocó no suena. | Media | Consola | El aviso en la barra y en el manual. Pendiente para el modo televisor. | Aceptado |
| 43 | Claude no puede oír la PC: no verificó que el pitido se escuche. | — | Prueba | **Lo debe comprobar el usuario** con «Enviar una emergencia de prueba». | Por probar |

**Prueba en la PC (12:11).** Instalada la versión 0.8.0-F1.8a con `instalar.bat`, con la sesión de administrador y un agente ficticio:

1. Simulador → «Enviar una emergencia de prueba»: apareció la barra roja «EMERGENCIA · Aguilar Medina, Andrés · S05 · COMAS (Norte)» con su texto y el botón «Atender…». El título de la pestaña pasó a «(1) EMERGENCIA».
2. Se envió otra vez: «El centro de control ya tiene tu emergencia»; siguió habiendo una sola.
3. «Atender…» con una nota de dos letras: rechazada con su mensaje. Con una nota completa: la barra desapareció y el título volvió a la normalidad.
4. En «Reportes y alertas» quedó en «Emergencias» como atendida por «Administrador inicial», con la nota. En la bitácora de la sede quedaron «EMERGENCIA_RECIBIDA» y «EMERGENCIA_ATENDIDA».

**No probado en la PC:** que el pitido se oiga (Claude no escucha el audio de la PC); entrar como operador o supervisor; el botón del celular (no existe la app).

## 2. Segunda parte: ocurrencias con foto (D58, D155 a D157) · 2026-12-08

**Qué se construyó.**

- El agente reporta una ocurrencia con un texto y hasta 3 fotos. En la consola, la pestaña **Ocurrencias** muestra las que nadie atendió y las atendidas de los últimos 7 días; su número son las que faltan.
- **Fotos protegidas:** el servidor no guarda el archivo tal como llega; lo abre, comprueba que es una foto y lo vuelve a escribir (sin los datos ocultos de la cámara, como la ubicación). Máximo 700 KB por foto; las grandes se reducen a 1600 de lado.
- **Abrir las fotos queda en la bitácora**, con quién las abrió. No se guardan en el navegador y se sueltan al salir de la pestaña.
- **Atender** es escribir la respuesta, una sola vez.
- **Retención:** a los 90 días la imagen se vacía sola; queda el texto y la constancia. La base no deja vaciarla antes ni borrar la fila.
- Ven, abren fotos y atienden: administrador, operador y supervisores.
- Simulador (solo PC de pruebas): «Enviar una ocurrencia de prueba (con 2 fotos)».

**Lo que NO está todavía.** El envío desde el celular y la cámara (app, F2). Editar desde la consola el número de fotos y los días de retención (pantalla de configuración, siguiente parte de la F1.8).

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.8-ocurrencias` (commit `9bc80f6`). Base de datos: 445 de 445.

| Prueba | Qué comprueba |
|---|---|
| `FotosTest` | Una foto JPG o PNG sale reescrita como JPEG, se puede abrir y no lleva el bloque de datos de la cámara. Una foto grande se reduce a 1600 de lado. Se rechazan: texto, vacío, GIF, archivo de más de 700 KB y foto dañada. |
| `OcurrenciaIT.ocurrencias` | La lista la ven administrador, operador y supervisor; el televisor no (403); sin sesión 401; la lista no trae fotos, DNI ni coordenadas. Abrir fotos: televisor 403; devuelve las dos fotos como JPEG; cada apertura queda en la bitácora. Lo guardado es un JPEG reescrito (el simulador envió PNG). Atender: nota corta 400; una sola vez (409). Foto inválida, cuatro fotos o texto corto: se rechaza y no se guarda nada. El mismo aviso reenviado no se duplica. Retención: la base no deja vaciar ni borrar una foto reciente (ni aunque el servicio se equivocara de fecha); una foto de hace 100 días se vacía sola, la lista lo refleja y queda en la bitácora. |
| `probar_bd.py` | 3 fotos y 90 días por defecto; la aplicación no puede borrar fotos, ni cambiarles la fecha, ni cambiar una atención; el respaldo solo lee; el permiso lo tienen administrador, operador y supervisor. |

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. Lista: `PULSO_VER`. Fotos y atender: `OCURRENCIA_ATENDER`, en la ruta y en el servicio. |
| 2 | Autenticación | Sigue abierto el hallazgo 31 (ruta del celular, con la app). |
| 3 | Inyección | OK. Consultas con parámetros; textos por `TextoSeguro` y `textContent`. La consola solo acepta como imagen un JPEG que empiece con el prefijo que escribe el servidor. |
| 4 | Geocerca | NO APLICA. La foto pierde la ubicación que la cámara guarda dentro del archivo. |
| 5 | Bitácora | OK. Recibir, abrir fotos, atender y vaciar por retención quedan en la bitácora. Texto y atención son de solo agregar. |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. |
| 8 | Datos personales | OK con observación: ver hallazgos 44 y 45. |
| 9 | Transporte y respaldo | Las fotos van en la base y entran en el respaldo. HTTPS: F1.9. |
| 10 | Casos límite | OK los probados: archivo que no es foto, foto dañada, foto enorme (se miran las medidas antes de abrirla), demasiadas fotos, reenvío repetido. |
| 11 | Dependencias | OK. Sin librerías nuevas: se usa el lector de imágenes de Java. |
| 12 | Exportaciones | NO APLICA. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 44 | Las fotos pueden mostrar a pacientes, visitantes o menores de edad en las sedes. | **Alta (legal)** | Ocurrencias | Ya hay: permiso, registro de cada apertura y vaciado a los 90 días. **Falta la revisión legal** (Ley 29733): quién puede verlas, por cuánto tiempo y qué se le avisa al agente. | Abierto (legal) |
| 45 | Quien abre una foto en la consola puede copiarla con una captura de pantalla; el sistema no lo puede impedir. | Media | Consola | El aviso en pantalla y en el manual; la bitácora dice quién las abrió. Es una regla de conducta para el personal. | Aceptado |
| 46 | Las fotos se guardan en la base de datos: muchas fotos hacen crecer el respaldo. Con 3 fotos de unos 300 KB y 50 ocurrencias al día serían unos 4 GB en 90 días. | Baja | Despliegue | Tenerlo en cuenta al contratar el servidor (F1.9). | Para el despliegue |
| 47 | Cuando exista la app, cada foto viajará en un envío aparte (el servidor no acepta envíos de más de 1 MB). | — | F2 | Se construye con la ruta del celular. | Planificado |

**Prueba en la PC (12:38).** Instalada la versión 0.8.0-F1.8b con `instalar.bat`, con la sesión de administrador y una agente ficticia:

1. Simulador → «Enviar una ocurrencia de prueba (con 2 fotos)»: la pestaña pasó a «Ocurrencias (1)».
2. En la pestaña apareció «Sin atender · Campos Díaz, Lucía · S31 · MANCHAY II (Sur)» con su texto y el botón «Ver las 2 fotos».
3. «Ver las 2 fotos»: se mostraron las dos imágenes (640 × 480, de 26 y 42 KB, franjas de colores).
4. «Atender…» con una respuesta: quedó «Atendida por Administrador inicial» y la pestaña volvió a «Ocurrencias».
5. En la bitácora de la sede quedaron «OCURRENCIA_RECIBIDA» (sistema), «OCURRENCIA_FOTOS_VISTAS» y «OCURRENCIA_ATENDIDA» (con el usuario).
6. Al cambiar de pestaña, las fotos dejaron de estar en la pantalla.

**No probado en la PC:** entrar como operador o supervisor (Claude no escribe contraseñas); fotos reales de una cámara (no existe la app); el vaciado a los 90 días (lo cubre la prueba automática).

## 3. Tercera parte: pantalla de configuración y tabla de permisos (D158 a D160) · 2026-12-08

**Qué se construyó.**

- Pestaña **Configuración** (solo el administrador): todos los valores del sistema en un lugar. 16 se cambian ahí, de a uno, con el motivo escrito; cada cambio queda en la bitácora con el valor de antes.
- Los valores que van en pareja se siguen cambiando en su propia pantalla; aquí solo se ven, con la indicación de dónde se cambian. Cinco son fijos por ahora.
- **«Qué puede hacer cada rol»:** tabla de los 39 permisos por rol, solo para mirar.
- El modo televisor no se construye (D158).

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.8-configuracion` (commit `b9ffb30`). Sin migración.

| Prueba | Qué comprueba |
|---|---|
| `ConfiguracionIT.configuracion` | Operador, supervisor y televisor no ven ni cambian nada (403); sin sesión 401. La pantalla trae los cuatro grupos y 16 valores editables; no trae contraseñas ni datos de personas. La tabla de permisos coincide con la base (geocercas: solo administrador; emergencias: los tres). Se rechazan: motivo corto, valor fuera de límites, letras, decimales en un valor entero, el mismo valor, un valor que no existe, un valor en pareja (con la indicación de dónde se cambia) y un valor fijo. Un cambio válido sube la versión y queda en la bitácora; con la versión vieja ya no se puede (409). Un valor con decimales se acepta escrito con coma. |

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. Todo exige `CONFIG_EDITAR`, en la ruta y en el servicio. La tabla de permisos no se puede editar desde la consola. |
| 3 | Inyección | OK. El valor solo acepta dígitos (y un punto decimal); el motivo pasa por `TextoSeguro`; consultas con parámetros. |
| 5 | Bitácora | OK. Cada cambio queda con el valor anterior, el nuevo, el motivo y quién lo hizo. |
| 7 | Secretos | OK. La pantalla no muestra claves ni el contenido del archivo de claves del servidor. |
| 10 | Casos límite | OK: dos personas cambiando el mismo valor (la segunda recibe «actualiza la pantalla»); la base vuelve a comprobar los límites. |
| 2, 4, 6, 8, 9, 11, 12 | — | NO APLICA en esta parte. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 48 | Cinco valores de la tabla de configuración no los lee el sistema todavía: el inicio de los dos turnos, el radio por defecto de la geocerca, el cierre de sesión por inactividad y los días de retención de las ubicaciones. | Media | Configuración | La pantalla los muestra como «fijo por ahora» para no engañar. Pendiente: conectarlos. | Abierto |
| 49 | **No existe todavía la tarea que borra las ubicaciones con más de 90 días** (la regla 8 la pide). La base ya impide borrar antes de tiempo, pero nadie borra después. | **Alta (legal)** | Retención | Pendiente: construirla antes de usar datos reales (va con el cierre de la consola o el despliegue). | Abierto |
| 50 | Los valores de «Ubicación del celular» cambian cuándo una ubicación se considera confiable; un valor mal puesto puede dar relevos por válidos o por inválidos sin razón. | Media | Configuración | Límites en la base, motivo obligatorio, aviso en pantalla y registro en la bitácora. Recomendación: no tocarlos sin una prueba de campo. | Aceptado |

**Prueba en la PC (12:58).** Instalada la versión 0.8.0-F1.8c, con la sesión de administrador: la pestaña muestra los cuatro grupos, los valores de otras pantallas y la tabla de 39 permisos por rol. «Fotos que puede llevar una ocurrencia»: 9 fue rechazado («entre 0 y 5»); de 3 a 2 se guardó y quedó en la bitácora; se devolvió a 3 (también en la bitácora). **No probado en la PC:** que un operador o un supervisor no vean la pestaña (Claude no escribe contraseñas; lo cubre la prueba automática).

## 4. Cuarta parte: parte diario (D161) · 2026-12-08

**Qué se construyó.** La pestaña **Parte diario**: el resumen de un día de operación (turno de día y turno de noche), armado con lo que ya está guardado. Números por turno (puestos, relevos, coberturas, reportes y alarmas, asistencia), ocurrencias, emergencias con lo que se hizo, puestos sin relevo y relevos validados con excepción. Se imprime desde el navegador. Lo ven administrador, operador y supervisores. No cambia ningún dato.

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.8-parte`. Sin migración.

| Prueba | Qué comprueba |
|---|---|
| `ParteIT.parteDiario` | En un día armado a propósito (15/03/2021): 3 puestos, 2 validados, 1 sin relevo, 1 reporte aceptado, 1 alarma por reporte omitido sin atender y 1 emergencia a las 15:20; un cuarto puesto quitado de la programación no se cuenta. El turno de noche sale en cero. La lista de puestos sin relevo trae al agente correcto. Una fecha mal escrita da 400; el televisor 403; sin sesión 401. Un supervisor de otra zona lo ve entero. La respuesta no trae DNI, celulares ni coordenadas. El parte de hoy se arma sin error para los tres roles. |

**Revisión de seguridad (filtro 2).** Permisos: `PARTE_VER` en la ruta y en el servicio (OK). Inyección: la fecha se convierte a fecha antes de usarse; consultas con parámetros; textos con `textContent` (OK). Datos personales: nombres de agentes y motivos escritos por el personal; sin DNI, celulares ni ubicaciones (OK). El parte solo lee: no escribe en la bitácora. Los demás puntos no aplican.

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 51 | En la primera versión, el número de «sin relevo» contaba un puesto quitado de la programación y la lista no: 69 contra 68 en la PC. | Baja | Parte diario | Corregido: los puestos cancelados no se cuentan. Prueba automática agregada. | Corregido |
| 52 | El parte impreso o en PDF sale del sistema: ya no queda registro de quién lo ve. | Media | Operación | Aviso en pantalla y en el manual. Regla de conducta para el personal. | Aceptado |
| 53 | El parte no se envía solo por correo. | — | F1.9 | Va con n8n en el despliegue. | Planificado |

**Prueba en la PC (13:13).** Instalada la versión 0.8.0-F1.8d, con la sesión de administrador. El parte de hoy mostró lo hecho durante el día con los agentes ficticios: 71 puestos de día, 2 relevos validados, 1 reporte aceptado y 1 rechazado, 3 alarmas por reporte omitido (1 atendida), 71 confirmaciones para la noche, 1 aviso de «no iré», 2 alertas por no confirmar, 1 ocurrencia atendida y 2 emergencias atendidas. El parte de ayer también se armó. Una fecha futura fue rechazada con su mensaje. **No probado en la PC:** la impresión en papel (Claude no imprime) ni la vista de un operador o un supervisor.

## 5. Quinta parte: borrado de las ubicaciones vencidas (hallazgo 49, D162) · 2026-12-08

**Qué se construyó.**

- **Una vez por hora** (y a los 2 minutos de encender el servidor) el sistema borra las ubicaciones de los celulares recibidas hace más de 90 días. Si el servidor o la PC estuvieron apagados, se pone al día en la siguiente pasada.
- Borra **por grupos** de 5.000, hasta 200.000 por pasada, para no ocupar la base mucho rato; lo que falte sigue en la próxima hora.
- **Lo que se conserva:** relevos, reportes (pulsos), excepciones, envíos de retén, cambios de sede, avisos de los agentes y el estado de cada agente. Conservan su resultado y su distancia; solo pierden el enlace a la ubicación borrada (D24).
- En la bitácora queda **una sola anotación por pasada** («UBICACIONES_BORRADAS_POR_RETENCION») con cuántas se borraron, los días aplicados y la fecha límite. No lleva nombres ni coordenadas. Si no había nada vencido, no se anota nada.
- **Margen de una hora:** se borra lo que tiene 90 días y una hora, para que una pequeña diferencia entre el reloj del servidor y el de la base no haga rechazar un grupo.

**Hallazgo de esta revisión, corregido en la base (V24).** El candado que impide borrar una ubicación reciente (V6) tomaba los días de la configuración, y la aplicación puede cambiar ese valor (el mínimo era 1). Con bajarlo a 1 se podía borrar la ubicación de ayer y enviar otra en su lugar: en la práctica, «corregir» dónde estuvo un agente (regla 2). Ahora la base usa **un piso fijo de 90 días** y el valor de la configuración no acepta menos de 90. Se puede guardar más tiempo, nunca menos. En la pantalla de Configuración el valor sigue sin poder cambiarse y explica por qué.

**Pruebas automáticas (filtro 1).**

| Prueba | Qué comprueba |
|---|---|
| `RetencionIT.borradoPorRetencion` | Una ubicación de hace 100 días se borra y las de 89 días y de hoy se quedan. Nadie puede borrar a mano una de hoy (RETENCION_VIGENTE). El aviso del agente que apuntaba a la ubicación sigue con su texto, sin el enlace; el estado del agente también. Una sola anotación en la bitácora, sin coordenadas ni nombres. Una segunda pasada sin nada vencido no borra ni anota. |
| `RetencionIT.plazoMinimo` | La aplicación no puede bajar el plazo a 30 días (CONFIG_INVALIDA). Con el plazo en 120 días, una ubicación de 100 días no se borra (ni con la tarea ni a mano); al volver a 90, sí. |
| `probar_bd.py` (14 nuevas) | Una ubicación de 100 días enlazada desde las **siete** tablas que pueden apuntar a una ubicación (relevo, pulso, excepción, aviso, estado del agente, cambio de sede y envío de retén) se borra sin que ningún candado lo impida; cada registro conserva su estado, su distancia y su llegada, sin el enlace. La aplicación no baja el plazo de 90; sí lo alarga. Aunque un superusuario fuerce el plazo a 1 día, la base no deja borrar una ubicación de 30 días. |

Base de datos: 459 de 459 (local). Los seis filtros en GitHub: ver el estado al final de esta sección.

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | NO APLICA: no hay ruta nueva; la tarea la corre el propio servidor. |
| 2 | Autenticación | NO APLICA. |
| 3 | Inyección | OK. Una sola consulta, con parámetros. |
| 4 | Geocerca | OK. No se mueve ni se corrige ninguna ubicación: solo se borran las vencidas. La base lo vuelve a comprobar fila por fila. |
| 5 | Bitácora | OK. Una anotación del sistema por pasada. Relevos, reportes y excepciones siguen siendo de solo agregar: la base solo permite poner en blanco el enlace. |
| 6 | Excepciones | OK. La excepción conserva su motivo y su distancia. |
| 7 | Secretos | OK. |
| 8 | Datos personales | OK. Se cumple el plazo de la regla 8. La anotación no lleva datos personales. Ver hallazgo 55. |
| 9 | Transporte y respaldo | Ver hallazgo 56. |
| 10 | Casos límite | OK: nada que borrar, mucho que borrar (por grupos), reloj del servidor adelantado (margen de una hora), plazo alargado, intento de acortarlo. |
| 11 | Dependencias | OK. Sin dependencias nuevas. |
| 12 | Exportaciones | NO APLICA. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 49 | No existía la tarea que borra las ubicaciones de más de 90 días. | **Alta (legal)** | Retención | Construida en esta parte. | **Corregido** |
| 54 | El plazo de retención se podía bajar desde la aplicación (mínimo 1) y así borrar ubicaciones recientes, saltándose la regla 2. | **Alta** | Base de datos | V24: piso fijo de 90 días en el candado y mínimo 90 en la configuración. Pruebas de base y de Java. | **Corregido** |
| 55 | El registro de consultas de ubicación (`acceso_ubicacion_log`) no tiene todavía un plazo de retención propio: guarda quién vio distancias y cuándo, sin coordenadas. | Baja | Retención | Definir el plazo en la revisión legal (es registro de auditoría: puede convenir guardarlo más tiempo). | Abierto (legal) |
| 56 | Los respaldos guardan las ubicaciones del día en que se hicieron; una ubicación borrada sigue en los respaldos viejos hasta que estos se eliminen. | Media | Despliegue | En la F1.9: rotar los respaldos para que ninguno pase de 90 días (o el plazo que fije el abogado). | Para el despliegue |

**Seis filtros en verde** en la rama `f1.8-retencion` (ejecución 48137962297): BD 459, Java con `RetencionIT`.

**Prueba en la PC (14:17).** Instalada la versión 0.8.0-F1.8e con `instalar.bat`. El servidor volvió con la sesión del administrador abierta y aplicó la migración V24. En **Configuración**, «Días que se guardan las lecturas de ubicación» se muestra fijo en 90, con límites «de 90 a 3650» y la nota que explica el borrado automático. La bitácora quedó íntegra. No se borró nada porque en la PC no hay ubicaciones de más de 90 días (los datos de prueba son de esta semana). El borrado mismo lo cubren las pruebas automáticas.
