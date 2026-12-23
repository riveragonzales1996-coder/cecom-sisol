# Revisión integral del código · 2026-12-17

Pedido del usuario: «analiza todo el código de CECOM, busca fallas, corrígelas y preséntame un informe al finalizar».

Rama: `revision-integral` (sale de `main` en aa59fe2). **Pasó a `main` el 2026-12-19** con el visto bueno del usuario, junto con las correcciones de las dos adendas de abajo (§11).

> **Adenda del 2026-12-19:** al preparar la prueba en el celular se encontró una falla más, la **194** (alta): sin señal, el aviso «Tu emergencia NO salió» no llegaba a los 30 minutos. Está corregida en la rama `aviso-emergencia-30min` (app **0.6.11**), que sale de esta y la incluye. Ver §10.

> **Otra adenda del 2026-12-19:** dos hallazgos más, por reportes del usuario: **195** (crítico, D264: sin abrir «Sedes y relevos» en la consola, a los agentes no les aparecía «Reportar mi llegada») y **196** (medio, D265: a quien se iba con su relevo ya en el puesto le saltaba «Salió de su puesto»). Están corregidos en la rama `llegada-una-hora-antes`, que incluye esta revisión. Su app es la **0.6.12**: donde más abajo dice 0.6.11, vale la 0.6.12.

> **Importante:** esta revisión la hizo Claude leyendo el código y probando en GitHub. **No reemplaza una auditoría independiente** hecha por una persona o empresa especializada (D239: el usuario decidió no hacerla por ahora; se recomienda reconsiderarla, sobre todo por la emergencia y los datos personales).

## 1. Resumen en palabras sencillas

- Se revisó **todo** el sistema: el servidor, la base de datos, la consola, la app del agente, los respaldos y la instalación.
- Se encontraron **43 fallas nuevas** (numeradas del 151 al 193; las anteriores ya estaban en otros informes):
  - **1 crítica:** con poca señal, la app podía decir «Recibida» a una emergencia que **nunca llegó** al centro de control.
  - 7 altas, 19 medias y 16 bajas.
- **Corregidas: 22** (entre ellas la crítica y 4 de las altas). **En parte: 2.** **Pendientes: 19**: de esas, 6 necesitan que el usuario decida una regla del negocio y las otras son cambios más grandes que conviene hacer aparte, con calma y con sus pruebas.
- Las correcciones llevan una actualización de la base de datos (V39) y una app nueva (**0.6.10**).

## 2. Qué se revisó y cómo

Ocho revisiones de solo lectura, cada una sobre una parte del sistema, y después las correcciones:

1. Base de datos (migraciones V1 a V38: permisos, candados, borrado a los 90 días).
2. Operación (relevos, doble turno, retén, cambio de sede).
3. GPS, alertas de ubicación, mapa y borrado de ubicaciones.
4. Seguridad (ingreso, claves, sesiones, respaldos, modo Wi-Fi).
5. Programación, tareo e importación desde Excel.
6. Emergencias, ocurrencias, reportes de ronda y asistencia (lado del servidor).
7. La app del agente (Android).
8. La consola (pantallas del navegador).

En esta computadora no están instalados Java ni Android, así que **todas las pruebas automáticas corren en GitHub** (los «9 filtros»). Las pantallas de la consola sí se probaron aquí, en el navegador integrado y con datos ficticios.

## 3. Tabla de hallazgos

