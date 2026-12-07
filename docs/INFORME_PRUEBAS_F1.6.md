# Informe de pruebas · F1.6 (primera y segunda parte): tareo de asistencia y cobertura de puestos sin asignar

Fecha: 2026-12-07 · Rama `f1.6-tareo` · Versión 0.6.0-F1.6b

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

Seis filtros de GitHub en verde (ejecución 47921036158; ver la nota al final de esta sección):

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

Nota: después de esa ejecución se hizo un ajuste pequeño de pantalla (hallazgo 5) y este informe; la ejecución final se anota en `DECISIONES.md`.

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
