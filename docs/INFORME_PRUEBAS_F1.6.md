# Informe de pruebas · F1.6 (primera y segunda parte): tareo de asistencia y cobertura de puestos sin asignar

Fecha: 2026-12-07 · Rama `f1.6-tareo` · Versión 0.6.0-F1.6c (las secciones 1 a 6 describen la 0.6.0-F1.6b; la sección 7, el ajuste posterior)

**Esta revisión no reemplaza una auditoría independiente.** Antes de cargar datos reales de personal (DNI, celulares) hacen falta la auditoría externa, la revisión legal (Ley 29733) y el despliegue con HTTPS.

## 1. Qué se construyó

**Primera parte · Tareo** (D114 a D116). Pestaña **Tareo**: la asistencia del mes, una fila por persona y una columna por día. Nadie la llena a mano: el servidor la calcula con la programación y con la hora real de cada relevo validado.
- Día trabajado: hora de ingreso (relevo validado), hora de salida (cuando llegó su relevo; si nadie lo relevó, fin del turno con asterisco) y sede.
- Falta automática al terminar el turno; descanso, permiso, descanso médico, vacaciones, feriado libre, retén, doble turno (+ horas) y feriado trabajado.
- Totales del mes por persona. Filtros por mes, por sede y «Solo descanseros».
- Lo ven el administrador y el operador (todo) y el supervisor (solo su zona). Quien no corrige el tareo ve permiso y descanso médico juntos.

**Segunda parte · Cobertura de un puesto sin asignar** (D113, D118 a D120).
- El operador abre en «Sedes y relevos» una sede a la que le falta asignar un puesto y **pide la cobertura**: elige al agente y escribe el motivo. El agente todavía no queda en el puesto.
- El **supervisor de la zona o el administrador** autoriza o rechaza, desde la misma sede o desde la pestaña Solicitudes. Quien pidió puede retirar su pedido.
- Al autorizar, el agente queda programado en ese puesto del turno en curso, aparece como pendiente y su relevo se valida como cualquier otro (con la geocerca que calcula el servidor). Si estaba en su día de descanso o feriado libre, ese día pasa a ser trabajado.
- En el tareo, el día sale marcado «cob.» y hay una columna «Cob.» en los totales.
- El retén se sigue enviando como siempre.

También se revisaron las 4 actualizaciones de Dependabot (D117): dos ya estaban aplicadas y dos (Spring Boot 4.2.0 y Spotless 2.46.1) se probaron y van incluidas.

Todavía NO incluye (partes siguientes de la F1.6): correcciones del tareo por el administrador, exportación a Excel e importación de sedes y agentes.

## 2. Filtro 1 · estructura y ejecución

Seis filtros de GitHub en verde (ejecución 47922904383, sobre la versión final del código):

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **394 de 394** (3 nuevas del tareo y 29 de la cobertura) + respaldo restaurado idéntico |
| Java | 63 unitarias + **53 de integración** con PostgreSQL real (nuevas: `TareoIT` y `CoberturaIT`); SpotBugs 0; formato oficial |
| Seguridad | sin secretos; dependencias sin vulnerabilidades conocidas (con Spring Boot 4.2.0) |
| Instalación con Docker | completa, igual que la guía |
| Instalador de Windows | preparación correcta |
| Prototipo | sin cambios, en verde |

Sin marcadores de relleno ni funciones sin definir. Los archivos de pantalla pasan la revisión de sintaxis y no usan `innerHTML`.

Durante la construcción los filtros detectaron y se corrigió: una prueba que quería validar un relevo por excepción sin lectura del celular (el servidor, con razón, la rechazó: la prueba ahora envía una lectura dentro de la geocerca) y el formato de un archivo.

## 3. Filtro 2 · seguridad y reglas

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. **Tareo:** la ruta exige `TAREO_VER`; el servidor limita al supervisor a su zona y solo entrega el tipo exacto de día libre a quien tiene `TAREO_CORREGIR`. **Cobertura:** pedir exige `COBERTURA_SOLICITAR` (administrador y operador); decidir exige `COBERTURA_AUTORIZAR` (administrador y supervisor, este solo en su zona). Se comprueba en tres capas: la ruta, el servicio y la base de datos. Probado: el supervisor no pide (403); el operador no decide (403); el supervisor de otra zona no decide (403) ni ve la solicitud. |
| 2 | Autenticación | OK (sin cambios; las rutas nuevas exigen sesión y ficha CSRF). |
| 3 | Inyección / XSS | OK. SQL siempre con parámetros. El motivo se limpia en el servidor y todo texto se pinta con `textContent`. |
| 4 | Geocerca | OK. La cobertura no toca ubicaciones ni valida nada: solo programa al agente. Su relevo se valida después con la regla de siempre (la prueba confirmó que sin lectura reciente del celular no se valida). El tareo solo lee horas ya guardadas por el servidor. |
| 5 | Bitácora | OK. Quedan registrados: cobertura solicitada, autorizada, rechazada, retirada y sin efecto, con quién pidió, quién decidió, el agente, el turno y el motivo. Las solicitudes no se borran y, una vez resueltas, no se cambian (lo impide la base). |
| 6 | Excepciones | NO APLICA (no cambia la excepción de relevo). |
| 7 | Secretos | OK. Nada nuevo. |
| 8 | Datos personales | OK con pendientes. Ni el tareo ni la cobertura muestran DNI ni celular. Al pedir una cobertura, el operador ve si el agente está «en su día de descanso» o «feriado libre»; quien está de permiso, descanso médico o vacaciones simplemente no aparece, sin decir por cuál de los tres. **Pendiente (legal):** el tareo es un registro de asistencia de personas; su plazo de conservación debe definirse en la revisión legal. |
| 9 | Transporte y respaldo | OK en pruebas (la tabla nueva entra en el respaldo y el respaldo no puede escribirla); HTTPS se configura al desplegar. |
| 10 | Casos límite | OK. **Con prueba automática:** un segundo pedido para el mismo puesto (rechazado: un pedido por puesto que falta); decidir dos veces la misma solicitud (solo vale la primera); el puesto deja de faltar antes de decidir (la solicitud queda sin efecto, sin programar a nadie); agente de permiso (no se ofrece ni se acepta); un agente no tiene dos solicitudes pendientes el mismo día. **Previsto en el código, sin prueba automática propia:** dos pedidos en el mismo instante (candado por sede y turno); el turno termina con la solicitud pendiente (ya no se autoriza); sede o agente dados de baja y agente al que se le programa otro turno antes de decidir (quedan sin efecto). Mes fuera de rango en el tareo: probado en la PC. |
| 11 | Dependencias | OK. Ninguna nueva. Spring Boot 4.1.2 → 4.2.0 y Spotless 2.44.4 → 2.46.1, probadas con los seis filtros; 0 alertas de seguridad abiertas en GitHub. |
| 12 | Exportaciones | NO APLICA (aún no hay Excel). |

### Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 1 | Para que el supervisor pueda autorizar a alguien que está en su día de descanso, quien autoriza necesitaba poder dejar sin efecto ese descanso, y la base solo se lo permitía a quien programa | Media | V14, `dia_libre_reglas` | Permiso mínimo: quien autoriza coberturas solo puede **quitar** un descanso o feriado libre; no puede poner días libres, cambiarles el tipo ni tocar permisos, descansos médicos o vacaciones (4 pruebas de base) | Corregido |
| 2 | Tareo: al elegir un mes fuera de rango, el contador decía «148 personas» con la tabla vacía | Baja | `tareo.js` | El contador se limpia | Corregido |
| 3 | Una solicitud pendiente cuyo turno ya terminó sigue en la lista hasta que alguien la rechace o la retire | Baja | Bandeja de coberturas | La pantalla avisa «El turno ya terminó» y ya no ofrece autorizar. Cerrarlas solas se puede hacer junto con las alertas (F1.7) | Aceptado |
| 4 | En la PC de pruebas el tareo muestra muchas «FALTA» de días pasados | Informativo | Datos ficticios | Son turnos del simulador que nadie validó. Con datos reales, una falta mal puesta la corregirá el administrador (parte 3) | Sin acción |
| 5 | Si el servidor rechazaba el pedido de cobertura (por ejemplo, motivo corto), el formulario se vaciaba | Baja | `cobertura.js` | El formulario conserva lo escrito | Corregido |
| 6 | No existe «doble turno» para un puesto sin asignar; y la cobertura no tiene autorización urgente de otra zona | Media (funcional) | D119, D120 | Preguntar al usuario antes de construirlo | Pendiente |
| 7 | Las correcciones del tareo aún no existen: una falta equivocada no se puede enmendar | Media (funcional) | F1.6 parte 3 | Siguiente parte | Pendiente |

Sin hallazgos críticos ni altos. **Sigue sin estar listo para datos reales** por lo ya conocido: falta la app con consentimiento, el despliegue con HTTPS, la revisión legal y la auditoría externa.

## 4. Prueba en la PC del usuario · tareo (2026-12-07, 16:00)

Claude copió la versión a `C:\cecom-sisol`, ejecutó `instalar.bat` (la migración V13 se aplicó sobre los datos existentes; arrancó con Spring Boot 4.2.0) y probó desde el navegador integrado con la sesión del administrador. Solo datos ficticios.

| Prueba | Resultado |
|---|---|
| Aparece la pestaña Tareo; diciembre de 2026 con 31 días y 148 personas | Bien |
| Feriados marcados con estrella (8, 9 y 25 de diciembre; 1 de enero) | Bien |
| Día trabajado con ingreso, salida estimada con asterisco y sede; turno de hoy «en curso»; puesto cubierto por otra persona = FALTA | Bien |
| Días programados a futuro con su sede; retenes; un doble turno de 6 h; un descanso médico | Bien |
| Filtro por sede S05 (9 personas: sus titulares y un descansero que trabajó ahí); «Solo descanseros» (8) | Bien |
| Meses: noviembre de 2026 y enero de 2027 se ven; marzo de 2027 y 2023 rechazados con el aviso | Bien (hallazgo 2, corregido) |
| Totales a la derecha, con las faltas en rojo | Bien |
| Errores en el navegador | Ninguno (solo los rechazos esperados) |

## 5. Prueba en la PC del usuario · cobertura (2026-12-07, 16:20 a 16:30)

Se instaló la segunda parte (la migración V14 se aplicó sobre los datos existentes). Como ninguna sede tenía puestos sin asignar, Claude subió de 2 a 3 los agentes de día que pide S03 para la prueba y al terminar lo devolvió a 2.

| Prueba | Resultado |
|---|---|
| S03 muestra «1 puesto sin asignar» y, al abrirla, el aviso nuevo y el botón «Pedir cobertura…» | Bien |
| Lista de agentes disponibles: los 4 descanseros sin turno ese día, primero la de la zona de la sede | Bien |
| Pedir con motivo corto | Rechazado con el aviso (hallazgo 5, corregido) |
| Pedir con motivo: queda «Cobertura por autorizar» en la sede y en Solicitudes; el botón de pedir desaparece (un pedido por puesto) | Bien |
| Retirar; volver a pedir; rechazar con motivo corto (rechazado) y con motivo | Bien |
| Autorizar: la agente aparece en la sede como «Pendiente»; la sede pasa a «0 de 3 listos» sin puestos por asignar; Servicios del turno «71 de 71 · Completo» | Bien |
| Lectura ficticia dentro de la geocerca y «Validar relevo» | «Relevo validado … a 19.8 m del punto» |
| Tareo: su día 7 muestra ingreso 16:24, S03 y «cob.»; totales Trab. 1, Cob. 1, Total días 1 | Bien |
| Bitácora: 6 registros (3 pedidos, 1 retiro, 1 rechazo, 1 autorización) con quién pidió y quién decidió | Bien |
| Errores en el navegador | Ninguno (solo los rechazos esperados) |