Severidad: **Crítica** (pone en riesgo a una persona o la confianza en el sistema), **Alta**, **Media**, **Baja**.

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 151 | Una ubicación con la hora del celular adelantada (y sin la edad medida) congelaba el estado del agente: no saltaba la alerta de salida ni la de «sin señal», y el operador no podía validar el relevo | Alta | `ServicioUbicacion`; «última ubicación» en `OperacionRepositorio`, `ReporteRepositorio`, `EmergenciaRepositorio` | El estado y las alertas usan como mucho la hora en que la ubicación llegó al servidor; las consultas no toman las lecturas marcadas «hora futura»; V39 arregla los estados que ya quedaron en el futuro. La ubicación se guarda tal como llegó (regla 4) | Corregido |
| 152 | El borrado automático de ubicaciones a los 90 días se iba a trabar para siempre (hacia marzo de 2027) con el primer relevo validado por el sistema | Alta | V32 (`relevo_validado_por_sistema`), `ServicioRetencion`, `RevisorDeReportes` | V39 deja pasar solo ese borrado (el relevo sigue VALIDADO y sin otro cambio); el aviso del registro dice qué candado lo frenó | Corregido |
| 153 | Doble turno de menos de 12 horas: el celular sigue enviando la ubicación, el mapa lo muestra y salta «salió de su puesto» hasta el fin del turno completo, aunque el agente ya se fue como estaba autorizado | Alta | `OperacionRepositorio.objetivo`, `ServicioCoberturas` (D121), `ReporteRepositorio` (en servicio), `ServicioAppUbicacion` | Propuesta en §5 | Pendiente |
| 154 | Doble turno (D74) autorizado con el turno ya empezado: la app del agente ya se detuvo y no vuelve a enviar su ubicación, no aparece en el mapa y salta «sin señal» sin que él pueda arreglarlo | Media | `AppRepositorio.turno`, `OperacionRepositorio.agentesEnTurno`, `ServicioTurno.kt` | Propuesta en §5 | Pendiente |
| 155 | Alerta «sin señal» contra agentes que retiraron su aceptación del aviso de ubicación (o con un aviso nuevo sin aceptar todavía): su app ya no envía la ubicación y la alerta es falsa | Media | `FueraDeZonaRepositorio.senales` | Solo entra quien tiene aceptado el aviso vigente, con la misma regla que usa el servidor para recibir ubicaciones | Corregido |
| 156 | La lista de quién puede quedarse en doble turno ofrece al titular que **no vino** el turno anterior; si se autoriza, el puesto queda «cubierto» sin nadie | Media | `OperacionRepositorio.salientes`, V31 (`solicitud_reglas`) | Exigir que su relevo esté validado. Decidir si el retén que pasó la noche puede quedarse | Pendiente (una parte la decide el usuario) |
| 157 | Ubicaciones extra de una emergencia: con el tope lleno no se guardaban (los reintentos lo llenaban con copias) y la app decía «el centro de control ya ve dónde estás» | Alta | `ServicioAppEmergencia`, `EmergenciaRepositorio`, `EnvioDeEmergencia.kt`, `EstadoApp.kt` | Un reintento de la misma ubicación no se guarda dos veces; si no se guardó, el servidor responde `UBICACION_NO_GUARDADA` y la app dice «Tu ubicación nueva no llegó: si te moviste, llama a la central» | Corregido |
| 158 | El texto del aviso de ubicación que ya aceptaron los agentes se podía reescribir desde la aplicación (es la evidencia para la Ley 29733) | Media | V3 (permisos de `cecom_app`) | V39 quita a la aplicación el permiso de escribir ese texto | Corregido (queda opcional un candado también para el dueño de la base) |
| 159 | La clave del dueño de la base de datos está dentro del contenedor de la aplicación: quien tome el control de la aplicación podría quitar los candados y reescribir la bitácora | Alta | `docker-compose.yml`, `application.yml` | Propuesta en §5 (un «migrador» aparte) | Pendiente |
| 160 | Un relevo «VALIDADO» por una persona no tiene candado en la base (distancia, permiso, motivo): hoy solo lo controla el servidor Java | Media | V27, V5 | Propuesta en §5 | Pendiente |
| 161 | Las fotos de ocurrencias aceptan una retención de solo 1 día | Baja | V23, Configuración | Decidir el mínimo (propuesta: 90 días, como D58) | Pendiente (decisión del usuario) |
| 162 | El turno de un relevo ya validado se puede pasar a otra persona, fecha o turno desde la base (hoy ningún código lo hace) | Baja | V11, V32 | Candado nuevo en la base | Pendiente |
| 163 | Los respaldos diarios guardaban las sesiones abiertas de la consola: con un respaldo se podía entrar como administrador sin clave | Media | `despliegue/respaldar.sh` | El respaldo ya no lleva las sesiones; tras restaurar, cada persona vuelve a ingresar | Corregido |
| 164 | «Mi clave» dejaba probar la clave actual sin límite y sin dejar rastro, y sin tope de peticiones a la vez | Media | `SesionController`, `ServicioIngreso` | 5 intentos fallidos bloquean la cuenta 15 minutos (igual que el ingreso) y quedan en el historial y la bitácora; tope de peticiones a la vez | Corregido |
| 165 | «Bloquear» o «Desbloquear» desde una pantalla desactualizada revivía a un usuario dado de baja | Baja | `ServicioUsuarios` | A un usuario de baja ya no se le puede bloquear ni desbloquear | Corregido |
| 166 | Dos administradores que se bloquean entre sí en el mismo instante podían dejar el sistema sin ningún administrador | Baja | `ServicioUsuarios`, `UsuarioRepositorio` | Esos cambios se hacen uno después del otro | Corregido |
| 167 | Modo Wi-Fi de pruebas: aceptaba una dirección de origen inventada y así se saltaba el tope de intentos por dirección | Baja | `herramientas/wifi/nginx.conf` | Se usa la dirección real | Corregido |
| 168 | Un respaldo fallido dejaba un archivo «.parcial» con datos personales que nunca se borraba | Baja | `despliegue/respaldar.sh` | Se borra al fallar y la limpieza diaria quita los que quedaron | Corregido |
| 169 | Subir **cualquier** rama a GitHub reemplaza la app de la rama `apk-pruebas`, y el instalador del servidor publica esa app para los agentes, aunque venga de una rama sin aprobar | Alta | `.github/workflows/doble-filtro.yml` (`entregar-app`), `despliegue/instalar-servidor.sh` | Decidir: publicar la app solo desde `main`, o que el instalador compruebe que la app es del mismo commit que instala | Corregido el 23/12 (D276): solo se publica desde `main` |
| 170 | El refresco automático de la consola borraba el «Motivo» que se estaba escribiendo al decidir solicitudes y coberturas | Media | `operacion.js`, `cobertura.js` | Lo escrito se conserva al refrescar | Corregido y probado en el navegador |
| 171 | La nota de «Atender» una emergencia se borraba mientras se escribía si llegaba otra emergencia | Media | `emergencia.js` | La nota y el cursor se conservan | Corregido y probado en el navegador |
| 172 | Un supervisor con varias zonas (D217) no veía «Pedir cambio de sede…» en sus zonas adicionales | Media | `operacion.js`, `SesionController` | El servidor entrega todas sus zonas y la consola las usa | Corregido |
| 173 | «Salir» llevaba a la pantalla de ingreso aunque el servidor no hubiera cerrado la sesión | Baja | `consola.js` | Si no se cerró, lo avisa y la sesión sigue | Corregido |
| 174 | Los botones no se bloqueaban mientras se enviaba (doble envío) y no se avisaba si fallaba la red | Baja | `comun.js`, `operacion.js`, `cobertura.js`, `emergencia.js`, `reportes.js` | Botón desactivado durante el envío y aviso «Sin conexión con el servidor…» | Corregido y probado en el navegador |
| 175 | Las fotos del muro se acumulaban en la memoria del navegador sin límite | Baja | `muro.js` | Se sueltan las que ya salieron del muro | Corregido |
| 176 | Un reporte de ronda guardado sin señal que sale después de reiniciar el celular cuenta para la ronda abierta al llegar (rompe D198) | Media | `ServicioReportes`, `ServicioAppReportes` | Sin edad medida, guardarlo como «llegó tarde» para que decida el operador | Pendiente |
| 177 | Si un reporte se reenvía con el mismo número, se vuelve a evaluar y la respuesta al agente no coincide con lo guardado | Media | `ServicioReportes`, `ReporteRepositorio` | Responder con lo ya guardado | Pendiente |
| 178 | Cambiar el horario de los turnos (D219) no cambia los turnos ya programados | Media | `ServicioHorarios` | Recalcular los turnos desde esa fecha, o impedir el cambio si ya hay turnos | Pendiente (decisión del usuario) |
| 179 | Una ronda cuya ventana pasa del fin del turno no da alarma, y su reporte responde «no estás en servicio» | Baja | `ServicioReportes` | Revisar también las rondas del turno anterior | Pendiente |
| 180 | Un error pasajero de la base se respondía como 409 y la app descartaba la emergencia | Baja | `ManejoDeErroresApp` | Responde 503 `SERVIDOR_OCUPADO` y la app reintenta | Corregido |
| 181 | El tareo no mostraba a quien está de baja si ese mes solo tuvo días libres, horas extras o correcciones (se perdían días pagados) | Media | `TareoRepositorio` | Ahora aparece | Corregido |
| 182 | El feriado se cuenta por la fecha en que empieza el turno: la noche de la víspera no cuenta como feriado trabajado aunque tenga más horas del feriado | Media | `ServicioTareo`, `ServicioProgramacion` | Definir la regla con Recursos Humanos | Pendiente (decisión del usuario) |
| 183 | Quitar o mover un feriado deja vigentes los «feriado libre» ya programados en esa fecha | Baja | `ServicioPersonal` | Rechazar el cambio o quitarlos en el mismo paso | Pendiente (decisión del usuario) |
| 184 | Programación: dos cambios al mismo tiempo pueden dar dos turnos el mismo día o pasar el tope de la sede | Baja | `ServicioProgramacion` | Tomar el candado por persona y por plaza antes de leer | Pendiente |
| 185 | Importación: un carnet de extranjería escrito como número en el Excel pierde el cero inicial y entra mal sin error | Baja | `ServicioImportacion`, `LectorExcel` | Marcar error y poner la columna como texto en la plantilla | Pendiente |
| 186 | Una emergencia que no se pudo enviar en 30 minutos se mostraba como **«Recibida»** aunque nunca llegó | **Crítica** | `EnvioDeEmergencia.kt`, `EstadoApp.kt` | La app dice «Recibida» solo si el servidor confirmó esa emergencia. Si venció o fue rechazada, la pantalla y una notificación dicen «Tu emergencia NO salió: llama a la central». Los 30 minutos se miden con el reloj interno del celular | Corregido (app 0.6.10) |
| 187 | Sin el servicio de turno (fuera de turno o con la app cerrada), la emergencia guardada no se reintentaba en el fondo y vencía sin aviso | Alta | `TrabajoRefresco.kt`, `EnviosGuardados.kt` | Al guardarla se programa un envío para cuando haya red, que se repite mientras siga pendiente | Corregido (app 0.6.10) |
| 188 | El tope por dirección de red (429) borraba la emergencia | Media | `EmergenciaReglas.kt`; `FiltroAgenteApp.java` | La app ya no la borra y sigue intentando. En el servidor queda pendiente revisar ese tope después de reconocer al celular | En parte |
| 189 | Sin «Alarmas y recordatorios» ni «Batería sin restricciones», la alarma de ronda puede no sonar en segundo plano, y «Probar la alarma» da un falso «bien» | Media | `Alarmas.kt`, `ServicioAlarma.kt` | Aviso fijo en el inicio y prueba real con la pantalla bloqueada | Pendiente |
| 190 | La app retenía candados mientras hablaba con el servidor: la pantalla se podía congelar y perder lo que se estaba guardando | Media | `EnvioDeEmergencia.kt`, `EnvioDeReportes.kt`, `EnvioDeOcurrencias.kt`, `EstadoApp.kt` | Corregido en la emergencia; reportes y ocurrencias, pendientes | En parte |
| 191 | Fuera del turno, los reportes guardados sin señal quedan trabados por ubicaciones viejas en la cola y se descartan a las 24 horas | Media | `EnvioDeReportes.kt`, `ServicioTurno.kt` | Enviar o limpiar la cola fuera del turno antes de los reportes | Pendiente |
| 192 | Sin señal al terminar el turno, el GPS sigue tomando ubicaciones hasta 60 minutos | Baja | `ServicioTurno.kt` | Dejar de tomar ubicaciones al pasar el fin del turno y solo vaciar la cola | Pendiente |
| 193 | Una segunda pulsación de EMERGENCIA sin señal reemplazaba a la primera (se perdían su hora y su ubicación) | Baja | `EnvioDeEmergencia.kt` | Se junta con la primera: su hora, los dos textos y la ubicación más reciente | Corregido (app 0.6.10) |

