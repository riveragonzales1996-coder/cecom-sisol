# Informe de falla: no aparece «Reportar mi llegada» y no se ve la ubicación (2026-12-21)

Reporte de campo del usuario, atendido el lunes 21/12/2026 por la noche (hora de Lima). Lectura de código y comprobaciones de solo lectura sobre las rutas públicas del servidor. **No se entró a la consola ni a la base de datos del servidor real**: lo que depende de los datos va marcado como «sin confirmar».

## 1. Qué se reportó

- «La app no deja registrar su asistencia a los agentes y su ubicación no se muestra en centro de control.»
- Detalle que dio después: «no aparece Reportar mi llegada a ningún agente, les pasa a todos».
- No se sabe todavía: desde qué día y hora, a qué hora intentaron marcar, ni qué dice la tarjeta «Tu turno» en el celular de un agente.

**Severidad: alta.** Una función principal (la llegada y el seguimiento del turno) no sirve para ningún agente.

## 2. Qué se comprobó (hechos)

| Comprobación | Resultado |
|---|---|
| El servidor responde (`/actuator/health`, `/estado-servidor`) | Sí: «UP» y «CECOM-OK», antes y después de instalar |
| Versión instalada **antes** (huella de `/js/comun.js` comparada con el repositorio) | La del 17/12 (378e383, base V38). Lo aprobado el 19/12 **no estaba instalado** |
| App que repartía la página de descarga **antes** | 0.6.9 |
| Versión instalada **después** (21/12, 21:44) | `main` (fea4f6d): la huella de la consola coincide con `main` |
| App que reparte la página de descarga **después** | 0.6.12 (la misma huella que la publicada en `apk-pruebas`) |
| Versión mínima que el servidor exige a la app | 1, en las dos versiones: no deja fuera a ninguna app |
| Falla de infraestructura (servidor caído, disco, certificado) | Descartada: el servidor y la página de ingreso responden |

## 3. Diagnóstico

Seis análisis independientes del código (lo instalado, lo nuevo y las mezclas de versiones) coinciden en tres causas generales, y una segunda pasada intentó refutar cada una leyendo el código: de 46 puntos revisados, 16 quedaron confirmados en el código, 29 son ciertos en el código pero dependen de datos del servidor que no se pudieron ver, y 1 quedó refutado (que las migraciones V39 o V40 pudieran impedir el arranque del servidor). Cuál de las causas ocurrió el 21/12 depende de esos datos.

| # | Causa | Explica la llegada | Explica la ubicación | Estado |
|---|---|---|---|---|
| A | **La semana no está programada.** La programación se arma a mano, semana por semana («Programar la semana automáticamente…»); no hay ninguna tarea que la arme sola. El lunes 21/12 empezó una semana nueva. Sin turno programado el servidor responde a la app «sin turno», la app no muestra el botón, el servidor descarta las ubicaciones («fuera de turno») y el mapa parte de los turnos programados, así que sale vacío | Sí | Sí | Mecanismo confirmado en el código. **Que la semana esté vacía: sin confirmar** (hay que mirar Programación → Semana). Es la causa más probable porque es la única que explica las dos quejas, para todos, con el servidor sano |
| B | **Los puestos del turno no se creaban solos (D264, hallazgo 195).** En la versión del 17/12 los puestos solo nacían al abrir «Sedes y relevos» en la consola; sin puesto, la app esconde «Reportar mi llegada» | Sí | No: el mapa no depende de los puestos | Confirmado en el código de la versión vieja. **Corregido con la instalación del 21/12** (el servidor los crea solo, cada 30 segundos, desde una hora y cuarto antes del turno) |
| C | **Demasiado temprano con la app 0.6.9.** La app vieja no muestra el botón ni envía ubicación hasta 10 minutos antes del turno (06:50 y 18:50). Algunas sedes se relevan a las 06:00 o 06:30 (D265) | Sí | Sí, hasta las 06:50 / 18:50 | Confirmado en el código. El servidor nuevo ya lo permite desde una hora antes, pero **solo con la app 0.6.12** en el celular de quien entra |

Qué vería cada uno, para distinguirlas:

- **Causa A:** en el celular, la tarjeta «Tu turno» dice «No tienes turnos programados por ahora. Si crees que es un error, consulta con la base.» En la consola, Programación → Semana muestra celdas «—» y el aviso «En esta semana hay N días de titulares sin programar»; el Mapa dice «Agentes del turno en el mapa: 0».
- **Causa B:** en el celular, la tarjeta «Tu turno de ahora» sí muestra la sede y el horario, pero falta el botón. El agente sí aparece en el mapa.
- **Causa C:** igual que B, pero solo antes de las 06:50 o de las 18:50; a esa hora el botón aparece solo.

Causas que afectan **a un celular, no a todos** (ciertas en el código, por eso no explican una falla general): la ubicación no sale del celular (permiso de ubicación precisa, GPS apagado, app cerrada por el ahorro de batería, sin datos); el aviso de uso de la ubicación sin aceptar; el celular perdió su registro (por desinstalar la app o por 60 días sin uso); y una lectura con la hora del celular adelantada que tapaba a las reales en el mapa (hallazgo 151, corregido en lo instalado el 21/12).