Lo que **no** se pudo probar en la PC, porque Claude no escribe contraseñas y solo usa tu sesión de administrador: entrar como operador y como supervisor. Eso lo cubren las pruebas automáticas (`CoberturaIT` y `TareoIT`), pero conviene que lo pruebes tú (sección 6).

Queda en tu PC, de la prueba: en S03, hoy, la descansera ficticia Espinoza Rojas con un turno de cobertura validado (por eso hoy S03 figura con 3 agentes aunque pide 2), y tres solicitudes de prueba en Solicitudes (desaparecen de la lista en 24 horas; en la bitácora quedan).

## 6. Cómo probarlo tú

1. Entra como administrador. En **Programación → Agentes por sede**, súbele 1 a los agentes de día (o de noche, según la hora) de una sede. Vuelve a **Sedes y relevos**: esa sede dirá «1 puesto sin asignar».
2. Crea en **Usuarios** un operador y un supervisor de la zona de esa sede (si no los tienes).
3. Entra como **operador**, abre la sede y pulsa **Pedir cobertura…**. Elige a un agente, escribe el motivo y pulsa **Pedir autorización**. Debe decir que falta la autorización, y el agente todavía no debe aparecer en la sede.
4. Comprueba que el operador **no** tiene botón «Autorizar».
5. Entra como **supervisor** de esa zona: en la sede o en **Solicitudes** verás el pedido. Pulsa **Autorizar**. El agente aparece en la sede como pendiente.
6. Entra con un supervisor de **otra** zona: no debe ver ese pedido.
7. En **Tareo**, busca al agente: cuando se valide su relevo, el día dirá «cob.».
8. Mira la **Bitácora**: deben estar el pedido y la autorización, con los nombres de quien pidió y quien autorizó.

Qué debe validar una persona responsable: que la regla «el operador pide y el supervisor autoriza» es la que SISOL quiere para el pago de esos días (planilla), y las tres dudas anotadas en D118, D119 y D120.

## 7. Ajuste pedido por el usuario (2026-12-07, 16:39) · versión 0.6.0-F1.6c

**Qué cambió**
- **Doble turno para cubrir un puesto sin asignar, también en otra sede (D121).** Al pedir cobertura hay un segundo grupo de agentes, «En doble turno (salen del turno anterior)»: quienes acaban de trabajar el turno anterior con su relevo validado, en esa sede o en otra. Se indican las horas extras (1 a 12). Lo autoriza el supervisor de la zona o el administrador. Las horas entran al tareo cuando el agente llega y se valida su relevo en la sede de apoyo.
- **El tareo muestra la sede por su nombre abreviado (D122)**, en cada día y en la fila de cada persona.

**Filtro 1.** Seis filtros en verde (ejecución 47927152205): base de datos **402 de 402** (8 nuevas); Java **67 unitarias** (4 nuevas, de las abreviaturas) y **53 de integración** (`CoberturaIT` ahora incluye el doble turno de punta a punta: pedir, autorizar, llegar, validar y ver las horas en el tareo); SpotBugs 0.

**Filtro 2.** Sin cambios en permisos: el doble turno usa los mismos de la cobertura (pide quien tiene `COBERTURA_SOLICITAR`, decide quien tiene `COBERTURA_AUTORIZAR`, el supervisor solo en su zona), en la ruta, el servicio y la base. La base exige que quien se queda en doble turno haya trabajado el turno anterior con su relevo validado y no tenga puesto en el turno que cubre; las horas no se pueden cambiar al decidir. Las horas no se cuentan hasta que el servidor confirma la llegada con la geocerca: nadie «declara» horas a mano.

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 8 | El doble turno no revisa si el agente tiene además su turno propio justo después (por ejemplo: noche, apoyo de día y otra vez su noche) | Media (laboral) | D121 | El sistema limita las horas a 12 y deja el criterio a quien autoriza, igual que el doble turno de siempre. Confirmar con el usuario si debe bloquearse | Pendiente |
| 9 | Si quien se queda en doble turno no llega a la sede de apoyo, no se le cuentan horas pero tampoco queda marcado en el tareo | Baja | Tareo | Queda en la bitácora (autorizada, sin relevo validado). Se puede marcar junto con las correcciones del tareo | Pendiente |
| 10 | Las abreviaturas de sede son automáticas; algunas pueden no ser las que usa SISOL | Baja | D122 | Lista completa abajo para que el usuario la revise | Pendiente de revisión |

**Prueba en la PC del usuario (16:55).** Instalada (migración V15 aplicada sobre los datos existentes). Tareo: las 32 sedes salen con su nombre abreviado, en dos líneas cuando es largo. Formulario de cobertura: muestra el grupo de turno completo; el grupo de doble turno no apareció porque en la PC nadie tenía validado el relevo del turno anterior (la noche del 6 de diciembre), que es justo la condición. **El doble turno completo no se pudo probar en la PC a esa hora;** lo cubre la prueba automática y queda programada una prueba en la PC después de las 19:00, cuando los validados del turno de día pasan a ser candidatos.

**Abreviaturas de las 32 sedes (revísalas):**