**Cuentas:** 1 crítica, 7 altas, 19 medias y 16 bajas. Corregidas 22 (la crítica, 4 altas, 8 medias y 9 bajas), en parte 2 (188 y 190) y pendientes 19 (3 altas, 9 medias y 7 bajas).

## 4. Qué se corrigió

- **Emergencia en la app (0.6.10):** 186, 187, 188 (la app), 190 (la emergencia) y 193. Lo más importante de esta revisión. Además, 157 y 180 del lado del servidor. Decisión D259; el manual de uso (§7.13) ya lo explica.
- **Ubicación y alertas:** 151 (hora adelantada), 155 («sin señal» solo para quien aceptó el aviso). D253 y D261.
- **Base de datos (V39):** 152 (el borrado a los 90 días ya no se traba) y 158 (el texto del aviso ya no se puede cambiar desde la aplicación). D254 y D255.
- **Seguridad:** 163 y 168 (respaldos), 164 («Mi clave»), 165 y 166 (usuarios y administradores), 167 (modo Wi-Fi). D256, D257 y D258.
- **Consola:** 170 a 175 (lo escrito no se borra, botones sin doble envío, aviso sin red, «Salir», supervisor con varias zonas, memoria del muro). D260.
- **Tareo:** 181 (quien está de baja ya no desaparece del mes). D262.

