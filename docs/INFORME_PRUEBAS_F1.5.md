# Informe de pruebas · F1.5 (primera parte): personal, agentes por sede, supervisores y feriados

Fecha: 2026-12-07 · Rama `f1.5-personal` · Versión 0.5.0-F1.5a

**Esta revisión no reemplaza una auditoría independiente.** Antes de cargar datos reales de personal (DNI, celulares) hacen falta la auditoría externa, la revisión legal (Ley 29733) y el despliegue con HTTPS.

## 1. Qué se construyó
Pestaña **Programación**, solo para el administrador (D97), con cuatro partes:
- **Personal** (D95): alta, edición y baja de agentes; titular (sede y turno habituales) o descansero (sin sede fija, de una zona); reactivación.
- **Agentes por sede** (D87, D98): cuántos agentes pide cada sede de día y de noche (0 a 50), comparado con sus titulares.
- **Supervisores** (D92): lista 100 % editable (nombres, DNI, celular, turno, zonas a cargo, días de descanso); se quitan con motivo.
- **Feriados** (D96): nacionales cargados (fin de 2026 y 2027); se agregan, renombran y quitan.

Todavía NO incluye (partes siguientes de la F1.5): la programación semanal por persona, el panel «Servicios del día» y el acceso de los supervisores a varias zonas (D88, D99).

## 2. Filtro 1 · estructura y ejecución
Seis filtros de GitHub en verde (ejecución 47881327037):

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **314 de 314** (53 nuevas) + respaldo restaurado idéntico |
| Java | 62 unitarias + **48 de integración** con PostgreSQL real (5 nuevas, `PersonalIT`); SpotBugs 0; formato oficial |
| Seguridad | sin secretos; dependencias sin vulnerabilidades conocidas |
| Instalación con Docker | completa, igual que la guía |
| Instalador de Windows | preparación correcta |
| Prototipo | sin cambios, en verde |

Sin marcadores de relleno ni funciones sin definir. Los archivos de la pantalla pasan la revisión de sintaxis y no usan `innerHTML`.

## 3. Filtro 2 · seguridad y reglas

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Todas las rutas `/api/v1/personal…` exigen `PERSONAL_GESTIONAR` (solo ADMIN) en tres capas: la ruta, el servicio y la base de datos. Probado: operador, supervisor y televisor reciben 403 al leer y al cambiar; sin sesión, 401. |
| 2 | Autenticación | OK (sin cambios; las rutas nuevas exigen sesión y ficha CSRF). |
| 3 | Inyección / XSS | OK. SQL siempre con parámetros (las listas de zonas y días se arman solo con números ya validados). Nombres y apellidos: solo letras, espacios, punto, apóstrofo y guion. Todo texto se pinta con `textContent`. |
| 4 | Geocerca | NO APLICA (esta parte no toca ubicaciones). |
| 5 | Bitácora | OK. Cada alta, edición (con el antes y el después), baja y reactivación queda registrada con quién la hizo. Agentes, supervisores y feriados no se borran: la base lo impide. |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. Nada nuevo. |
| 8 | Datos personales | OK con pendientes. El DNI y el celular solo los ve el administrador; en la bitácora el DNI va por sus 3 últimos dígitos y el celular nunca (probado). **Pendiente:** plazo de conservación y borrado de los datos de quien se da de baja, y registro de quién consulta la lista (revisión legal). |
| 9 | Transporte y respaldo | OK en pruebas (las tablas nuevas entran en el respaldo); HTTPS se configura al desplegar. |
| 10 | Casos límite | OK: dos personas editando el mismo registro (versión → «otra persona lo cambió»); DNI repetido; baja de un agente con turnos programados (rechazada); reactivar a un agente cuya sede ya fue dada de baja (vuelve sin sede); pasar de titular a descansero; supervisor sin zonas o con siete días de descanso; feriado en fecha repetida. |
| 11 | Dependencias | OK. Ninguna nueva. |
| 12 | Exportaciones | NO APLICA (aún no hay Excel). |

### Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 1 | Una prueba esperaba «versión vieja» donde el servidor respondía «no cambiaste nada» | Baja | `PersonalIT` | Se corrigió la prueba (el servidor estaba bien) | Corregido |
| 2 | Si una sede se da de baja, sus titulares quedaban apuntando a ella sin aviso | Baja | Pantalla Personal | La lista avisa «Sede dada de baja: asígnale otra» | Corregido |
| 3 | La base acepta agentes sin autor (para las cargas de datos); el servicio siempre lo pone | Baja | V10, `agente_reglas` | Se acepta: la aplicación es la única que escribe y siempre indica el autor | Aceptado |
| 4 | La lista de supervisores no cambia todavía lo que cada uno ve en la consola | Media (funcional) | D99 | Parte siguiente de la F1.5; la pantalla lo advierte | Pendiente |
| 5 | Conservación y borrado de datos de personal dado de baja; registro de consultas | Media (legal) | Punto 8 | Definir con la revisión legal antes de datos reales | Pendiente |

Sin hallazgos críticos ni altos. **Sigue sin estar listo para datos reales** por lo ya conocido: falta la app con consentimiento, el despliegue con HTTPS, la revisión legal y la auditoría externa.

## 4. Prueba en la PC del usuario (2026-12-07, 12:45)
Claude copió la versión a `C:\cecom-sisol`, ejecutó `instalar.bat` («INSTALACIÓN CORRECTA»; la migración V10 se aplicó sobre los datos existentes) y probó desde el navegador integrado con la sesión del administrador, usando la pantalla (no atajos):

| Prueba | Resultado |
|---|---|
| Aparece la pestaña Programación con sus cuatro partes | Bien |
| Personal: 148 vigentes (70 de día, 70 de noche, 8 descanseros), cada titular con su sede y turno | Bien |
| Alta con DNI corto y sin sede | Rechazadas, con el motivo arriba y junto al botón |
| Alta de un titular ficticio en S05 de noche; el buscador lo encuentra | Bien; «Agentes por sede» mostró que a S05 le sobraba 1 de noche |
| Editar sin cambios; pasarlo a descansero de la zona Sur con celular | «No cambiaste ningún dato»; luego guardado |
| Baja sin motivo, baja con motivo, «Ver los de baja», reactivar y baja final | Bien |
| Agentes por sede: 51 (rechazado); S05 a 8 y 1 («Faltan 4», «Sobran 3»; totales 74 y 67); vuelta a 4 y 4 | Bien |
| Supervisor ficticio: sin zonas (rechazado); alta con Norte y Este, descanso domingo; edición a noche con las cuatro zonas, otro DNI y descanso lunes y martes; quitar con motivo | Bien |
| Feriados: los 19 nacionales con su día de la semana; fecha repetida (rechazada); agregar, renombrar y quitar | Bien |
| Bitácora: 13 registros nuevos con nombres en español; sin DNI completo ni celular | Bien |
| Errores en el navegador | Ninguno (solo los rechazos esperados) |

**Quedó en la PC:** un agente ficticio de baja («Prueba Uno, Agente Ficticio») y un supervisor ficticio fuera de la lista («Prueba Dos, Supervisor Ficticio»). No estorban: no cuentan en ningún total. La lista de supervisores vigentes está vacía, lista para que el usuario cargue los suyos.

## 5. Cómo probarlo tú
1. Abre `http://localhost:8080`, entra como administrador y pulsa **Programación**.
2. En **Supervisores**, pulsa «Nuevo supervisor…» y registra uno: debe aparecer en la lista con su turno, zonas y descansos. Pulsa «Editar» y cambia cualquier dato.
3. En **Agentes por sede**, cambia el número de una sede y pulsa «Guardar» en esa fila: deben cambiar los totales de arriba.
4. En **Personal**, pulsa «Nuevo agente…», regístralo y luego dalo de baja con un motivo: debe pasar a «Ver los de baja».
5. En **Bitácora** deben aparecer todos esos cambios con tu usuario.

En esta PC de pruebas usa **datos inventados** (no DNI ni celulares reales) hasta el despliegue con HTTPS.

---

# Segunda parte (2026-12-07): programación semanal y descanseros

Rama `f1.5b-semana` · Versión 0.5.1-F1.5b · Decisiones D100 a D108