**Con el servidor nuevo y la app 0.6.9**, mientras los agentes no instalen la 0.6.12: desde una hora y cuarto antes del turno la tarjeta dice «Tu llegada todavía no está registrada.» pero **sin botón** hasta 10 minutos antes (06:50 y 18:50); no es una falla nueva. Desde ese momento, con la app abierta y el agente dentro de la geocerca, la llegada se registra sola al llegar su ubicación. Pasar de la 0.6.9 a la 0.6.12 instalando encima no pide activar de nuevo.

Descartado en el código: la versión mínima de la app, los interruptores de Configuración, el borrado de datos por retención, la confirmación previa de asistencia, y que la app nueva con el servidor viejo (o al revés) rompa la llegada o la ubicación.

## 4. Qué se hizo

1. **Instalación de `main` en el servidor**, pedida por el usuario («instala todo el servidor desde el main»). La ejecutó el usuario en Cloud Shell; terminó en «FIN OK». Verificado desde fuera a las 21:44: consola de `main`, app 0.6.12 en la página de descarga, servidor sano. Con esto quedan instalados la revisión integral (V39), los puestos automáticos (D264) y la llegada desde una hora antes (D265, V40).
2. **Instrucciones al usuario** para revisar y, si hace falta, programar la semana del 21 al 27/12.
3. No se cambió ningún dato ni ninguna ubicación, y no se tocó el código.

## 5. Qué falta

Lo que le toca al usuario:

1. **Mirar Programación → Semana** (21 al 27/12) y decir qué ve. Si está sin programar: «Programar la semana automáticamente…» (el viernes 25 es feriado: hay que elegir si ese día todos trabajan o todos quedan libres).
2. **El turno en curso no lo llena el botón automático.** Queda sin seguimiento hasta el turno siguiente, salvo que se ponga a mano a cada agente tocando su celda de ese día (el sistema lo permite para un turno que ya empezó).
3. **Probar la app 0.6.12 en un celular real** (nunca se probó en uno) y después pedir a los agentes que la instalen **encima** de la que tienen, sin desinstalar, desde la página de descarga.
4. **Comprobar el relevo siguiente** (06:00 a 07:00): que aparece el botón y que los agentes salen en el mapa.

Lo que le toca a Claude, con el visto bueno del usuario:

5. **App 0.6.13** (D267, hallazgos 201 a 207: cinco fallas de la emergencia de la app y una de la consola), en la rama `llegada-una-hora-antes`. Su filtro de GitHub del 21/12 falló por una **falsa alarma**: la prueba que busca contraseñas escritas en el código confundió una variable llamada `clave` (`operacion.js`, línea 409) con una clave real. **Hecho el 22/12:** se cambió el nombre de la variable y se fijó Tomcat 11.0.29, que el filtro de seguridad marcaba por una vulnerabilidad publicada (el sistema no usa la pieza afectada); los 9 filtros quedaron en verde en 2b8e6ca. Falta: visto bueno, pasar a `main` e instalar.
6. **Confirmar la causa con datos** si el usuario lo pide: tres consultas de solo lectura en el servidor (cuántos turnos hay programados por día, cuándo se armó cada semana y cuántas ubicaciones entraron).

## 6. Hallazgos nuevos

| # | Hallazgo | Severidad | Corrección propuesta | Estado |
|---|---|---|---|---|
| 208 | Si la semana no se programa, ningún agente puede marcar su llegada ni aparece en el mapa, y **la consola no lo avisa**: solo se ve entrando a Programación → Semana | Alta | Aviso en «Inicio» de los turnos sin nadie programado: el turno en curso, el siguiente y, hasta 3 días antes, los que falta programar. La semana no se programa sola | Corregido el 30/12 (D283) |
| 209 | Lo aprobado el 19/12 estuvo dos días sin instalar y nada lo mostraba: la consola no dice qué versión corre el servidor | Media | Configuración muestra la versión instalada: el último pull request que incluye y cuándo se instaló | Corregido el 30/12 (D284) |
| 210 | El comando de actualización tomaba el correo del historial de Cloud Shell con una búsqueda frágil: el 21/12 devolvió un texto que no era un correo y el instalador se detuvo (sin cambiar nada) | Baja | Búsqueda estricta de un correo después del dominio y, si no hay, la cuenta de Google de Cloud Shell | Corregido en `docs/TRASPASO.md` |

## 7. Cómo repetir la prueba

1. En la consola, Programación → Semana: la semana en curso no debe mostrar el aviso de días sin programar.
2. En el celular de un agente con turno hoy, abrir la app: la tarjeta «Tu turno» muestra su sede y su horario.
3. Desde una hora antes del turno con la app 0.6.12 (o desde 10 minutos antes con la 0.6.9) aparece «Reportar mi llegada». Ya no hace falta abrir «Sedes y relevos».
4. Dentro de la geocerca, tocar el botón: la llegada queda registrada.
5. En la consola, Mapa: el agente aparece y el contador «Agentes del turno en el mapa» sube.

Si en el paso 2 la tarjeta dice «No tienes turnos programados por ahora», el problema es la programación de ese agente, no la app.

## 8. Lo que no se pudo comprobar

- Qué había en la base el 21/12 (turnos programados, puestos, ubicaciones recibidas) y, por tanto, cuál de las tres causas ocurrió.
- La versión exacta de la base después de instalar: el sistema arrancó con el código nuevo, que no arranca si sus migraciones fallan, pero no se consultó la base.
- La app 0.6.12 en un celular real.
- Las causas por celular de la sección 3: hacen falta los datos de cada agente.