| Código | Nombre | En el tareo |
|---|---|---|
| S01 | ATE | S. Ate |
| S02 | CAMANA | S. Camana |
| S03 | SDJ-EXPRES | S. SDJ Expres |
| S04 | CHORRILLOS | S. Chorrillos |
| S05 | COMAS | S. Comas |
| S06 | LINCE | S. Lince |
| S07 | LOS OLIVOS | S. L. Olivos |
| S08 | PUENTE PIEDRA | S. P. Piedra |
| S09 | METRO UNI | S. Metro UNI |
| S10 | SURQUILLO | S. Surquillo |
| S11 | SURQUILLO ANEXO | S. Surquillo Anx. |
| S12 | VILLA EL SALVADOR | S. V. Salvador |
| S13 | CM SINCHI ROCA | S. CM S. Roca |
| S14 | MIRONES | S. Mirones |
| S15 | LA VICTORIA | S. L. Victoria |
| S16 | MAGDALENA DEL MAR | S. Magdalena Mar |
| S17 | PUNTA HERMOSA | S. P. Hermosa |
| S18 | FLOR DE AMANCAES | S. F. Amancaes |
| S19 | FLOR DE AMANCAES AMBULANCIA | S. F. Amancaes Amb. |
| S20 | SAN JUAN DE LURIGANCHO | S. S. J. Lurigancho |
| S21 | SJL ARCHIVO | S. SJL Arch. |
| S22 | SAN ISIDRO - ANTONIO PEZET | S. S. Isidro A. Pezet |
| S23 | SAN ISIDRO - CARLOS CONCHA | S. S. Isidro C. Concha |
| S24 | SAN MIGUEL - ALMACEN CENTRAL | S. S. Miguel A. Central |
| S25 | VILLA MARIA DEL TRIUNFO | S. V. M. Triunfo |
| S26 | CARABAYLLO | S. Carabayllo |
| S27 | EL NAZARENO - SJM | S. E. Nazareno SJM |
| S28 | PUEBLO LIBRE | S. P. Libre |
| S29 | SANTA EULALIA | S. S. Eulalia |
| S30 | MANCHAY I | S. Manchay I |
| S31 | MANCHAY II | S. Manchay II |
| S32 | SECT BARRIOS ALTOS | S. SECT B. Altos |

## 8. Tercera parte · correcciones del tareo (2026-12-07) · versión 0.6.0-F1.6d · rama `f1.6-correcciones`

**Qué se construyó** (respuestas del usuario: D123, D124 y D125)
- **Corregir un día (solo el administrador):** en el Tareo se pulsa el día de una persona, se elige qué pasó (trabajó con su sede y turno, falta, descanso, permiso, descanso médico, vacaciones o feriado libre) y se escribe el motivo. No cambia las horas de ingreso y salida. Solo días que ya terminaron.
- **Historial, sin cierre de mes:** cada corrección es un registro nuevo (vale la última) con quién, cuándo, qué figuraba antes y por qué. «Quitar la corrección» devuelve el día a lo que calcula el sistema. El día corregido lleva un lápiz (✎).
- **Aviso en el doble turno de apoyo:** si después del apoyo al agente le toca su turno propio, el sistema lo avisa al pedir y al autorizar; no lo bloquea.

**Filtro 1.** Seis filtros en verde (ejecución 47932799160, sobre la versión final del código): base de datos **416 de 416** (14 nuevas); Java 67 unitarias y 53 de integración (`TareoIT` ahora corrige, consulta el historial y quita una corrección); SpotBugs 0.

**Filtro 2.**

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Corregir y ver el historial exigen `TAREO_CORREGIR` (solo ADMIN) en la ruta, en el servicio y en la base. Probado: operador y supervisor reciben 403. |
| 3 | Inyección / XSS | OK. SQL con parámetros; el motivo se limpia en el servidor; la pantalla usa `textContent`. |
| 4 | Geocerca | NO APLICA. Una corrección no crea relevos ni toca ubicaciones ni horas. |
| 5 | Bitácora e historial | OK. Cada corrección deja un registro en la bitácora y otro en la tabla de correcciones, que es de solo agregar: ni la aplicación ni el dueño de la base pueden cambiarla o borrarla (probado). |
| 8 | Datos personales | OK. El motivo y el tipo exacto (permiso o descanso médico) solo los ve quien corrige; el operador y el supervisor ven solo el lápiz; en la bitácora la corrección va sin motivo y con «Permiso o descanso médico» (probado). |
| 10 | Casos límite | OK, con prueba: día de hoy (rechazado), «feriado libre» en un día que no es feriado, «trabajó» sin sede, corregir a lo que ya figura, quitar una corrección que no existe, motivo corto. Sin prueba automática propia: dos administradores corrigiendo el mismo día a la vez (se guardan las dos y vale la última). |
| 2, 6, 7, 9, 11, 12 | — | Sin cambios o no aplica (ninguna dependencia nueva; aún no hay Excel). |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 11 | Un día corregido a «trabajó» sin registro del sistema mostraba dos rayas donde irían las horas | Baja | `tareo.js` | Ahora dice «Trabajó», la sede y el lápiz | Corregido |
| 12 | Las horas extras de un doble turno no se corrigen desde el tareo (decisión D123: solo qué pasó ese día) | Media (funcional) | D123 | Si hiciera falta, se anula el registro en la bitácora (D33) o se define en otra parte | Informado |
| 13 | El aviso del doble turno seguido del turno propio no bloquea (decisión D125) | Informativo | D125 | Queda anotado en la bitácora cuando se autoriza así | Sin acción |

Sin hallazgos críticos ni altos. **Esta revisión no reemplaza una auditoría independiente; el sistema sigue sin estar listo para datos reales.**

**Prueba en la PC del usuario (17:15 a 17:25).** Instalada (migración V16 aplicada sobre los datos existentes).

| Prueba | Resultado |
|---|---|
| Los días terminados (hasta el 6) se pueden pulsar; el de hoy y los futuros, no | Bien |
| Formulario del 05/12 de un agente ficticio: dice cómo figura hoy, propone su sede y turno | Bien |
| Motivo corto | Rechazado; el formulario conserva lo escrito |
| Falta → Trabajó: el día pasa a trabajado con lápiz; totales: Trab. 1, Faltas 0 | Bien (hallazgo 11, corregido) |
| Al volver a abrir el día aparece el historial y la opción «Quitar la corrección» | Bien |
| Quitar la corrección: vuelve a FALTA; totales como antes | Bien |
| Bitácora: 2 registros «Tareo corregido», sin el motivo | Bien |

No se pudo probar en la PC: entrar como operador o supervisor (lo cubre `TareoIT`). Quedan en tu PC las dos correcciones de prueba en el historial de ese día (no se borran, por diseño).