**Esta revisión no reemplaza una auditoría independiente.** Sigue sin estar listo para datos reales de personal.

## 6. Qué se construyó
- **Programación → Semana:** la semana de cada persona, por sede; se cambia día por día; «Programar la semana automáticamente» llena los días sin programar.
- **Programación → Descanseros:** puestos libres de cada día, quién los cubre y reparto automático.
- **Días de descanso habituales** en la ficha del agente.
- El tablero de «Sedes y relevos» sale de esta programación (D67).
- Dar de baja a un agente o a una sede quita sus turnos futuros de la programación (D105).

Todavía NO incluye: la semana de los supervisores, el panel «Servicios del día» y el acceso de los supervisores a varias zonas.

## 7. Filtro 1 · estructura y ejecución
Seis filtros de GitHub en verde (ejecución 47896451621):

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **348 de 348** (34 nuevas) + respaldo restaurado idéntico |
| Java | 62 unitarias + **50 de integración** (2 nuevas, `ProgramacionIT`, con una semana completa de 1 000 turnos); SpotBugs 0; formato oficial |
| Seguridad | sin secretos; dependencias sin vulnerabilidades conocidas |
| Instalación con Docker / Instalador de Windows / Prototipo | en verde |

## 8. Filtro 2 · seguridad y reglas

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Todas las rutas `/api/v1/programacion…` exigen `ASIGNACIONES_EDITAR` (solo ADMIN) en la ruta y en el servicio; los días libres, además, en la base. Probado: operador, supervisor y televisor reciben 403; sin sesión, 401. |
| 2 | Autenticación | OK (sin cambios). |
| 3 | Inyección / XSS | OK. SQL con parámetros; fechas leídas como fechas; todo texto con `textContent`. |
| 4 | Geocerca | NO APLICA. La programación no toca ubicaciones. |
| 5 | Bitácora | OK. Cada día cambiado (antes → ahora), cada semana armada y cada baja quedan registrados. Un turno quitado queda como historia y no se reactiva (candado en la base). |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK. |
| 8 | Datos personales | OK con pendientes. La semana no lleva DNI ni celular (probado). Los tipos de día libre solo los ve quien programa; en la bitácora permiso y descanso médico se escriben igual (probado). No se guarda ningún diagnóstico. **Pendiente (legal):** plazo de conservación de los días libres. |
| 9 | Transporte y respaldo | OK en pruebas (la tabla nueva entra en el respaldo). |
| 10 | Casos límite | OK: tope por sede, día y turno, también con dos personas programando a la vez (candado por plaza y por persona); nadie con dos turnos el mismo día; nadie trabaja en su día libre (base); turno ya empezado o a 10 minutos (no se cambia); turno con relevo validado, solicitud o retén en camino (no se quita); puesto quitado que alguien ya miraba en el tablero (no se valida y deja de verse); día pasado; más de 62 días adelante; feriado libre en un día que no es feriado; sede o agente de baja. |
| 11 | Dependencias | OK. Ninguna nueva. |
| 12 | Exportaciones | NO APLICA. |

### Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 1 | Con semanas programadas, dar de baja a un agente o una sede quedaba bloqueado («tiene agentes programados») | Alta (funcional) | Personal y Mapa | La baja quita los turnos futuros y lo avisa; solo la impide un turno en curso | Corregido |
| 2 | Un puesto quitado de la programación seguía en el tablero si alguien ya había mirado ese turno | Media | Tablero | El tablero ya no lo muestra y la base impide validarlo | Corregido antes de publicar |
| 3 | Un bloque de texto del simulador con sangría desigual hacía fallar la compilación | Baja | Simulador | Corregido | Corregido |
| 4 | El aviso a quien programa decía «Permiso o descanso médico» aunque eligió uno de los dos | Baja | Semana | En su pantalla va el tipo exacto; en la bitácora sigue unido | Corregido |
| 5 | «Un solo turno por día» lo exige el servicio y no la base | Baja | D108 | Aceptado: el doble turno autorizado necesita dos turnos seguidos | Aceptado |
| 6 | El operador no ve la programación, solo su efecto en el tablero | Media (funcional) | — | Decidir con el usuario si la quiere ver (sin los tipos de día libre) | Pendiente |
| 7 | D100 (día de descanso fijo) y D102 (feriados) los tomó Claude por defecto | Media | Decisiones | El usuario debe confirmarlas | Pendiente |