Cada corrección lleva su prueba automática para que no vuelva a pasar (§8).

## 5. Qué queda pendiente

### Necesitan una decisión del usuario

| # | Pregunta |
|---|---|
| 169 | ¿La app de pruebas que se publica para los agentes debe salir **solo de `main`** (recomendado)? Hoy cualquier rama la reemplaza. |
| 182 | ¿Cómo se cuenta el feriado del turno de noche? (Ejemplo: la noche del 24 al 25 de diciembre tiene 7 horas del día 25.) Conviene preguntarlo a Recursos Humanos. |
| 183 | Si se quita o se mueve un feriado ya programado, ¿se rechaza el cambio o se quitan también sus «feriado libre»? |
| 178 | Si se cambia el horario de los turnos, ¿se recalculan los turnos ya programados o se impide el cambio? |
| 161 | ¿Cuántos días mínimo se guardan las fotos de ocurrencias? (Propuesta: 90, como D58.) |
| 156 | ¿El retén que pasó la noche en una sede puede quedarse en doble turno allí? |

### Cambios grandes que conviene hacer aparte (propuesta)

- **153 y 154 (doble turno):** usar en todos lados la misma ventana del doble turno: desde el inicio del turno hasta el inicio más las horas autorizadas. Eso incluye el puesto que se vigila, «en servicio», el mapa y el fin de turno que se le dice al celular. Así el celular empieza a enviar aunque el doble turno se autorice tarde y deja de enviar cuando terminan las horas. Solo cambia el servidor. Toca relevos, alertas, mapa, coberturas y tareo a la vez: va en su propia rama y con sus pruebas.
- **159 (clave del dueño de la base):** que las actualizaciones de la base (migraciones) las haga un servicio aparte de un solo uso, que sea el único que conoce esa clave. La aplicación quedaría solo con su usuario limitado. Además, guardar fuera del servidor, cada día, la huella de la bitácora. Cambia la instalación del servidor: hay que probarlo primero en un servidor de prueba.
- **160 y 162 (candados de la base):** que la base también exija, para un relevo validado por una persona, el permiso, la lectura del titular, la distancia y el motivo. Y que no deje cambiar el turno de un relevo ya validado.
- **176 y 177 (reportes de ronda):** un reporte sin hora comprobable no cuenta para la ronda abierta, sino que queda como «llegó tarde». Un reenvío responde con lo ya guardado.
- **179:** revisar también las rondas del turno anterior.
- **184:** tomar el candado por persona y por plaza antes de leer la programación.
- **185:** marcar error si el número del documento llega como número y poner esa columna como texto en la plantilla.
- **188 (servidor):** revisar el tope por dirección de red después de reconocer al celular registrado.
- **189:** aviso fijo en el inicio de la app cuando falten los permisos de alarma, y una prueba real con la pantalla bloqueada.
- **190 (resto) y 191:** el mismo arreglo de la emergencia para reportes y ocurrencias. Además, fuera del turno, enviar o limpiar la cola de ubicaciones antes de los reportes.
- **192:** dejar de tomar ubicaciones al pasar el fin del turno.
- Menor, sin número: `GET /api/v1/bitacora/integridad` recalcula toda la bitácora en cada llamada y no tiene tope de llamadas a la vez.