## 9. Cuarta parte (primera mitad) · Excel del tareo (2026-12-07) · versión 0.6.0-F1.6e · rama `f1.6-excel`

**Qué se construyó** (D56, D42, D33, D126, D127). Botón **«Descargar Excel del mes»** en el Tareo, solo para el administrador. Un archivo `tareo-AAAA-MM.xlsx` con cinco hojas: Tareo (todo el personal con DNI, un código por día y los totales, con horas extras), Detalle (día por día con ingreso, salida, sede y correcciones), Dobles turnos, Cambios de sede y Leyenda. Falta la otra mitad: **importar** sedes y agentes desde Excel.

**Filtro 1.** Seis filtros en verde (ejecución 47935495019): base de datos 416 de 416; Java **70 unitarias** (3 nuevas, del generador de Excel) y 53 de integración (`TareoIT` descarga el Excel, lo abre y comprueba el contenido); SpotBugs 0. El archivo que produce el generador se abrió además con una librería de hojas de cálculo (openpyxl) para confirmar que es un Excel válido.

**Filtro 2.**

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. La descarga exige a la vez «Corregir la asistencia» y «Exportar» (solo el ADMIN los tiene juntos), en la ruta y en el servicio. Probado: operador y supervisor reciben 403. |
| 3 | Inyección | OK. **Sin fórmulas:** todo texto se guarda como texto aunque empiece con «=», «+», «-» o «@» (probado), se escapa y se le quitan los caracteres de control. Consultas con parámetros. |
| 5 | Bitácora | OK. Cada descarga deja «Excel del tareo descargado» con el mes, cuántas personas y quién. |
| 7 | Secretos | OK. El Excel no lleva usuarios, contraseñas ni datos de la consola. |
| 8 | Datos personales | OK con pendientes. El archivo lleva el DNI de todo el personal y el tipo exacto de cada día libre: por eso solo lo baja el administrador, la respuesta va con «no guardar en caché» y la pantalla y el propio archivo lo advierten. **Pendiente (legal):** una vez descargado, el archivo queda fuera del sistema; hace falta una regla interna de quién lo recibe y cuánto se conserva. |
| 11 | Dependencias | OK. Ninguna nueva (generador propio, D126). |
| 12 | Exportaciones | OK. Sin contraseñas ni datos que el rol no debe ver; el supervisor y el operador no exportan el tareo. |
| 2, 4, 6, 9, 10 | — | Sin cambios o no aplica. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 14 | Una prueba nueva buscaba «B2» en toda la hoja y lo encontraba en el panel fijo, no en una celda | Baja | `LibroExcelTest` | Se corrigió la prueba (el generador estaba bien) | Corregido |
| 15 | D10 decía «Apache POI»; se usó un generador propio para no sumar una dependencia grande | Informativo | D126 | Decisión anotada; para importar se evaluará una librería probada | Informado |
| 16 | El operador y el supervisor no pueden bajar ningún Excel del tareo | Media (funcional) | D127 | Confirmar con el usuario si lo necesitan y con qué datos | Pendiente |

Sin hallazgos críticos ni altos. **Esta revisión no reemplaza una auditoría independiente; el sistema sigue sin estar listo para datos reales.**

**Prueba en la PC del usuario (17:40).** Instalada. El botón aparece en el Tareo. Claude pidió el archivo de diciembre desde el navegador integrado y lo revisó por dentro, sin guardarlo en tu disco: 34 KB, cinco hojas, 148 personas en la hoja Tareo, 291 días en Detalle, un doble turno, un cambio de sede, DNI guardado como texto y ninguna fórmula. Esa revisión dejó un registro «Excel del tareo descargado» en la bitácora. **Falta que tú pulses el botón** y abras el archivo en Excel, porque Claude no descarga archivos a tu PC sin tu permiso.

## 10. Ajustes pedidos por el usuario (2026-12-07, 18:05) · versión 0.6.0-F1.6f

**Qué cambió**
- **El supervisor ve el tareo de todas las sedes, solo para mirar (D128).** No corrige, no ve el motivo de las correcciones, ve permiso y descanso médico juntos y no descarga el Excel.
- **Personas repetidas, marcadas (D129).** Si alguien aparece en dos filas (mismo DNI o mismo apellido y nombre), las dos llevan «Repetido» en la pantalla y «REPETIDO» en la columna «Aviso» del Excel.
- **Excel con todo el detalle (D130).** Ahora son siete hojas: se sumaron «Correcciones» (historial completo del mes) y «Coberturas» (pedidos de cobertura y dobles turnos de apoyo).

**Filtro 1.** Seis filtros en verde (ejecución 47941864598): base de datos 416 de 416; Java 70 unitarias y 53 de integración; SpotBugs 0. `TareoIT` comprueba ahora que un supervisor de otra zona ve a todo el personal pero no corrige ni descarga, que una persona registrada dos veces sale marcada en sus dos filas y en el Excel, y que la hoja «Correcciones» trae el historial completo.

**Filtro 2.**

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Ver el tareo: administrador, operador y supervisor, todas las sedes. Corregir, ver el historial y descargar el Excel: solo el administrador (probado: el supervisor recibe 403 en las tres). |
| 8 | Datos personales | OK. Para detectar repetidos el servidor compara los DNI, pero el DNI **no** sale en la pantalla ni en la respuesta que reciben el operador y el supervisor (probado). El supervisor de otra zona sigue sin ver el tipo exacto de día libre ni los motivos. Ampliar lo que ve el supervisor (antes su zona, ahora todas) es una decisión del usuario; conviene que la revisión legal la conozca. |
| 12 | Exportaciones | OK. Las hojas nuevas no llevan contraseñas ni usuarios de la consola; llevan nombres de quienes pidieron, autorizaron y corrigieron. |
| Resto | — | Sin cambios. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 17 | El pedido «el supervisor debe ver todas las sedes» puede referirse también a Sedes y relevos, Mapa y Bitácora, que siguen limitados a su zona | Media (funcional) | D128 | Se aplicó al tareo, que es donde se preguntó. Confirmar con el usuario antes de abrir el resto | Pendiente |
| 18 | No quedó claro si el operador o el supervisor deben poder descargar el Excel (lleva el DNI de todos) | Media (datos personales) | D130 | Se dejó solo para el administrador, que es lo más prudente. Confirmar | Pendiente |
| 19 | Dos personas distintas con el mismo apellido y nombre saldrían marcadas como «Repetido: mismo nombre» | Baja | D129 | Es un aviso para revisar, no bloquea nada | Aceptado |