Sin hallazgos críticos abiertos.

## 9. Prueba en la PC del usuario (2026-12-07, 13:40 a 13:55)
Instalada con `instalar.bat` («INSTALACIÓN CORRECTA»; la migración V11 se aplicó sobre los datos existentes). Probada desde el navegador integrado con la sesión del administrador, en la **semana del 28/12 al 03/01** (para no tocar la semana actual, que el usuario está usando):

| Prueba | Resultado |
|---|---|
| Semana actual: muestra el turno ficticio de hoy y marca los feriados del 8 y 9 de diciembre | Bien |
| «Programar la semana automáticamente» con el feriado del 1 de enero en «todos quedan libres» | 828 turnos, 140 feriados libres; 12 no entraron por el tope |
| Tope real: S01 pide 3 de día y 1 de noche (lo cambió el usuario) y tiene 3 titulares de noche | Solo 1 de noche quedó programado; los otros 2, sin programar |
| Cambiar un día a descanso médico; trabajar el feriado (feriado trabajado, en azul) | Bien |
| Descanseros: puesto libre, asignar a mano (salen primero los de la zona), quitar, repartir, repartir sin nada que repartir | Bien |
| El tablero del 28/12 muestra al descansero en lugar del titular (70 puestos) | Bien |
| Cambiar un día cuyo turno ya se había mirado en el tablero; volver a programarlo | Bien: el tablero pasa de 3 a 2 y vuelve a 3 |
| Baja de una sede con un turno futuro (S33, de prueba): el mapa avisa 1 turno y la baja lo quita | Bien |
| Bitácora: 15 registros nuevos; no distingue permiso de descanso médico | Bien |
| Errores en el navegador | Ninguno (solo los rechazos esperados) |

**Quedó en la PC:** la semana del 28/12 al 03/01 programada con los agentes ficticios (sirve de ejemplo; se puede cambiar). La semana actual no se tocó. S33 volvió a quedar de baja.

## 10. Cómo probarlo tú
1. **Programación → Personal:** edita a dos o tres agentes y marca su día de descanso.
2. **Programación → Semana:** pulsa «Semana siguiente ▶» y luego «Programar la semana automáticamente…». Debe llenarse la semana, con una X en los descansos que marcaste.
3. Pulsa un día de alguien y cámbialo a «Permiso». Debe quedar una P.
4. **Programación → Descanseros:** elige ese día. Debe aparecer ese puesto «Sin cubrir». Elige un descansero: debe pasar a cubierto.
5. **Sedes y relevos → Otro turno:** pon esa fecha y pulsa «Ver ese turno». En esa sede debe aparecer el descansero en lugar del titular.

---

# Tercera parte (2026-12-07): semana de los supervisores y servicios del turno

Rama `f1.5c-servicios` · Versión 0.5.2-F1.5c · Decisiones D109 a D112

**Esta revisión no reemplaza una auditoría independiente.**

## 11. Qué se construyó
- **Servicios del turno** en «Sedes y relevos» (D110): agentes programados contra los que piden las sedes (en su puesto, por confirmar, sin asignar) y supervisores en servicio contra los requeridos.
- **Puestos sin asignar** (D111): la tarjeta de la sede los cuenta; una sede a la que le falta asignar un puesto ya no figura «Cubierta»; estado nuevo «Sin asignar».
- **Semana de los supervisores** (D112) y **supervisores requeridos** por turno (2 de día, 1 de noche; editables).
- **Asignar con el turno ya empezado** (D109): se puede agregar a alguien a un turno en curso para cubrir un puesto sin asignar.

## 12. Filtro 1 · estructura y ejecución
Seis filtros de GitHub en verde (ejecución 47908720105). Entre las 14:25 y las 15:10 GitHub dejó las ejecuciones en cola sin arrancarlas (un problema suyo, no del código); la parte no se instaló hasta que corrieron.

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **362 de 362** (14 nuevas) + respaldo restaurado idéntico |
| Java | **63 unitarias + 51 de integración**; SpotBugs 0; formato oficial |
| Seguridad / Instalación con Docker / Instalador de Windows / Prototipo | en verde |

