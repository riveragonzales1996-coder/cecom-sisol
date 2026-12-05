# DECISIONES — Centro de Control CECOM SISOL (Fase 1)

Formato: fecha · decisión · quién · estado. «Por defecto» = tomada por Claude con la autorización del usuario del 2026-12-03 («aprueba y corrige lo que creas conveniente»); puede cambiarse.

## Tomadas por el usuario (prompt maestro)
- Uso real con personas reales. Backend Java Spring Boot + PostgreSQL + Flyway; la consola la sirve el mismo backend.
- Fuera de alcance Fase 1: app Android, n8n, telefonía/IVR, cámaras, SMS, SUCAMEC.
- «Con arma / Sin arma» solo informativo.
- Telefonía: solo enlaces `tel:`.
- Roles en servidor; matriz configurable.
- Mapas: Esri; NO Google.
- **Conflicto resuelto:** la skill `cecom-reglas-proyecto` dice que el SUPERVISOR edita geocercas y firma actas; el prompt dice solo lectura. **Manda el prompt: SUPERVISOR solo lectura.**

## Tomadas por defecto (2026-12-03)
| # | Decisión | Motivo |
|---|---|---|
| D1 | No hay «olvidé mi clave» por enlace. El ADMIN genera una **clave temporal de un solo uso que vence en 60 min**; cambio obligatorio al entrar. | No hay correo en Fase 1; cumple el punto 4 de seguridad. |
| D2 | Mapas: una cuenta **ArcGIS Location Platform** a nombre de SISOL. Las 4 vistas (Satelital, Satélite + calles, Calles, Oscuro) salen de Esri. La clave vive solo en el servidor, que hace de intermediario de los mosaicos. | Saca la clave del navegador (punto 6). **Suposición a confirmar al abrir la cuenta:** que los términos de Esri permitan el intermediario sin almacenar mosaicos. Alternativa: clave restringida por dominio y solo con permiso de mapas base. |
| D3 | Se eliminan Google y CARTO. | Licencia. |
| D4 | OPERADOR: valida relevos, excepciones, contingencias, horas extras, escribe bitácora, exporta (sin usuarios). Configurable. | Prompt, pendiente de confirmar. |
| D5 | SUPERVISOR: solo lectura de su zona; no escribe en bitácora ni firma actas. Configurable. | Prompt (por defecto NO). |
| D6 | Sexto indicador: **«Agentes sin señal GPS»**. | Propuesta del prompt. |
| D7 | Hash de contraseñas: **Argon2id** (parámetros OWASP: 19 MiB, 2 iteraciones, paralelismo 1). | Recomendación actual. |
| D8 | Sesiones guardadas en la base (Spring Session JDBC); cookie `__Host-CECOM`, HttpOnly, Secure, SameSite=Strict; inactividad 15 min (consola), 12 h (televisor, renovándose). | Bloquear a un usuario corta su sesión al instante. |
| D9 | Bloqueo tras 5 intentos fallidos por 15 min; además límite de frecuencia por IP. | Prompt. |
| D10 | Excel se genera en el servidor con Apache POI (no en el navegador). | Permisos y anti-fórmulas en un solo lugar. |
| D11 | Importación: solo `.xlsx`, máx. 2 MB y 500 filas, con vista previa. | Punto 17. |
| D12 | CORS cerrado: la consola y la API están en el mismo dominio. | Punto 9. |
| D13 | Concepto **fecha operativa**: el turno nocturno «del día D» va de D 19:00 a D+1 07:00. | Turnos que cruzan la medianoche. |
| D14 | Ventana de relevo en minutos enteros desde el inicio del turno (truncando segundos): F1 −10…+10, F2 +11…+20, F3 ≥ +21. Antes de −10 = «fuera de ventana». | Define los bordes exactos. |
| D15 | Geocerca: dentro si distancia ≤ radio (el borde exacto cuenta como dentro). | Define el borde. |
| D16 | Pulso: alarma si a la hora de la ronda + 10:00 min no hay pulso aceptado (a los 10 min exactos ya es alarma). | Define el borde. |
| D17 | Tiempos de respuesta propuestos (prueba de carga): lecturas p95 < 300 ms; pantallas p95 < 500 ms; televisor refleja un cambio en < 5 s; 0 errores en el pico de relevo. | Propuesta, **por confirmar**. |
| D18 | Retén: solo de la misma zona; si no hay, se avisa y se ofrece doble turno. | Prompt («misma zona»). |
| D19 | Interfaz en HTML + JavaScript simple (sin framework), Tailwind compilado, Leaflet/fuentes/íconos dentro del proyecto. | Menos piezas que mantener. |
| D20 | **Relevo por puesto (agente)**, no por sede. Sede «cubierta» = todos sus puestos del turno validados o cubiertos; si falta uno, «parcial». Fase 3 = algún puesto sin relevo a los +21 min. | Una sede tiene 1 a 4 agentes por turno. **Suposición: confirmar.** |
| D21 | Pulso válido desde la hora de la ronda hasta antes de +10 min; uno tardío se rechaza (queda registrado) y la alarma no se apaga. | **Suposición: confirmar** si se acepta adelantado (p. ej. −5 min). |
| D22 | Si no se indica perfil, el sistema arranca en **producción**; y se niega a arrancar si en producción el simulador está activo o hay perfiles mezclados. | Un olvido no debe dejar el sistema inseguro. |
| D23 | **Spring Boot 4.1** (no 3.5, que ya no recibe parches gratuitos desde jun-2026; 4.0 los pierde en dic-2026). | Punto 21 (dependencias vulnerables). |
| D24 | Retención: las lecturas de ubicación se borran a los 90 días; los pulsos, relevos y excepciones se conservan, pero pierden el enlace a la lectura borrada (queda la distancia). | Ley 29733 + trazabilidad. |
| D25 | Los usuarios de base de datos se crean una sola vez con `db/init/00_roles.sql`; cada migración nueva debe conceder permisos explícitos (no hay permisos «por defecto»). | Privilegio mínimo. |
| D26 | Cabeceras del proxy: `forward-headers-strategy: native` (solo se cree a proxies internos). Al desplegar se declaran las IP del balanceador en `server.tomcat.remoteip.internal-proxies`. | Doble filtro H2: evita falsear la IP y saltarse el límite por IP. |
| D27 | El límite de sesiones y el cierre de sesiones de un usuario bloqueado usan el registro de sesiones **de la base** (Spring Session), no uno en memoria. | Doble filtro H7; habilita D8. |
| D28 | El formato oficial (Google Java Format) **bloquea** en GitHub. Fue aviso solo hasta aplicar el primer formateo (2026-12-03, verificado: mismo código, solo presentación). | Doble filtro H8. |
| D29 | Los datos de prueba son una migración repetible (`R__sedes_demo.sql`), nunca versionada. | Doble filtro H10. |
| D30 | Ante reloj del celular desfasado, el sistema falla del lado seguro (falsa alarma, nunca falsa aceptación). En F2 la app enviará su «hora de envío» para calcular la edad real de cada lectura. | Doble filtro H9. **Por confirmar.** |
| D31 | Un relevo validado o cubierto no vuelve a «pendiente». Si hubo un error, se corrige con un registro nuevo (como la bitácora). | Revisión 3 (R8). **Por confirmar.** |
| D32 | Java 21 (soporte largo) fijo; no se salta de versión mayor automáticamente. | Revisión 3 (R11). |
| D33 | **Control de tareo:** cada doble turno genera una fila de horas extras a nombre del agente saliente que cubre (1 a 12 h). Si el registro se anula en la bitácora, la fila queda «anulada» y no suma para planilla. Requiere un permiso nuevo «Ver control de tareo» y exportación propia. | Pedido del usuario (2026-12-04). |
| D34 | El mockup aprobado define las pantallas de la consola: Sedes y relevos, Mapa, Pulso nocturno, Bitácora, Control de tareo, Parte diario, Modo televisor; y en Administración: Usuarios, Configuración, Permisos, Importar y exportar. | Pedido del usuario (2026-12-04). Reemplaza el límite de «4 pestañas». |
| D35 | **El doble turno lo autoriza el supervisor de la zona** (o el ADMIN): el operador lo solicita con las horas, el supervisor autoriza o rechaza, y recién entonces el puesto queda cubierto y las horas pasan al tareo. Solicitud, autorización y rechazo quedan en bitácora. **Reemplaza D5** (el supervisor ya no es solo lectura). | Pedido del usuario (2026-12-04). |
| D36 | **Cambio de sede en apoyo:** si un agente no llega, la base puede enviar a un agente ya validado de otra sede. Por defecto: de la misma zona y de una sede que quede con al menos un agente. Su llegada la confirma el servidor con la ubicación real de su app (nunca se mueve la ubicación). | Pedido del usuario. Límite de zona **por confirmar**. |
| D37 | **Personal:** el ADMIN agrega agentes y los da de baja (no se borran; conservan historial). | Pedido del usuario. |
| D38 | **Programación semanal:** la base ve la de todo el personal y asigna turno y lugar de trabajo por día; el agente la ve en su app. Supervisor: solo la de su zona, sin editar. | Pedido del usuario. |
| D39 | El ADMIN cambia el rol y la zona de cualquier usuario (por ejemplo, nombrar supervisores) y edita las responsabilidades de cada rol en la matriz. No puede cambiar su propio rol. | Pedido del usuario. |
| D40 | **App Android del agente** (mockup aprobado como base de diseño): ingreso, consentimiento, reportar llegada, pulso nocturno, novedad, emergencia y «Mi semana». | Pedido del usuario. |
| D41 | **Cambio de sede:** lo solicita el supervisor (o el operador) con un motivo breve y **lo autoriza el ADMIN**. Recién autorizado, el agente sale de su sede; su llegada la confirma el servidor. Si puede venir de otra zona es un parámetro editable de Configuración (por defecto, no). **Precisa D36.** | Pedido del usuario (2026-12-04). |
| D42 | **Tareo de cambios de sede:** cada cambio registra día, hora de registro, agente, sede de salida y de destino, turno, motivo, quién solicitó, quién autorizó, hora y distancia de llegada, y estado. Tiene su propia exportación. | Pedido del usuario. |
| D43 | **Programación:** cada día de un agente es diurno, nocturno, descanso o cambio de sede. El cambio de sede programado pide motivo y queda «por autorizar» si no lo registra el ADMIN. | Pedido del usuario. |
| D44 | **Descanseros:** personal sin sede fija que cubre los descansos en todas las sedes (10 al inicio). Se programan por día: lista de puestos libres y descansero asignado; un descansero no puede tener dos puestos el mismo día ni trabajar en su día libre. | Pedido del usuario. **Por confirmar:** con 140 agentes descansan unos 20 por día y 10 descanseros no alcanzan. |
| D45 | Solo el ADMIN crea y edita usuarios (nombre, rol, zona) y personal (datos, tipo, sede, turno). Toda edición queda en bitácora. | Pedido del usuario. |
| D46 | **App:** el agente ve sus días trabajados y sus horas (normales y extras) de la semana. | Pedido del usuario. |
| D47 | **Geocercas movibles:** el ADMIN puede mover el centro de una geocerca (arrastrando el pin o con pasos de 5 m) y cambiar su radio. Exige motivo, guarda antes y después en el historial y permite restaurar la posición original. Los agentes nunca se mueven: el servidor recalcula quién queda dentro. | Pedido del usuario (2026-12-04). |
| D48 | `herramientas/verificar_geocercas.html`: archivo para abrir en la PC con el mapa satelital de Esri, para corregir las coordenadas de las 32 sedes y devolver la lista. Es una herramienta de verificación, no parte del sistema. El sistema real usará la cuenta de Esri de SISOL (D2). | El prototipo no puede cargar mapas externos. |
| D49 | **Tareo de asistencia:** por persona (apellidos y nombres) y por día: hora de ingreso validada, descanso, falta, permiso, descanso médico, vacaciones, feriado y doble turno, con totales. La falta sale sola si había turno y no hubo ingreso; corregirla requiere el permiso «Corregir la asistencia» y queda en bitácora. | Pedido del usuario (2026-12-04). |
| D50 | **Programación:** cada día puede ser diurno, nocturno, descanso, cambio de sede, permiso, descanso médico, vacaciones o feriado. Todo día sin trabajo deja el puesto libre para un descansero. | Pedido del usuario. Significado de «feriado» **por confirmar**. |
| D51 | **Relevo de equipos en la app:** tras marcar ingreso, el agente marca lo que recibe: celular, linterna, radio, cuaderno de ocurrencias y Garret; responde si recibe arma y, si es sí, munición, correa y funda. Lo no marcado se avisa a la base como faltante. El arma es un dato informativo: la verificación SUCAMEC sigue fuera de alcance. | Pedido del usuario. |
| D52 | **Feriados:** solo algunos agentes trabajan. En la programación cada uno queda como «feriado libre» o «feriado trabajado»; el trabajado **se paga doble** y el tareo lo cuenta aparte. **Precisa D50.** | Respuesta del usuario (2026-12-04). |
| D53 | **Tareo mensual:** una columna por cada día del mes; apellidos y nombres completos; en cada día trabajado solo hora de ingreso, hora de salida y sede. Totales: trabajados, descansos, faltas, permisos, descansos médicos, vacaciones, feriados libres, feriados trabajados y dobles turnos. **Precisa D49.** | Pedido del usuario. |
| D54 | El relevo de equipos en la app termina con un comentario opcional del agente. | Pedido del usuario. |
| D55 | El descansero que cubre un puesto en feriado **cobra doble**, igual que un titular. Los descanseros llevan su propia fila en el tareo. | Respuesta del usuario (2026-12-04). |
| D56 | La exportación del tareo de asistencia lleva **siempre a todo el personal** (los 140 agentes y los descanseros), con el mes completo: apellidos y nombres, DNI, tipo, sede, turno, cada día y los totales. La pantalla puede filtrar por sede; el Excel no. | Pedido del usuario. |
| D57 | **Servicios del día:** la pantalla principal muestra en directo cuántos servicios hay contra los requeridos (142 de agentes y 5 de supervisores; ambos números se editan en Configuración), con una barra: confirmados en su puesto, programados por confirmar y sin cubrir. Dice si está completo, cuántos faltan o cuántos sobran, por grupo. También sale en el parte diario y en el modo televisor. | Pedido del usuario (2026-12-04). **Por confirmar:** cómo se reparten los 142 entre día y noche y cómo se cuenta a un supervisor en servicio. |
| D58 | **Ocurrencias con foto:** en la app, el agente reporta una ocurrencia desde Inicio con texto y hasta 3 fotos tomadas en el momento (sin galería). En la consola, Operación tiene la pestaña «Ocurrencias»: la base las ve con sus fotos y las marca como atendidas con una respuesta. Abrir las fotos y atender quedan en bitácora. El supervisor solo ve las de su zona y no atiende. Reemplaza el nombre «Novedad» de D40. | Pedido del usuario (2026-12-04). **Valores propuestos, por confirmar:** 3 fotos, 90 días de retención (ambos en Configuración). Las fotos pueden mostrar a terceros: requiere revisión legal. |
| D59 | **Supervisores con rotación:** los supervisores también descansan y rotan. Programación tiene la vista «Supervisores» (trabaja o descansa por día, con aviso de si quedan los 5 requeridos); el panel de servicios cuenta solo a los que trabajan ese día. **Doble turno:** cada doble turno suma un día extra en el tareo («Total de días» = días trabajados + dobles). **Fotos de ocurrencias:** máximo 3 confirmado; con una basta. | Respuestas del usuario (2026-12-05). En el mockup hay 6 supervisores ficticios para que la rotación cubra 5 por día: **confirmar cuántos hay en realidad**. |
| D60 | **Tope de servicios:** puede faltar cubrir servicios, pero nunca se debe pasar del total (142 + 5 = 147). El sistema debe rechazar toda asignación que lo supere; en el mockup se bloquea al programar supervisores y el panel lo marca como error. |  Pedido del usuario (2026-12-05). En el sistema real lo valida el servidor. |
| D61 | **Reportes de todos los agentes:** el reporte periódico ya no es solo el pulso nocturno; todos los agentes, de día y de noche, deben enviarlo. Cada cuánto se reportan lo edita solo el ADMIN en Configuración (propuesto: cada 180 min de día y 150 min de noche). Amplía la regla del pulso nocturno. | Pedido del usuario (2026-12-05). **Por confirmar:** intervalos y si la alarma por reporte faltante es igual de día que de noche. |
| D62 | **Confirmación de asistencia:** 2 horas antes del turno (editable) la app pide al agente confirmar si asistirá, con alerta sonora. Si avisa que no irá, escribe el motivo y la base lo ve en el panel de servicios como servicio sin cubrir. No reemplaza el permiso formal. | Pedido del usuario (2026-12-05). Ojo: esto ocurre fuera del turno; solo se envía la respuesta, **sin ubicación** (regla 8). |