## 6. Qué debe revisar una persona técnica externa

1. **La migración V39** sobre una copia de la base de producción, antes de instalarla. Comprobar que el borrado de los 90 días funciona y que los relevos siguen VALIDADO.
2. **La app 0.6.11 (§10) en celulares reales** de varias marcas y versiones de Android (sobre todo Xiaomi). Probar una emergencia sin señal, con la app cerrada, el aviso «NO salió» a los 30 minutos y el envío cuando vuelve la señal.
3. **El cambio de instalación del hallazgo 159** (migrador aparte) y la protección de los respaldos: cifrado y copia fuera del servidor.
4. **La entrega de la app** (hallazgo 169): quién puede publicar una app que llega a los agentes.
5. **Lo legal** (Ley 29733 y su reglamento):
   - la evidencia del consentimiento (158);
   - el borrado a los 90 días (152);
   - que no se siga la ubicación fuera del turno (153 y 192).
6. Una **auditoría independiente** del conjunto, antes de ampliar el uso.

## 7. ¿Está listo para datos reales?

El sistema ya trabaja con datos reales desde el 13/12 (decisión del usuario).

- **La versión que hoy está en el servidor y en los celulares (app 0.6.9) NO está lista para confiar en ella en una emergencia con poca señal.** Tiene el hallazgo crítico 186: puede decir «Recibida» a una emergencia que nunca llegó.
- La corrección está en esta rama, pero solo protege a los agentes cuando se cumplan los cuatro pasos:
  1. pasan los 9 filtros de GitHub;
  2. el usuario la prueba en un celular;
  3. con su visto bueno, pasa a `main` y se instala en el servidor;
  4. cada agente instala la app 0.6.11 (§10).
- **Mientras tanto, se recomienda indicar a los agentes:** ante una emergencia, si no reciben una llamada o no ven «Atendida» en pocos minutos, que llamen a la central.
- Quedan además 3 hallazgos altos pendientes: 153, 159 y 169.

## 8. Pruebas

**Pruebas automáticas nuevas** (corren en GitHub; las anteriores siguen todas):

- Base de datos (`db/pruebas/probar_bd.py`):
  - el borrado a los 90 días con un relevo validado por el sistema;
  - el candado del relevo sigue funcionando;
  - la aplicación ya no puede cambiar el texto del aviso.
- Servidor (pruebas de integración):
  - `AppUbicacionIT`: hora adelantada (151) y «sin señal» sin aviso aceptado (155);
  - `AppOcurrenciasYEmergenciaIT`: reintento y tope de ubicaciones de la emergencia (157);
  - `IngresoYUsuariosIT`: «Mi clave» con límite (164) y usuario de baja (165);
  - `RelevosIT`: supervisor con varias zonas (172);
  - `TareoIT`: quien está de baja con solo vacaciones (181);
  - `CodigosDeLaAppTest`: el código nuevo existe igual en el servidor y en la app.