Pruebas nuevas: estado de la sede con puestos sin asignar (unitaria); tablero con servicios y sede «Sin asignar»; asignar con el turno en curso (se ejecutó: la prueba corrió a las 15:13, con el turno de día en curso); semana de los supervisores con su tope; supervisores requeridos.

## 13. Filtro 2 · seguridad y reglas

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | La semana de los supervisores y los requeridos exigen `ASIGNACIONES_EDITAR` (y `CONFIG_EDITAR` para los requeridos); en la base, `supervisor_dia` exige el mismo permiso. El panel de servicios va dentro del tablero (`SEDES_VER`) y respeta la zona del supervisor para los agentes. |
| 3 | Inyección / XSS | SQL con parámetros; textos con `textContent`; el ancho de la barra se calcula con números del servidor. |
| 5 | Bitácora | Cada día cambiado de un supervisor y cada cambio de los requeridos quedan registrados. |
| 8 | Datos personales | El panel muestra solo nombres de los supervisores en servicio (sin DNI ni celular). No se pide ubicación a los supervisores. |
| 10 | Casos límite | Tope de supervisores por turno; turno del supervisor ya empezado; sede que pide 0; sede con más programados que los que pide («sobran»); agregar a un turno en curso y de madrugada al turno de noche de ayer; turno ya terminado. |

**Hallazgo abierto (funcional, media):** un puesto sin asignar solo lo puede cubrir el administrador desde Programación; el operador lo ve en el tablero pero no puede cubrirlo solo (el retén, el doble turno y el cambio de sede necesitan un puesto con agente). Hay que decidir con el usuario si el operador podrá asignar un descansero o un retén a un puesto sin asignar.

Sin hallazgos críticos ni altos. **Sigue sin estar listo para datos reales** (falta la app con consentimiento, el despliegue con HTTPS, la revisión legal y la auditoría externa).

## 14. Prueba en la PC del usuario (2026-12-07, 15:35 a 15:45)
Instalada con `instalar.bat` (la migración V12 se aplicó sobre los datos existentes). Probada desde el navegador integrado con la sesión del administrador:

| Prueba | Resultado |
|---|---|
| Turno de hoy: «Agentes: 70 de 70 · Completo · 2 en su puesto · 68 por confirmar»; «Supervisores: 1 de 2 · Falta 1», con el nombre del supervisor que cargó el usuario | Bien |
| Mañana 08/12 (nadie programado): las 32 sedes «Sin asignar»; «Agentes: 0 de 70 · Faltan asignar 70»; barra toda en rojo | Bien |
| 29/12 con un titular de S01 en descanso y sin cubrir: «69 de 70 · Falta asignar 1»; tarjeta de S01 «0 de 2 listos · 1 puesto sin asignar»; aviso en el detalle | Bien (después se devolvió el turno al titular) |
| Semana de los supervisores: su descanso habitual (domingo); pasar un día a «Descansa» (borde ámbar, «0 de 2» en el pie) y volver a «Trabaja» | Bien |
| Supervisores requeridos: 21 (rechazado); 3 (el pie pasa a «1 de 3»); vuelta a 2 | Bien |
| Errores en el navegador | Ninguno (solo los rechazos esperados) |

No se agregó a nadie al turno en curso de hoy en la PC (habría quedado un puesto pendiente que ya no se puede quitar); eso lo comprobó la prueba automática. Los datos del usuario quedaron como estaban.

## 15. Cómo probarlo tú
1. **Sedes y relevos:** arriba verás «Servicios del turno». Con «Otro turno», mira mañana: todas las sedes saldrán «Sin asignar» porque esa semana aún no está programada.
2. **Programación → Supervisores:** registra a tus otros dos supervisores. Debajo de la lista, pulsa un día de la semana para cambiar «Trabaja» por «Descansa».
3. Vuelve a **Sedes y relevos:** «Supervisores» debe contar solo a los que trabajan hoy.
