# Informe de pruebas · Fase F1.7 (reportes y alertas)

Este informe se llena por partes, igual que el de la F1.6. **Esta revisión no reemplaza una auditoría independiente. El sistema no está listo para datos reales de personal.**

## 1. Primera parte: reportes periódicos de todos los agentes y alarma por reporte omitido (D139 a D144) · 2026-12-08

**Qué se construyó.**

- Todos los agentes en servicio, de día y de noche, se reportan cada cierto tiempo. Por defecto cada 180 minutos de día (10:00, 13:00 y 16:00) y cada 150 de noche (21:30, 00:00, 02:30 y 05:00). Las rondas las calcula el servidor desde el inicio del turno.
- Un reporte vale si llega dentro de los 10 minutos de su ronda y la última ubicación del celular es reciente (3 minutos o menos), confiable y dentro de la geocerca. Si no, queda guardado como intento rechazado, con su motivo.
- A los 10 minutos sin reporte, el servidor guarda una **alarma**. Un revisor automático lo comprueba cada medio minuto.
- Pestaña **Reportes** en la consola: rondas del turno, quién cumplió, alarmas y «Atender…» con una nota. La pestaña se pone roja con el número de alarmas sin atender.
- El administrador cambia los minutos entre reportes (30 a 360) y la espera antes de la alarma (1 a 60).
- Simulador (solo PC de pruebas): «Enviar el reporte de todos».