Sin hallazgos críticos ni altos. **Esta revisión no reemplaza una auditoría independiente; el sistema sigue sin estar listo para datos reales.**

**Prueba en la PC del usuario (18:35).** Instalada. El tareo de diciembre carga con sus 148 personas y ninguna sale repetida (en tus datos no hay repetidos, así que la marca no se pudo ver en la PC: la comprueba la prueba automática). El Excel de diciembre ahora trae siete hojas. No se pudo probar en la PC la vista del supervisor (Claude no escribe contraseñas): la cubre la prueba automática y conviene que la pruebes tú entrando con un supervisor.

## 11. Cuarta parte (segunda mitad) · importar agentes desde Excel (2026-12-07) · versión 0.6.0-F1.6g · rama `f1.6-importar`

**Qué se construyó** (D131 a D133). En **Programación → Personal**, el administrador tiene «Importar agentes desde Excel»: descarga una plantilla, la sube llena y ve una **vista previa** fila por fila (nada se guarda). Al pulsar «Cargar», el sistema vuelve a revisar el mismo archivo y registra solo las filas nuevas y sin observaciones. Un agente que ya existe no se modifica; lo repetido se marca y no se carga. Importar **sedes** queda sin construir hasta que el usuario confirme que lo necesita (D133).

**Filtro 1.** Seis filtros en verde (ejecución 47946857061; ver el hallazgo 24 sobre una ejecución posterior que falló por la hora y pasó al repetirla): base de datos 416 de 416; Java **74 unitarias** (4 nuevas, del lector de Excel) y **54 de integración** (1 nueva: la importación completa); SpotBugs 0. El lector se probó además, fuera de los filtros, con un archivo hecho por otra herramienta (openpyxl).

**Filtro 2.**

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Plantilla, vista previa y carga exigen «Administrar personal» e «Importar» (solo ADMIN), en la ruta y en el servicio. Probado: el operador recibe 403 en las tres. Cada alta pasa además por los candados de la base de siempre. |
| 3 | Inyección / archivo ajeno | OK. El Excel subido se trata con desconfianza (D132): máximo 600 KB; tope de 12 MB al descomprimir (probado con una «bomba» de compresión); XML sin DTD ni entidades externas (probado con un intento de leer un archivo del servidor); máximo 500 filas y 30 columnas, 200 letras por celda; **se rechazan las fórmulas** (probado). Cada fila pasa por las mismas validaciones que el alta manual; SQL con parámetros; la vista previa se pinta con `textContent`. |
| 5 | Bitácora | OK. Una entrada «Agentes importados desde Excel» (archivo y cuántos) y una «Agente registrado» por cada agente, con el DNI recortado como siempre. El registro de importaciones guarda el nombre y la huella del archivo y los conteos, **sin datos personales**. |
| 8 | Datos personales | OK con pendientes. El archivo no se guarda en el servidor: se lee y se descarta. La vista previa muestra los DNI solo al administrador. **Pendiente:** cargar personal real exige antes el consentimiento, el despliegue con HTTPS y la revisión legal; la pantalla y el manual lo recuerdan. |
| 10 | Casos límite | OK, con prueba: DNI repetido dentro del archivo (ninguna de esas filas entra), mismo nombre con otro DNI, DNI ya registrado, DNI de un agente de baja, sede inexistente, DNI corto, DNI escrito como número (se completa el cero y se avisa), archivo distinto al revisado (rechazado), datos que cambiaron entre la vista previa y la carga (rechazado), repetir la carga (no duplica), archivo que no es Excel. Todo o nada: si una fila fallara al guardar, no entra ninguna. |
| 11 | Dependencias | OK. Ninguna nueva (lector propio). **Para la auditoría externa:** revisar el lector de Excel, que es código propio expuesto a archivos de fuera. |
| 2, 4, 6, 7, 9, 12 | — | Sin cambios o no aplica. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 20 | El lector de Excel es código propio que abre archivos ajenos | Media (seguridad) | `LectorExcel` | Límites y pruebas de ataque incluidos; solo lo usa el administrador con sesión. Pedir revisión en la auditoría externa | Para la auditoría |
| 21 | En la vista previa la zona del descansero sale en mayúsculas («CENTRO») | Baja | Vista previa | Solo estético | Aceptado |
| 22 | Dos personas distintas con el mismo nombre no se cargan por Excel (se marcan «Repetido») | Baja | D129 | Se registran a mano en Personal | Aceptado |
| 23 | No se importan sedes ni la programación | Media (funcional) | D133 | Confirmar con el usuario si las necesita | Pendiente |
| 24 | Dos pruebas automáticas antiguas (`RelevosIT`, retén y cambio de sede) fallan si se ejecutan justo en el minuto en que se abre la ventana de relevo (06:50 y 18:50, hora de Lima): usan una lectura «de hace un minuto», que a esa hora cae antes de la ventana. Pasó una vez el 2026-12-07 a las 18:50; al repetir la ejecución pasaron | Baja (pruebas; no afecta al sistema) | `RelevosIT` | Repetir la ejecución. Arreglo de fondo: que esas pruebas usen un reloj fijo | Pendiente |

Sin hallazgos críticos ni altos. **Esta revisión no reemplaza una auditoría independiente; el sistema sigue sin estar listo para datos reales.**