## Estado
- F1.0: aprobada (2026-12-03). Falta el documento «Listado de la página principal»: se construye solo el mínimo del prompt; lo demás va a OPCIONES_PENDIENTES.md.
- F1.1: **CERRADA (2026-12-03)**. GitHub Actions con los 3 filtros en verde: BD 86/86 + respaldo restaurado idéntico; Java 44 unitarias + 6 de arranque completo con PostgreSQL real, SpotBugs 0; gitleaks sin secretos en todo el historial; OSV-Scanner sin vulnerabilidades. Ver `docs/INFORME_PRUEBAS_F1.1.md` §F.
- Repositorio: `riveragonzales1996-coder/cecom-sisol` (privado). Renombrado el 2026-12-03 (antes terminaba en punto; H16 cerrado).
- Instalación en la PC del usuario (Guía, Parte D): **en curso**, va en el paso 1 de 5 (Docker Desktop). Al retomar: preguntar si ve «Engine running».
- Revisión 3 (2026-12-04): 11 hallazgos corregidos (2 altos), BD 116/116, 4 filtros en verde. Ver informe §G.
- Mockup interactivo de la consola (datos ficticios): https://claude.ai/artifact/XUbugQDew62Vy1LxmrpkN1 — el usuario lo revisa y dicta cambios antes de construir las pantallas.
- Mockup ampliado (2026-12-04): todas las pantallas de D34 funcionando con datos ficticios. Incluye consola y app Android (D35 a D40).
- **Impacto en lo ya construido:** D35–D38 exigen cambios en la base (autorización en contingencias, tabla de apoyos, programación por día, permisos nuevos). Se harán en una migración nueva antes de F1.2.
- Siguiente: F1.2 (ingreso, sesiones, bloqueo por intentos, permisos por endpoint). Pendiente de respuesta: D30.
- **Cierre del 2026-12-04:** mockup en su última versión (tareo mensual con todo el personal, D55–D56). Lo decidido en D33–D56 existe solo en el mockup; falta llevarlo a la base (migración nueva) antes de F1.2.
- **Alojamiento (sin decidir):** precios de referencia consultados el 2026-12-04: servidor y base de datos US$ 30–90 al mes; Esri gratis hasta 2 millones de mosaicos al mes; dominio .pe unos S/ 110–140 al año; Google Play US$ 25 una vez. El usuario tiene una cuenta de Google Cloud con prueba gratis de 90 días (crédito de US$ 300): sirve para pruebas y piloto, no como plan permanente. La app Android puede instalarse sin costo con el archivo APK, sin pasar por Google Play.
- **Preguntas abiertas para retomar:** ¿los 10 descanseros son adicionales a los 140?; quién autoriza de madrugada si no está el ADMIN o el supervisor; a quién le llega la emergencia; faltante de equipo: solo avisa o bloquea; fechas de feriados; D30 y D31.
- **Cierre de la noche del 2026-12-04:** mockup en la versión con servicios del día en directo (D57) y ocurrencias con foto (D58). Consultado y no construido: reconocimiento facial del agente al marcar ingreso (recomendación: después del piloto; exige consentimiento propio y revisión legal).
- **Preguntas nuevas para retomar:** en qué sedes y turno van los 2 servicios que faltan para llegar a 142; si los 5 supervisores trabajan todos los días o se programan; si un doble turno cuenta como servicio extra; confirmar 3 fotos y 90 días para las ocurrencias.