- App (`OcurrenciaYEmergenciaTest`): vigencia con el reloj interno, reintento ante 429 y emergencia vencida.

**Probado a mano en el navegador integrado (datos ficticios):**

- los 8 archivos de la consola que cambiaron se leen sin errores de escritura;
- el «Motivo» y la nota de la emergencia sobreviven al refresco, con el cursor en su lugar;
- un doble clic envía una sola vez;
- sin red aparece el aviso.

**Resultado de los 9 filtros en GitHub** (rama `revision-integral`, corrida a mano para que no reemplace la app de los agentes):

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL real) | 586 de 586 comprobaciones bien, con V39 y las 10 nuevas |
| Java | 109 pruebas de unidad y 114 de integración, sin fallas; análisis sin hallazgos. La primera corrida pidió solo ajustar el formato de 4 archivos (comentarios), y se ajustó |
| App Android | 98 pruebas de la app sin fallas; el análisis (lint) pasó; la app 0.6.10 compila y se firma |
| Servidor | El instalador de Linux terminó bien, con HTTPS; el respaldo nuevo (sin sesiones) se restauró y se comprobó (39 migraciones) |
| Seguridad, instalación con Docker, instalador de Windows, prototipo | Bien |
| Entrega de la app (`apk-pruebas`) | No corrió, a propósito: la app de los agentes no cambia hasta que la rama pase a `main` |

**Corrida final** (commit b65e50b, con el formato ya ajustado): **los 9 filtros en verde**.

**No se probó:**

- en un celular real;
- en el servidor real;
- con los datos reales.

## 9. Para instalarlo (solo con el visto bueno del usuario)

- Se instala con el comando de siempre desde `main`.
- La base pasa sola a V39. Esa actualización también arregla, una sola vez, los estados de agentes que hubieran quedado con hora futura.
- La página de descarga entrega la app 0.6.11 (§10).
- **Sobre los respaldos (163):** los 7 respaldos que ya existen todavía llevan las sesiones de la consola. Se van borrando solos en 7 días. Se recomienda que, después de instalar, todos cierren sesión y vuelvan a ingresar, para que esas sesiones guardadas ya no sirvan.

## 10. Adenda del 2026-12-19: hallazgo 194

| # | Qué pasaba | Gravedad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 194 | Si la emergencia no podía salir y el agente seguía **sin señal** con la app cerrada, a los 30 minutos **no llegaba ningún aviso**: el «NO salió» esperaba a que volviera internet. Con la app abierta y el celular en el bolsillo, solo cambiaba la pantalla, sin sonido | Alta | `EnvioDeEmergencia.kt`, `EnviosGuardados.kt`, `TrabajoRefresco.kt`, `EstadoApp.kt` | Una alarma del celular, que no necesita internet, avisa a los 30 minutos (`VigiaEmergencia.kt`). Se vuelve a poner al encender el celular y se revisa al abrir la app | Corregido (app 0.6.11) |

**Cómo se encontró:** leyendo el código de la 0.6.10 antes de dársela al usuario para probarla. El hallazgo 187 corrigió el envío con la app cerrada, pero su aviso seguía dependiendo de un trabajo que Android solo corre con internet.

**Decisión:** D263. El manual de uso (§7.13) ya lo explica, con sus límites.

**Pruebas automáticas nuevas (app):**

- `EmergenciaVencidaTest`: sin red ni servidor, la emergencia vence, se quita y se avisa una sola vez; mientras se intenta no se avisa; la segunda pulsación no atrasa el aviso de la primera.
- `OcurrenciaYEmergenciaTest`: la alarma suena siempre cuando la emergencia ya venció.
- `ManifiestoTest`: la alarma está declarada, solo la despierta la propia app, y se pone al guardar la emergencia, al encender el celular y al volver a la app.

**Lo que esas pruebas no pueden comprobar:** que Android haga sonar la alarma a su hora en un celular de verdad. Eso se prueba a mano: modo avión, enviar una emergencia de prueba, cerrar la app y esperar 31 minutos.

**Resultado en GitHub** (commit 385fb13, corrida a mano): los 8 filtros en verde.

- App: 104 pruebas sin fallas (las 98 de antes y 6 nuevas); compila y se firma con la misma llave de pruebas. El análisis no tiene avisos en los archivos cambiados; su único aviso nuevo es ajeno a esta corrección (hay una versión más reciente de una librería).
- Java: 109 pruebas de unidad y 114 de integración, sin fallas. Base de datos: 586 de 586.
- La entrega de la app (`apk-pruebas`) no corrió, a propósito: la app de los agentes no cambia hasta que la rama pase a `main`.

**No se probó en un celular real.**

**Observación menor, sin corregir:** si el agente vuelve a pulsar EMERGENCIA cuando a la primera le queda poco (por ejemplo, en el minuto 29), las dos vencen juntas en el minuto 30. Con esta corrección el agente recibe el aviso y puede volver a pulsar o llamar.