**Prueba en la PC del usuario (hacia las 18:45).** Instalada. Por la pantalla, con un Excel ficticio de 5 filas: la vista previa mostró 2 «Se cargará», 2 «Repetido» (mismo DNI en dos filas) y 1 «Con error» (sede S99), y antes de cargar no había nada guardado. «Cargar 2 agentes nuevos» pidió confirmación y registró a los dos (uno titular de S03 de día con descanso el domingo, otro descansero del Centro). La bitácora tiene la importación y las dos altas. Al terminar, Claude dio de baja a los dos agentes ficticios. No se probó en la PC el botón «Descargar plantilla» (Claude no descarga archivos a tu disco sin permiso): lo cubre la prueba automática.

## 12. Prueba del doble turno de apoyo en la PC del usuario (2026-12-07, 19:05)

Quedó pendiente en la sección 7 porque a media tarde nadie tenía validado el turno anterior. Con el turno de noche ya empezado, Claude la hizo por la pantalla, con la sesión del administrador y datos ficticios:

| Prueba | Resultado |
|---|---|
| S03 de noche: pide 2 agentes y no tiene a nadie programado → «Sin asignar», con el botón «Pedir cobertura…» | Bien |
| La lista trae dos grupos: «Cubren el turno completo» (73) y «En doble turno (salen del turno anterior)» (2: los que tenían validado su turno de día, cada uno con la sede de donde sale) | Bien |
| Al elegir a alguien de doble turno aparece el campo de horas extras | Bien |
| 13 horas | Rechazado («entre 1 y 12»); el formulario conserva lo escrito |
| 8 horas con motivo → «Doble turno por autorizar (8 h)» | Bien |
| **Aviso (D125):** a la agente se le programó antes un turno propio para la mañana siguiente; la lista dice «ojo: luego le toca su turno propio» y la tarjeta por autorizar avisa «Serían más de 24 horas seguidas» | Bien |
| Autorizar → la agente aparece pendiente en S03 de noche; a la sede le queda 1 puesto por asignar | Bien |
| Antes de llegar: el tareo **no** le cuenta horas extras | Bien |
| Lectura ficticia dentro de la geocerca y «Validar relevo» (a 46.9 m del punto) | Bien |
| Tareo del día 7: ingreso 16:24, salida 03:00 (fin de su turno + 8 h), «+8 h» con la sede de apoyo; totales: Dobles 1, Total días 2 | Bien |
| Bitácora: «Cobertura de puesto autorizada» con las horas, quién pidió y la nota «Autorizado con su turno propio a continuación» | Bien |

Al terminar, Claude quitó el turno del día siguiente que había programado solo para ver el aviso. Queda en tu PC el doble turno de prueba de esa agente ficticia en S03 (noche del 7).

## 13. El supervisor mira todo y no edita (D134) · 2026-12-08