**Lo que NO está todavía.** La confirmación de asistencia 2 horas antes del turno y su alerta a los 50 minutos (D62, D63): es la segunda parte de la F1.7. El envío real desde el celular: es la app (F2). Los avisos por correo o WhatsApp (n8n): van con el despliegue (F1.9). La alarma es visual: no suena.

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.7-reportes` (commit `ff1253d`). Base de datos: 428 de 428.

| Prueba | Qué comprueba |
|---|---|
| `RondasDeReporteTest` | Rondas de día (10:00, 13:00, 16:00) y de noche (21:30, 00:00, 02:30, 05:00); la ronda que cae justo al final del turno no cuenta; el reporte vale desde la hora de la ronda hasta antes de los 10 minutos; a los 10 minutos exactos ya es omitida; cada motivo de rechazo. |
| `ReportesIT.reportesYAlarmas` | Con la hora fijada (turno de día del 10/03/2031): antes de la ronda no se acepta nada; quien no está en servicio no se reporta; sin ubicación, fuera de la geocerca, con mala precisión o con ubicación antigua, el reporte se rechaza y queda guardado; con ubicación buena se acepta; repetirlo no duplica; después de los 10 minutos ya no se acepta. A los 10 minutos exactos el revisor crea UNA alarma (no para quien cumplió, ni para quien llegó después de la ronda, ni para quien nunca llegó) y no la duplica. El panel muestra bien rondas, cuentas y celdas. Atender: solo operador o administrador (supervisor y televisor: 403), con nota de 5 letras o más; no se atiende dos veces; queda en la bitácora. Al terminar el turno, las alarmas dejan de estar activas. |
| `ReportesIT.pantallaYConfiguracion` | Ven la pantalla administrador, operador y supervisor; el televisor no (403); sin sesión, 401. La respuesta no trae DNI ni coordenadas. Solo el administrador cambia los minutos; se rechazan valores fuera de límites, la espera mayor o igual que el intervalo y guardar lo mismo. El cambio queda en la bitácora. |
| `probar_bd.py` | Valores por defecto 180, 150 y 10; la base rechaza intervalos fuera de 30 a 360; la ronda ya no se limita a tres horas fijas; el reporte guarda turno y origen; la aplicación no puede borrar reportes ni alarmas; la nota de una alarma tiene al menos 5 letras. |

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. Ver: `PULSO_VER`. Atender: `ALERTA_SILENCIAR`. Cambiar minutos: `CONFIG_EDITAR`. Cada uno se comprueba en la ruta y otra vez en el servicio. El simulador exige `ASIGNACIONES_EDITAR` y no existe en producción. |
| 2 | Autenticación | NO APLICA (sin cambios). Ver hallazgo 31. |
| 3 | Inyección | OK. Consultas con parámetros; la nota pasa por `TextoSeguro` y la consola la muestra con `textContent`. |
| 4 | Geocerca | OK. El servidor decide con su hora y con la última lectura tal como llegó; ningún código mueve ni corrige ubicaciones; mala precisión y lectura antigua rechazan el reporte; se guardan la hora del celular y la de recepción. |
| 5 | Bitácora | OK. Atender una alarma y cambiar los minutos quedan en la bitácora. Los reportes y las alarmas son de solo agregar (la alarma solo cambia para anotar quién la atendió). |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. |
| 8 | Datos personales | OK. La pantalla muestra nombre, sede y si se reportó; no muestra ubicaciones, DNI ni celulares. El reporte solo existe dentro del turno. |
| 9 | Transporte y respaldo | NO APLICA (F1.9). |
| 10 | Casos límite | OK los probados: agente que llega tarde, que nunca llega, reporte repetido, reporte fuera de hora, cambio de turno. Ver hallazgos 32 y 33. |
| 11 | Dependencias | OK (sin dependencias nuevas). |
| 12 | Exportaciones | NO APLICA (esta parte no exporta). |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 31 | Todavía no existe la ruta por la que el celular del agente enviará su reporte (necesita el ingreso de agentes de la app). | — | F2 | Se construye con la app. Hoy solo el simulador de la PC de pruebas envía reportes. | Planificado |
| 32 | Si la app o la señal fallan en muchas sedes a la vez, habrá una alarma por cada agente (hasta 140). | Media | Pestaña Reportes | Pendiente: agrupar por sede o atender varias a la vez. **Decisión del usuario.** | Abierto |
| 33 | Un agente con cambio de sede autorizado aparece bajo su sede de origen en la tabla (su ubicación sí se evalúa contra la sede a la que fue). | Baja | Pestaña Reportes | Pendiente: mostrarlo en la sede de destino. | Abierto |
| 34 | La alarma es visual (pestaña roja con número); no suena. | Baja | Consola | **Decisión del usuario** (D143): ¿debe sonar? | Pregunta |
| 35 | Si el administrador cambia los minutos a mitad de turno, las rondas de ese turno cambian en ese momento; los reportes ya aceptados con el horario anterior se conservan, pero dejan de verse en la tabla del turno. | Baja | Configuración | Recomendación: cambiar los minutos fuera de turno o al inicio. Pendiente: aplicar el cambio desde el turno siguiente. | Abierto |

**Prueba en la PC (10:20 a 10:42).** Instalada la versión 0.7.0-F1.7a con `instalar.bat`, con la sesión de administrador y agentes ficticios:

1. Simulador: «Crear turno de prueba» (144 asignaciones ficticias) y «Todos dentro de su geocerca». En «Sedes y relevos» se validó el relevo de dos agentes de la sede S01.
2. Para no esperar hasta las 13:00, el administrador cambió los reportes de día a cada 210 minutos: la ronda pasó a las 10:30. El cambio quedó en la bitácora.
3. A las 10:30 se envió una ubicación «dentro» solo de un agente y después «Enviar el reporte de todos»: **1 aceptado y 1 rechazado** («la última ubicación del celular es de hace varios minutos»).
4. A las 10:40 apareció sola la **alarma** del agente que no se reportó, y la pestaña pasó a «Reportes (1)» en rojo.
5. «Atender…» con una nota de dos letras: rechazada con su mensaje. Con una nota completa: la alarma quedó «Atendida por Administrador inicial a las 10:41», la pestaña volvió a su color y quedó el registro en la bitácora de la sede.
6. Se devolvieron los minutos a 180, 150 y 10 (también quedó en la bitácora).

**Lo que quedó en la PC de pruebas:** el turno de prueba de hoy con dos relevos validados en S01, un reporte aceptado y uno rechazado de las 10:30, una alarma atendida y tres registros en la bitácora. Como esos dos agentes ficticios siguen «en servicio» y nadie enviará sus reportes, **a las 13:10 y a las 16:10 aparecerán dos alarmas nuevas**: sirven para que el usuario pruebe «Atender…».

**No probado en la PC:** entrar como operador o supervisor (Claude no escribe contraseñas); el turno de noche; el envío desde un celular real (no existe la app).