## 11. Adenda del 2026-12-19: doble filtro antes de instalar

Pedido del usuario: «si instala todo corre las pruebas detecta errores y corrige pasa doble filtro de pruebas». Se revisó todo lo que entra a `main` con la rama `llegada-una-hora-antes` (D253 a D265, migraciones V39 y V40, app 0.6.12).

### Errores encontrados y corregidos

| # | Hallazgo | Gravedad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 197 | La base no podía actualizarse a V40: una condición sin paréntesis. El servidor no habría arrancado | Crítica | `V40__llegada_una_hora_antes.sql` | Paréntesis; la encontró el filtro de la base de datos antes de salir de GitHub | Corregido |
| 198 | Quien marcaba su llegada temprano y apagaba el celular o se iba no tenía alerta «sin señal» hasta que empezara su turno, y quien salía ya estaba libre | Media | `ServicioFueraDeZona.revisarSinUbicacion` | Desde que marca se le vigila como a cualquiera en servicio | Corregido |
| 199 | El celular de quien ya se había ido relevado enviaba una ubicación más (la hora de decidir se tomaba antes de guardar) | Baja | `ServicioAppUbicacion` | Se decide con la hora de después de guardar | Corregido |
| 200 | Marcando temprano, quien se acercaba a la sede y volvía a tocar antes de medio minuto seguía «fuera»: Android entregaba la ubicación que ya tenía. Lo encontró la prueba en el celular virtual | Baja | `UbicacionDeLlegada` (app) | Si la ubicación es de antes de tocar, la app espera hasta 8 segundos una nueva. La prueba ahora exige que el primer intento funcione | Corregido |

### Los 12 puntos

| Punto | Resultado | Con qué se comprobó |
|---|---|---|
| 1. Permisos en el servidor | OK | Ninguna ruta nueva ni cambiada; cada una pide su permiso o el registro del celular |
| 2. Autenticación | OK | `IngresoYUsuariosIT` (17 pruebas): bloqueo por intentos, sesión y cambio de clave |
| 3. Inyección y XSS | OK | Consultas siempre con parámetros; la consola no inserta texto como HTML |
| 4. Geocerca | OK | La decide el servidor; ninguna ubicación se mueve ni se corrige |
| 5. Bitácora | OK | `salida_por_relevo` es solo de agregar; la salida queda anotada como `AGENTE_RELEVADO` |
| 6. Excepciones | OK | Sin cambios: solo con motivo escrito de un operador |
| 7. Secretos | OK | Detector de claves (gitleaks) en todo el historial: sin hallazgos |
| 8. Datos personales | OK en el código, **falta el abogado** | Antes de los 10 minutos previos al turno, la ubicación se usa solo si el agente toca el botón; desde que marca, se le sigue como a cualquiera en servicio, y a quien ya se fue relevado se le deja de seguir. El aviso que aceptan los agentes dice «solo durante su turno asignado» |
| 9. Transporte y respaldo | OK | Filtro del servidor: HTTPS, respaldo hecho y restaurado |
| 10. Casos límite | OK | `LlegadaTempranaIT` (6 pruebas): dos que salen y uno que llega, sin señal, quien se va antes de que llegue su relevo, quien hace doble turno |
| 11. Dependencias | OK, con dos pendientes de antes | Ninguna nueva. Servidor: el escáner (OSV) no encontró nada, pero solo alcanza a revisar 1 de sus 15 (hallazgo 138). App: siguen los 10 avisos en herramientas de compilación, 1 crítico y 4 altos, que no viajan en el celular (hallazgo 130) |
| 12. Exportaciones | OK | El tareo usa la llegada que liberó a cada uno; no agrega datos personales |

**Observación, sin cambiar a propósito:** si quien marcó temprano se va y sigue fuera cuando cambia el turno, salta otra alerta en el turno nuevo. Las alertas empiezan de cero en cada turno para que las vea quien entra a la central; a quien hace doble turno ya le pasaba igual.

Esta revisión la hizo Claude y **no reemplaza una auditoría independiente**. Una persona técnica externa debería revisar, sobre todo, la emergencia de la app, los permisos de la consola y el servidor en Google Cloud.

### Resultado de las pruebas

Los 9 filtros en verde en f4c6eb5:

| Filtro | Resultado |
|---|---|
| Base de datos | 610 de 610 |
| Java | 115 pruebas de unidad y 122 de integración, sin fallas; análisis (SpotBugs) 0 |
| App Android | 106 pruebas sin fallas, análisis y firma con la misma llave de pruebas |
| Celular virtual (nuevo, D266) | 23 comprobaciones: de activar con la app 0.6.9 a irse ya relevado, sin alertas ni cierres |
| Seguridad | Sin claves expuestas; dependencias como dice el punto 11 |
| Servidor, instalación, instalador de Windows y prototipo | Sin fallas; respaldo hecho y restaurado |