**Qué cambió.** El supervisor ve las 32 sedes (las cuatro zonas) en el Mapa con los agentes, en Sedes y relevos, en Solicitudes y en el Tareo. Ya no edita geocercas ni puntos de acceso, ni en su zona (migración V17: se le quitó el permiso en la base). Sigue autorizando dobles turnos, cambios de sede y coberturas, solo en su zona.

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.6-supervisor` (commit `68a3656`). Base de datos: 417 de 417. Pruebas nuevas o cambiadas:

| Prueba | Qué comprueba |
|---|---|
| `MapaIT.verSoloSuZona` | El supervisor Sur recibe sedes de las cuatro zonas y puede abrir el historial de una sede de otra zona. |
| `MapaIT.editarYRestaurar`, `otraZona`, `sedesYPines` | El supervisor recibe «no permitido» (403) al cambiar una geocerca o un punto de acceso, también en su zona; el administrador sí puede. |
| `RelevosIT.permisosYZona` | Ve el tablero de las cuatro zonas, pero no valida relevos ni abre opciones de un relevo de otra zona. |
| `CoberturaIT` | Ve la solicitud de cobertura de otra zona, marcada como «no la puedes decidir», y el servidor le rechaza autorizarla o rechazarla. |
| `probar_bd.py` | La base rechaza (`GEOCERCA_SIN_PERMISO`) que un supervisor cambie una geocerca aunque alguien se salte la consola. |

**Revisión de seguridad (filtro 2), puntos que tocan este cambio.**

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 25 | El supervisor ahora ve la ubicación de agentes de las cuatro zonas (antes solo la suya). Es lo que pidió el usuario, pero amplía quién ve datos de ubicación. | Media (legal) | Tablero y Mapa | Cada consulta de ubicaciones sigue quedando registrada con quién la hizo. **Debe verlo quien haga la revisión legal (Ley 29733): que el aviso de consentimiento diga que los supervisores ven todas las zonas.** | Abierto (legal) |
| 26 | Las acciones (autorizar, rechazar, pedir cambio de sede) siguen comprobando la zona en el servidor; la consola solo oculta los botones. | — | `Puestos.verificarZona`, servicios de solicitudes y coberturas | Sin cambio; probado con 403. | OK |
| 27 | La Bitácora sigue limitada a la zona del supervisor. | Baja | `RelevosIT` (bitácora por zona) | Decisión pendiente del usuario: ¿también debe ver la bitácora de todas las zonas? | Pregunta |

**Prueba en la PC (09:15 aprox.).** Instalada la versión 0.6.0-F1.6h con `instalar.bat`. Con la sesión de administrador: Mapa 32 sedes de las cuatro zonas y el administrador sigue pudiendo editar; Sedes y relevos 32 sedes; Solicitudes y coberturas responden bien; historial de geocerca responde bien. **No probado en la PC:** entrar como supervisor (Claude no escribe contraseñas); lo cubren las pruebas automáticas y lo puede comprobar el usuario entrando con un usuario supervisor.

**Lo que falta.** La pestaña Programación (la semana) sigue siendo solo para administrador y operador: el supervisor ve al personal programado en Sedes y relevos (turno de hoy) y en el Tareo (mes completo).

Esta revisión no reemplaza una auditoría independiente. El sistema **no está listo para datos reales** de personal.

## 14. Cierre de la F1.6: programación y bitácora del supervisor, importar sedes (D136 a D138) · 2026-12-08

**Qué cambió.**

- **El supervisor ve la programación** (D136): en Programación ve «Semana» y «Descanseros» de todas las sedes, sin poder cambiar nada. No ve Personal (DNI, celulares). El permiso y el descanso médico le llegan juntos («P/M») y sin motivos. Permiso nuevo `PROGRAMACION_VER` (migración V18).
- **Bitácora del supervisor** (D137): ve los registros de las sedes de todas las zonas; no ve los registros de administración (los que no son de ninguna sede).
- **Importar sedes desde Excel** (D138): en la pestaña Mapa, solo el administrador. Plantilla, vista previa que no guarda nada y creación de las sedes nuevas.

**Pruebas automáticas (filtro 1).** Los seis filtros en verde en la rama `f1.6-cierre` (commit `0a92470`). Base de datos: 418 de 418.

| Prueba | Qué comprueba |
|---|---|
| `ProgramacionIT.soloElAdministrador` | El supervisor puede leer Semana y Descanseros; no puede armar la semana, cambiar un día, repartir descanseros ni ver o cambiar la semana de los supervisores (403). Operador y televisor siguen sin ver nada (403). |
| `ProgramacionIT.semanaCompleta` | A un agente con descanso médico, el supervisor lo ve como `PERMISO_O_MEDICO`; ningún día le llega como editable; ningún motivo; la respuesta no trae «DESCANSO_MEDICO», DNI ni celular; ve sedes de las cuatro zonas; su intento de cambiar un día se rechaza y el dato no cambia. |
| `RelevosIT.bitacora` | El supervisor Sur ve una nota de una sede del Norte; no ve una nota sin sede; el operador ve las dos. |
| `MapaIT.importarSedesDesdeExcel` | Plantilla, vista previa y carga solo para el administrador (supervisor y operador: 403). Diez filas: 2 nuevas, 2 repetidas, 1 ya registrada, 5 con error (zona desconocida, sin punto, punto fuera de Lima, radio fuera de rango, texto en lugar de número). La vista previa no guarda. Cargar exige el mismo archivo y la misma cuenta. Coma decimal aceptada y radio por defecto de 80 m. Queda en `importacion` y en la bitácora. Repetir la carga no duplica. |
| `probar_bd.py` | El permiso `PROGRAMACION_VER` lo tienen solo ADMIN y SUPERVISOR. |

**Revisión de seguridad (filtro 2).**

| # | Punto | Resultado |
|---|---|---|
| 1 | Permisos en servidor | OK. Cada ruta de programación lleva su permiso: leer (`PROGRAMACION_VER` o `ASIGNACIONES_EDITAR`), cambiar (solo `ASIGNACIONES_EDITAR`). Importar sedes exige `SEDES_GESTIONAR` e `IMPORTAR` en la ruta y otra vez en el servicio. |
| 2 | Autenticación | NO APLICA (sin cambios). |
| 3 | Inyección | OK. Consultas con parámetros; los textos del Excel pasan por `TextoSeguro` y la consola los muestra con `textContent`. El lector de Excel rechaza fórmulas. |
| 4 | Geocerca | OK. El punto de una sede importada pasa por las mismas reglas que «Nueva sede» (dentro de Lima, radio de 40 a 300 m). No se toca ninguna ubicación de agentes. |
| 5 | Bitácora | OK. Solo lectura para el supervisor; cada sede creada deja `SEDE_CREADA` y la carga deja `SEDES_IMPORTADAS`. |
| 6 | Excepciones | NO APLICA. |
| 7 | Secretos | OK (filtro de secretos en verde). |
| 8 | Datos personales | OK con observación (hallazgos 25 y 28). |
| 9 | Transporte y respaldo | NO APLICA (F1.9). |
| 10 | Casos límite | OK. Archivo que no es Excel, archivo distinto al revisado, datos que cambiaron entre la vista previa y la carga, nombre repetido con otras mayúsculas o tildes. |
| 11 | Dependencias | OK (sin dependencias nuevas). |
| 12 | Exportaciones | OK. La plantilla de sedes no lleva datos de personas. |

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 28 | El supervisor ahora ve los días libres de todo el personal (programación de todas las sedes). | Media (legal) | Programación → Semana | El servidor no le distingue permiso de descanso médico ni le envía motivos. **Debe verlo quien haga la revisión legal** junto con el hallazgo 25. | Abierto (legal) |
| 29 | D137 se tomó de un «sí a todo» a una pregunta de dos opciones. | Baja | Bitácora | Se construyó «todas las zonas»; si el usuario quería «solo su zona», se devuelve. | Por confirmar |
| 30 | Una sede importada nace sin agentes pedidos por turno. | Baja | Mapa / Programación | El mensaje de la carga y el manual lo dicen: definirlos en Programación → Agentes por sede. | Aceptado |

**Prueba en la PC (09:55 aprox.).** Instalada la versión 0.6.0-F1.6i con `instalar.bat`, con la sesión de administrador:

- Mapa: aparece «Importar sedes desde Excel». La plantilla se genera bien. Vista previa con un archivo ficticio de 6 filas: 2 «Se cargará», 2 repetidas, 2 con error (zona «Oeste»; latitud y longitud cambiadas), con el botón «Crear 2 sedes nuevas». **No se pulsó «Crear»**: se descartó la vista previa y el mapa sigue con sus 32 sedes (no quedaron sedes de prueba).
- Programación: el administrador sigue viendo las seis secciones y puede editar la semana (148 personas).
- Bitácora: el administrador sigue viendo registros con sede y sin sede.
- **No probado en la PC:** entrar como supervisor (Claude no escribe contraseñas). Lo cubren las pruebas automáticas; el usuario puede comprobarlo entrando con un usuario supervisor.

Esta revisión no reemplaza una auditoría independiente. El sistema **no está listo para datos reales** de personal.