Dos corridas anteriores salieron en rojo por causas externas (el almacén público de Maven rechazó por un momento a las máquinas de GitHub); al repetirlas pasaron.

**Sin probar en un celular real:** la batería, el GPS bajo techo y los ajustes de cada marca solo se comprueban en campo.

## 12. Adenda del 2026-12-21: segunda pasada antes de instalar

Antes de instalar se volvió a leer, línea por línea, lo que cambiaba en la app 0.6.12 (ya estaba en `main`, pero todavía no en el servidor ni en los celulares). Salieron cinco fallas en la emergencia de la app y una en la consola. Por eso no se instaló el 19/12. Se corrigieron en la app **0.6.13** y en la consola (D267); el servidor y la base no cambian.

### Errores encontrados

| # | Hallazgo | Gravedad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 201 | Sin señal, la segunda pulsación de EMERGENCIA conservaba el número de la primera. Si la primera ya había llegado (se perdió la respuesta) y el centro de control ya la había atendido, la segunda entraba como un reintento repetido y **no sonaba** | Alta | `EnvioDeEmergencia.guardar` (app) | Cada pulsación tiene su número; la nueva lleva el texto, la hora y la ubicación de la que no salió | Corregido |
| 202 | Consola: mientras un puesto se guardaba, los botones de los demás no respondían; y una respuesta atrasada del tablero podía tapar a la más nueva | Baja | `operacion.js`, `cobertura.js` | Un candado por botón; la respuesta atrasada se descarta | Corregido |
| 203 | La pantalla decía «Tu ubicación se envió» de una ubicación que el celular encontró después y que todavía no había salido | Media | `EstadoApp.enviarEmergencia` (app) | Se muestra la ubicación con la que de verdad salió; la nueva se envía después y solo entonces se dice | Corregido |
| 204 | Con la pantalla de la emergencia abierta, el celular podía sonar «Tu emergencia llegó» (cuando el envío de fondo llegaba primero) | Media | `EnvioDeEmergencia`, `EnviosGuardados` (app) | El envío de fondo no avisa mientras la app muestra esa emergencia | Corregido |
| 205 | Después de reiniciar el celular o del refresco de cada hora, lo guardado sin señal se intentaba una sola vez | Media | `TrabajoRefresco` (app) | Si queda algo guardado, se programa el reintento para cuando haya red | Corregido |
| 206 | La pantalla de una emergencia nueva decía «Atendida» si el centro de control había atendido otra menos de dos minutos antes, aunque la nueva no hubiera salido. Salió al escribir la prueba del celular virtual | Media | `PantallaEmergenciaEnviada` (app) | «Atendida» solo si esta emergencia ya llegó y la atención no es una que el celular ya conocía (`EmergenciaReglas.atendida`) | Corregido |
| 207 | Mientras una emergencia está sin atender, lo que el agente escribe al pulsar otra vez queda guardado, pero la consola no lo muestra (regla D154, de antes de esta revisión) | Media | `ServicioEmergencias.recibir` y el panel de emergencias | Por decidir con el usuario: mostrarlo en la barra roja de la emergencia | **Pendiente** |

### Pruebas nuevas

- **Reglas de la emergencia** (`OcurrenciaYEmergenciaTest`): cuándo una ubicación reemplaza a otra, cómo se juntan los textos de dos pulsaciones y cuándo una emergencia cuenta como atendida.
- **Envío de la emergencia contra un servidor de mentira** (`EnvioDeEmergenciaTest`, 6 pruebas): la segunda pulsación llega con su propio número; la respuesta tardía de la primera no toca a la segunda; la ubicación que llegó tarde no cuenta como enviada; el envío de fondo avisa solo si la pantalla no lo muestra.
- **Servidor** (`AppOcurrenciasYEmergenciaIT`): atendida la primera, otra pulsación abre una alarma nueva con su texto, y sigue valiendo el tope de 5 en 10 minutos.
- **Celular virtual** (`herramientas/celular_virtual.py`): EMERGENCIA con señal (llega con el texto y la ubicación, la pantalla dice «Recibida» y después «Atendida», y el celular no suena) y sin señal pulsada dos veces (no llega nada mientras tanto; al volver la señal llega una sola alarma con los dos textos).
- **Consola:** los cambios de `operacion.js` y `cobertura.js` se probaron en un navegador real con un servidor simulado: 13 comprobaciones (dos puestos a la vez, doble clic, respuestas en desorden, falla de red, formulario abierto mientras se guarda). El proyecto todavía no tiene pruebas automáticas de la consola: queda como pendiente.

Esta revisión la hizo Claude y **no reemplaza una auditoría independiente**. Una persona técnica externa debería revisar, sobre todo, la emergencia de la app, los permisos de la consola y el servidor en Google Cloud.
