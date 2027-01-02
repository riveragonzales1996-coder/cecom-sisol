# Manual de uso · Centro de Control CECOM SISOL

Este manual crece con el sistema: cada fase terminada y verificada agrega su capítulo.
**Versión del sistema: 0.2.0 (fase F1.2).** Hoy cubre: instalar, ingresar, cambiar la clave y administrar usuarios.
Las pantallas de operación (relevos, mapa, programación, tareo, reportes, ocurrencias) y la app del agente todavía no existen en el sistema real; llegarán con sus capítulos.

> **Importante:** esta instalación es de prueba. No registres datos reales de personas hasta que el sistema esté completo, auditado y con visto bueno legal.

---

## 1. Qué necesitas

- Una computadora con Windows 10 u 11 y al menos 8 GB de memoria.
- **Docker Desktop** instalado y encendido (abajo a la izquierda debe decir «Engine running»).
- La carpeta del proyecto en `C:\cecom-sisol` (descomprime ahí el ZIP de instalación o clónala con GitHub Desktop).

## 2. Instalar y encender

1. Abre Docker Desktop y espera a que diga **Engine running**.
2. Abre la carpeta `C:\cecom-sisol` y haz **doble clic en `instalar.bat`**.
   - Si Windows muestra «Windows protegió su PC»: *Más información* → *Ejecutar de todas formas*.
3. Espera. La primera vez tarda de 5 a 15 minutos. La ventana avisa cada paso (1/4 a 4/4).
4. Al final verás **INSTALACIÓN CORRECTA** y tres datos que debes anotar:
   - la dirección: `http://localhost:8080`
   - el usuario del primer administrador: `admin.cecom`
   - su **clave temporal** (16 letras y números).
5. Si dice **NO SE PUDO INSTALAR**, copia el texto de la ventana (nunca el archivo `.env`) y envíaselo a quien te da soporte.

Para **apagar**: doble clic en `apagar.bat`. Los datos se conservan.
Para **encender de nuevo**: otra vez `instalar.bat`. No crea claves nuevas ni borra nada.
Para **borrar todo y empezar de cero** (solo en pruebas): abre PowerShell en la carpeta, escribe `docker compose down -v`, borra el archivo `.env` y vuelve a instalar.

El archivo `.env` guarda las claves internas del sistema. No lo envíes a nadie ni lo subas a internet. Guarda una copia en tu gestor de contraseñas.

## 3. Ingresar por primera vez

1. Abre el navegador (Chrome, Edge o Firefox) y entra a `http://localhost:8080`. Verás la pantalla **Ingresar**.
2. Escribe el usuario `admin.cecom` y la clave temporal que mostró el instalador. Pulsa **Ingresar**.
3. El sistema te lleva a **Cambiar mi clave**. Con una clave temporal no se puede hacer nada más hasta cambiarla.
4. Escribe la clave temporal en «Clave actual» y tu clave nueva dos veces. Pulsa **Guardar clave**.
5. Aparece el menú completo. Ya estás dentro.

Reglas de una clave propia:
- Mínimo **12 caracteres**. Una frase larga que recuerdes es mejor que una clave corta y complicada.
- No puede contener tu nombre de usuario ni ser muy repetitiva (por ejemplo, «aaaaaaaaaaaa»).
- Debe ser distinta de la que tenías.

## 4. La pantalla principal

- **Arriba** se ve la hora del servidor en Lima, el turno en curso, tu usuario y tu rol.
- **Menú:** «Inicio», «Sedes y relevos», «Solicitudes», «Bitácora», «Usuarios» (solo el administrador), «Simulador» (solo en la PC de pruebas) y «Mi clave». Cada persona ve solo lo que su rol permite.
- Al entrar se abre **Inicio**, con el **muro**: lo que mandan los agentes (D231).
- **Salir:** cierra tu sesión. Úsalo siempre al terminar, sobre todo en una computadora compartida.

La sesión **no se cierra sola** (D215): sigue abierta aunque cierres el navegador o reinicies la PC. Se cierra solo con «Salir» o si el administrador te bloquea o da de baja. Por eso, **si te alejas de la PC, bloquéala con la tecla Windows + L**: cualquiera que se siente frente a ella entra con tu usuario.

### 4.1 El muro de Inicio (lo que mandan los agentes)

Funciona como un grupo de mensajes: **lo más nuevo, arriba**, y se actualiza solo cada 15 segundos.

- **Turnos sin nadie programado (D283):** si hace falta, sale un recuadro arriba de todo. A quien no está programado no le sale «Reportar mi llegada» ni aparece en el Mapa.
  - **Ahora y el turno siguiente:** dice cuántas sedes no tienen a nadie y cuáles son (las primeras 8). El recuadro es **ámbar** si faltan algunas sedes, y **rojo** si falta programar el turno: no hay nadie en ninguna, o falta en la mitad o más de las sedes que tienen titular en ese turno. Si no son todas, una sede vacía cuyos titulares ya tienen algo puesto ese día (día libre, retén u otra sede) se avisa, pero no cuenta para esa mitad.
  - **Más adelante:** avisa hasta 3 días antes, y solo si falta programar el turno (la misma cuenta del rojo). El lunes sin programar se ve desde el viernes.
  - **Cómo se quita:** si falta programar la semana, el administrador la programa en Programación → Semana (sección 7.2.1). «Programar la semana automáticamente…» no toca un turno que ya empezó o está a 10 minutos de empezar: ahí se toca el día de cada agente. Si el titular está libre o la sede no tiene titular, el administrador pone un descansero en Programación → Descanseros (7.2.2). El recuadro se quita solo.
  - **Si es el turno en curso, no hace falta esperar al administrador:** el operador abre la sede en «Sedes y relevos» y pulsa «Pedir cobertura…», y la autoriza el supervisor de la zona o el administrador (7.2.5). En los últimos 10 minutos de un turno, «Sedes y relevos» ya muestra el siguiente.
  - **No cuenta el retén**, porque es de toda la zona. Si es feriado, lo dice. Si el feriado se dejó **libre para todos** y nadie trabaja, no se avisa. Si después quitas ese feriado de la lista, vuelve a avisar: ese día se trabaja. Prográmalo tocando el día de cada agente en la Semana: «Programar la semana automáticamente…» no lo hace, porque les quedó puesto «Feriado libre».
- **Cada tarjeta es un mensaje** de un agente: la **sede en grande** (por ejemplo, «S. Mirones») con el color de su zona (Norte azul, Sur verde, Este naranja, Centro morado), el código de la sede, la hora, el agente y lo que escribió.
- **Ocurrencias:** con sus **fotos a la vista**. Toca una foto para verla en grande (Esc o «Cerrar» para volver). Las fotos las abren el administrador, el operador y los supervisores (D155); cada vez que se abren queda en la bitácora, como en la pestaña Ocurrencias. Con «Atender…» se responde desde el mismo muro.
- **Emergencias:** en rojo. Se atienden en el aviso rojo de arriba, como siempre.
- **Reportes de ronda:** a la derecha, uno por línea (✓ reportó, ✗ no válido y por qué).
- **Lo que llegó hace menos de 2 minutos** se marca con un borde amarillo y la etiqueta «Nuevo».
- **Filtros:** zona, sede y qué mostrar (ocurrencias, emergencias, reportes de ronda).
- Muestra las **últimas 24 horas** y, además, cualquier ocurrencia o emergencia que siga sin atender.

**Franja roja «Sin conexión con el servidor desde las HH:mm»:** esta computadora no logra hablar con el servidor. Lo que se ve puede ser viejo, también las alertas y las emergencias: revisa el internet y, si hace falta, llama a las sedes. La franja se quita sola cuando la conexión vuelve.

## 5. Cambiar tu clave cuando quieras

1. Menú → **Mi clave**.
2. Escribe tu clave actual y la nueva dos veces.
3. **Guardar clave**. Si tenías el sistema abierto en otra computadora, esa otra sesión se cierra.

## 6. Administrar usuarios (solo el administrador)

Menú → **Usuarios**. Aquí se crean las cuentas de quienes entran a la consola.

### 6.1 Crear un usuario

1. **Usuario:** de 3 a 40 letras minúsculas, números, punto o guion. Recomendado: `nombre.apellido` (por ejemplo `maria.rios`).
2. **Nombre completo** de la persona.
3. **Rol** (ver tabla de abajo). Si eliges **Supervisor**, aparece **Zona**: es obligatoria.
4. Pulsa **Crear usuario**.
5. Aparece un recuadro amarillo con la **clave temporal**. Se muestra **una sola vez**: el sistema no la guarda legible y nadie puede volver a verla.
6. Entrégale la clave a la persona, en persona o por teléfono. Vence en **60 minutos** y deberá cambiarla al ingresar.
7. Pulsa **Ya la entregué: ocultar**.

Si la clave venció o se perdió, usa **Clave temporal** (6.3) para crear otra.

| Rol | Para quién | Qué puede hacer hoy |
|---|---|---|
| Administrador | Responsable del sistema | Todo, incluida la administración de usuarios |
| Operador | Personal de la base central | Entrar y cambiar su clave (sus pantallas llegan en las próximas fases) |
| Supervisor | Supervisor de una zona | Entrar y cambiar su clave; verá solo su zona |
| Pantalla | El televisor de la sala | Entrar; solo mostrará el modo televisor |

Los agentes de vigilancia no entran a la consola: usarán la app Android.

### 6.2 Bloquear y desbloquear

- **Bloquear:** la persona no puede ingresar y, si estaba dentro, **su sesión se cierra en ese momento**. Úsalo ante una sospecha o una salida temporal.
- **Desbloquear:** le devuelve el acceso. También sirve para quien quedó «Bloqueado por intentos» y no quiere esperar los 15 minutos.

### 6.3 Clave temporal

Crea una clave nueva de un solo uso para quien olvidó la suya. La clave anterior deja de servir y sus sesiones se cierran. El sistema la muestra una sola vez, igual que al crear el usuario.

### 6.4 Cambiar rol o zona

En la fila de la persona, elige el rol (y las zonas si es supervisor) y pulsa **Guardar rol**. La persona debe volver a ingresar.

**Supervisores con varias zonas (D217).** Un supervisor puede tener una o varias zonas: marca sus casillas. Al **supervisor de noche** márcale **las cuatro**; a los de día, las que se reparten. Autoriza dobles turnos, cambios de sede y coberturas en todas sus zonas. Ve siempre todas las sedes y todo el personal.

### 6.5 Dar de baja

Para quien ya no trabajará con el sistema. No podrá ingresar nunca más con esa cuenta. **Nada se borra:** su historial y sus registros en la bitácora se conservan.

### 6.6 Lo que el sistema no te deja hacer (a propósito)

- Bloquearte, darte de baja o quitarte el rol de administrador a ti mismo.
- Dejar al sistema sin ningún administrador activo.
- Crear un supervisor sin zona, o dos usuarios con el mismo nombre.

### 6.7 Estados que verás en la lista

| Estado | Significa |
|---|---|
| Activo | Puede ingresar |
| Clave temporal pendiente | Aún no ha entrado a cambiar su clave temporal |
| Bloqueado por intentos | Falló la clave 5 veces; se libera solo a los 15 minutos o con «Desbloquear» |
| Bloqueado | Lo bloqueó un administrador |
| De baja | Cuenta cerrada; se conserva solo como historial |

## 7. Sedes y relevos

Cada tarjeta es una sede del turno. El estado va escrito (no solo con color):

| Estado | Qué significa |
|---|---|
| **Cubierta** | Todos sus puestos ya tienen a su agente (validado o cubierto) |
| **Parcial** | Algunos puestos listos, otros no (antes de los +21 minutos) |
| **Pendiente** | Ningún puesto listo todavía (antes de los +21 minutos) |
| **Sin relevo** | Pasaron 21 minutos del inicio del turno y falta al menos un puesto |

Arriba ves el turno, la **fase** (1 normal hasta +10 min, 2 ámbar hasta +20, 3 sin relevo desde +21) y la hora del servidor. La pantalla se actualiza sola cada 20 segundos. Puedes filtrar por zona o ver otro turno con su fecha. Los puestos de cada turno los crea el servidor solo, desde una hora y cuarto antes: no hace falta tener esta pantalla abierta para que los agentes marquen su llegada (D264, D265).

**Relevos temprano (D265).** La llegada se puede marcar desde **una hora antes** del turno: a las 06:00 para el de las 07:00 y a las 18:00 para el de las 19:00. Esta pantalla pasa sola al turno nuevo 10 minutos antes de que empiece. Para ver antes quién ya llegó, elige la fecha y el turno en «Otro turno» y pulsa **«Ver ese turno»**.

Pulsa una sede para ver sus puestos. En cada puesto:

- **La línea «Celular:»** dice cómo ve el sistema al agente: en puesto, en tránsito, fuera de rango, sin señal o **«en el borde o imprecisa: por confirmar»**, con la distancia al punto, la precisión y hace cuántos minutos se tomó. Igual que en el Mapa (7.1), el estado sale de su **última ubicación confiable**; si después llegó una imprecisa, la línea lo dice («su lectura más nueva… es imprecisa y no cambia su estado»). «En tránsito» y «fuera de rango» aparecen solo cuando es seguro que está fuera. «Por confirmar» quiere decir que la ubicación no alcanza para saberlo: no es «en su puesto», y con ella **la llegada puede no validarse**.
- **Validar relevo** (operador): el servidor toma la última ubicación del celular del agente (de los últimos 5 minutos y con buena precisión) y mide la distancia al punto de la sede. Si está dentro de la geocerca, queda validado. Si no, te dice a cuántos metros está.
- **Excepción con motivo** (operador): solo si el agente está fuera de la geocerca. Escribe por qué validas igual (mínimo 10 letras). Queda en la bitácora.
- **Pedir doble turno** (operador): elige al agente que sale de esa sede y las horas extras (1 a 12). Debe autorizarlo el **supervisor de la zona** (o el administrador). **Autorizarlo tampoco cubre el puesto (D273):** queda «Doble turno autorizado: falta que marque» y sigue pendiente hasta que el agente toque **«Reportar mi llegada»** en su celular, dentro de la sede. El servidor comprueba la geocerca; recién ahí el puesto sale cubierto y las horas extras entran al tareo.
  - **Tiene que tocar el botón.** Estar en la sede con el celular enviando no basta: eso no dice que se queda. El operador no puede marcar por él, salvo que esté marcado «No tiene celular» (7.0). **El botón le sale recién cuando empieza el turno** (por ejemplo, a las 07:00): si lo autorizas antes, dile que no se vaya sin tocarlo. En la lista, «SIN APP: no podrá marcar» señala a quien no tiene su celular registrado. **Si después le toca su propio turno** (por ejemplo, a las 19:00), el botón le sale solo hasta dos horas antes (17:00): la tarjeta lo dice y, pasada esa hora, el sistema ya no deja pedirlo ni autorizarlo. Mientras no marque, no sale en el Mapa ni se le piden reportes de ronda.
  - **Si no se queda,** cubre el puesto con otro (otro doble turno, un retén o un cambio de sede) sin esperar nada: lo cubre el primero que llega y la autorización sin usar queda sin efecto. También puedes pulsar **Retirar doble turno**: lo hace quien lo pidió o quien puede autorizarlo.
  - **Las horas** se cuentan desde que empezó el turno, aunque marque más tarde. Con 4 horas en el turno de las 07:00, cubre hasta las 11:00. Si ese agente ya dobló en otro puesto en ese mismo turno, sus horas nuevas se cuentan desde que las pides: no se le pagan dos veces las mismas. **Si la sede se releva a las 18:00 (o a las 06:00), pide 12 horas, no 11:** el agente queda libre cuando llega su relevo; con 11, el puesto vuelve a pendiente a las 18:00.
  - **Al terminar sus horas,** si el turno sigue, el puesto vuelve solo a **pendiente** en menos de un minuto. La tarjeta dice quién dobló y de qué hora a qué hora. Se puede cubrir otra vez, también con la misma persona, o validar al titular si llega tarde. Si pides otro doble turno, sus horas se cuentan desde que lo pides y la pantalla propone como máximo las que le quedan al turno. Lo que ya hizo el primero no se pierde. Una solicitud para ese puesto que seguía pendiente cuando el primero marcó queda sin efecto: pídela otra vez.
  - Si el administrador anula en la bitácora el registro «Doble turno autorizado», sus horas no suman en el tareo y, si el turno sigue, el puesto vuelve a pendiente. La tarjeta lo dice.
- **Enviar retén** (operador): elige un retén de la misma zona. Si la lista dice «NO TIENE CELULAR», no se puede enviar: nadie podría confirmar su llegada. El puesto **todavía no** queda cubierto: dice «Retén en camino». Cuando su celular reporte desde dentro de la geocerca, pulsa **Confirmar llegada** y el puesto queda cubierto. Si el retén ya no va, pulsa **Cancelar envío del retén** y escribe el motivo: el retén vuelve a estar disponible. Si antes llega el titular, valídalo: el retén queda libre solo.
- **Pedir cambio de sede** (operador o supervisor): elige a un agente ya validado en otra sede de la zona que se quede con al menos otro agente, y escribe el motivo. Lo autoriza el **administrador o el supervisor de la zona** (puede ser quien lo pidió: la bitácora guarda a los dos). El puesto queda cubierto cuando el servidor confirma su llegada: pulsa **Confirmar llegada** cuando su app esté en la sede. Si antes llega el titular, valídalo: el agente en apoyo vuelve a su sede. A quien está marcado «No tiene celular» no se le puede pedir: para moverlo, el administrador usa «Cambio de sede por fuerza mayor».
- **Cambio de sede por fuerza mayor** (solo el administrador, con el turno ya empezado): pasa a un agente, pendiente o ya llegado, a otra sede, aunque sea de otra zona. Elige la sede nueva y escribe el motivo (mínimo 10 letras). El agente **debe marcar su llegada otra vez** en la sede nueva (su app se lo pide y el servidor la valida con la geocerca de esa sede). El puesto que deja **queda sin asignar** (cúbrelo con retén, doble turno o cobertura). En el tareo, **todo el turno figura en la sede nueva**, desde su primera llegada. Queda en la bitácora de las dos sedes, y lo que había antes (quién lo validó y a qué hora) se guarda aparte; no se pierde (D226). El botón no sale en un puesto que ya tuvo un doble turno en ese turno.

Si no hay ubicación reciente del celular, no se puede validar: usa doble turno, retén o cambio de sede.

### 7.0 Agentes sin celular: registrar su ingreso a mano (D275)

A quien le robaron o se le perdió el celular, y no tiene otro, **el administrador** lo marca «No tiene celular» en Programación → Personal (7.2). Desde ese momento, **el operador o el administrador** le registran el ingreso aquí. El supervisor lo ve, pero no lo registra. A quien tiene su app no se le puede registrar a mano: entra como siempre.

**A quién falta registrar.** El botón de la sede dice «0 de 2 listos · **1 sin celular por registrar**» y arriba, en el resumen, sale el total. Si un agente no tiene la app activa y tampoco tiene la marca, su puesto te dice que le pidas al administrador que lo marque.

**Registrar.** Abre la sede y, en su puesto, pulsa **«Registrar ingreso a mano…»**. Escribe la **hora en que llegó** (solo horas y minutos; el día lo pone el sistema) y el **motivo**: cómo sabes que llegó. El puesto sale cubierto, pero con la etiqueta **«Ingreso a mano»** y la frase «Sin ubicación comprobada», la hora que escribiste, tu usuario y la hora en que lo registraste. Nunca lleva una ubicación ni una distancia.

- La hora va desde una hora antes del turno hasta ahora. No se acepta una hora que todavía no llega.
- **Registra el ingreso apenas llegue, antes de que se vaya el que sale.** Si el que sale se va antes de las 06:50 (o 18:50) y no lo registraste, saltará la alerta «Salió de su puesto», y registrarlo después no la cierra: hay que atenderla.
- Esta pantalla pasa sola al turno nuevo 10 minutos antes. **Para registrar antes de las 06:50 (o 18:50), o un turno que ya terminó,** elige la fecha y el turno en **«Otro turno»** y pulsa «Ver ese turno».

**Corregir o anular.** En el mismo puesto, **«Corregir la hora…»** cambia la hora y **«Anular el ingreso…»** devuelve el puesto a pendiente. Los dos piden otro motivo. Nada se borra: debajo, en «Registros anteriores», queda cada uno con su hora, quién y por qué. También se puede con el turno ya terminado: el operador hasta **2 días después**; el administrador, siempre. El tareo cambia solo. Si otra persona lo corrigió mientras escribías, el sistema te avisa y no lo pisa. No se puede anular si ese agente tiene un cambio de sede en curso desde ese puesto. Si alguien venía a cubrirlo por un cambio de sede cuando lo registraste, al anular **no vuelve a venir**: ese cambio queda sin efecto; cubre el puesto con otro o pídelo de nuevo. En la Bitácora no se anula: ahí el sistema te manda a este botón.

**Doble turno.** Se pide y se autoriza como siempre. Cuando empieza el turno, en lugar de esperar a que toque el botón de la app, **confirma que se quedó** y pulsa **«Registrar que se quedó…»**. El puesto queda «Cubierto: doble turno (a mano)» y entran sus horas extras. Si te equivocaste, avisa al administrador: anula en la Bitácora el registro **«Doble turno autorizado»** (puede estar en la Bitácora del día anterior). Anular «Doble turno registrado a mano» no quita las horas: el sistema no lo deja y dice cuál es. Si después pides a otra persona de respaldo, a quien ya estaba autorizado **todavía lo puedes registrar**, hasta que autoricen al otro.

**Cobertura por horas de un puesto sin asignar (7.2.5).** Se registra con «Registrar ingreso a mano…». Cuando termina, la sede dice quién cubrió, «a mano, sin ubicación comprobada», y tiene el botón «Anular el ingreso…»: al anularlo, esas horas dejan de sumar **y ya no se pueden registrar otra vez**. Si solo está mal la hora, corrígela en su puesto con «Corregir la hora…» antes de que terminen. Si trabajó en esa misma sede el turno anterior y ya le faltan menos de dos horas para su propio turno, no se registra aquí: llegó para su turno, y ahí se registra.

**Las horas extras se registran solo mientras duran.** Si se te pasó, ya no entran: la tarjeta lo dice y deja de contarlo entre los que faltan registrar.

**Cambio de sede por fuerza mayor.** En la sede nueva hay que registrar otra vez su llegada. **Revisa la hora antes de cambiarlo:** después del cambio, la primera llegada ya no se corrige aquí. El administrador corrige el día en el Tareo, sin horas (7.3.1). Al guardar el cambio, el sistema lo recuerda: cuando llegue, el operador registra su ingreso a mano en la sede nueva. En la sede nueva, «Registros anteriores» dice a qué sede había llegado.

**Qué no tiene quien está sin celular:**

- **No tiene botón de emergencia.** Necesita otra forma de avisar: acuérdala con él y con su sede.
- No puede registrar qué equipos recibió. La tarjeta dice «Equipos: sin registrar (no tiene celular)».
- No sale en el Mapa, no se le piden reportes de ronda y no confirma su asistencia. Tampoco hay alarmas por eso.
- **La marca no cierra las alertas que ya estaban abiertas.** Si al marcarlo ya había una por él («Sin señal», «Salió de su puesto», una ronda omitida o «No confirmó»), sigue ahí hasta que la atiendas, y las de ubicación siguen sonando. Después no salta otra por su celular.

## 7.1 Mapa y geocercas

La pestaña **Mapa** muestra las sedes sobre el mapa de calles de Lima. Cada marcador es una sede y el círculo es su **geocerca**: el área donde el celular del agente cuenta como «en su puesto». El color indica la zona (azul Norte, verde Sur, naranja Este, morado Centro). El supervisor ve todas las sedes y a los agentes, pero solo mira: no edita geocercas.

Pulsa un marcador o elige la sede en la lista para ver su punto, su radio y el **historial de cambios**.

**Agentes en el mapa (F2.2).** Con la casilla **«Agentes del turno»** marcada, el mapa muestra a cada agente con turno en la **última ubicación confiable que mandó su celular en este turno**, tal como llegó (nunca se mueve ni se corrige):

- **Verde:** en su puesto. **Ámbar:** en tránsito (cerca de su sede). **Rojo:** fuera de rango. **Gris:** sin señal; el punto es su última ubicación. **Celeste:** retén en espera (todavía sin puesto); como no envía ubicación mientras espera, el punto es donde estuvo la última vez y nunca pasa a «sin señal».
- **Gris oscuro: «en el borde o imprecisa: por confirmar».** La ubicación no alcanza para decir si está dentro o fuera: está tan cerca del borde de la geocerca que, con el margen de error del celular, podría estar dentro (por ejemplo, a 85 m con ±45 m y un radio de 80 m), o es una ubicación imprecisa. **Ámbar y rojo salen solo cuando es seguro que está fuera**, con la misma regla de la alerta «Salió de su puesto». Ojo: «por confirmar» no es «en su puesto». Con una ubicación así **la llegada puede no validarse** (para la llegada y los reportes hay que estar dentro del radio); si pasa, que el agente se acerque al punto o salga a un lugar abierto.
- El **punto relleno** es siempre una ubicación **confiable**, con su hora real. El **círculo claro** alrededor es la precisión del GPS: el agente está en algún lugar dentro de él.
- **Círculo punteado con un aro vacío en el centro: ubicación aproximada.** Es una ubicación **imprecisa** (mala precisión, por ejemplo ±180 m). No dice dónde está el agente, solo «por aquí», y por eso **no mueve el punto ni cambia su color**. Si el agente tiene además un punto relleno, el punto es su última ubicación confiable y el círculo punteado es la más nueva. Si solo tiene el círculo punteado, es que no hay ninguna confiable reciente: al pasar el mouse dice desde hace cuántos minutos no llega una precisa. Antes el punto «saltaba» cientos de metros y se ponía rojo sin que el agente se hubiera movido.
- **Sin señal** se sigue decidiendo con la última ubicación de cualquier calidad (5 minutos): un celular que solo manda ubicaciones imprecisas no está apagado.
- Pasa el mouse sobre el punto para ver quién es, su sede, a cuántos metros está del punto, la precisión y hace cuántos minutos se tomó.
- **Punto con borde punteado y relleno claro (D246):** la ubicación es **aproximada**. El celular no tenía GPS en ese momento (por ejemplo, bajo techo) y mandó la de Wi-Fi o antenas, que puede fallar por decenas de metros y a veces por más. A cielo abierto debe pasar solo a punto sólido en menos de un minuto y medio (desde la app 0.6.15 la del GPS sale apenas llega). Si sigue punteado varios minutos, mira «Estado del celular» en su tarjeta de «Sedes y relevos»: el GPS puede estar apagado o frenado por el «Ahorro de batería».
- **Punto negro con borde rojo (D247):** el celular envió una **ubicación simulada** (una app de «GPS falso»). No se sabe dónde está ese agente. Salta además una alerta en «Reportes y alertas».
- Encima del mapa dice cuántos agentes se ven. Debajo, **«N agentes con turno todavía no mandaron su ubicación»** se puede **tocar**: se abre la lista con el nombre, la sede, el **motivo** y **qué hacer** con cada uno (hallazgo 300). Primero van los que hay que resolver antes: sin la app activada, código pendiente o vencido, aviso de ubicación por revisar, permiso o GPS, y quien no abrió la app. Si eliges una zona, el número y la lista son de esa zona, y entre paréntesis va el total. Aparte dice cuántos **retenes están en espera** (no envían ubicación hasta que los envían a un puesto) y cuántos **titulares ausentes ya tienen su puesto cubierto**: a esos no hay que llamarlos. También dice cuántos **agentes sin celular** hay (los marcados «No tiene celular»): no envían ubicación y nunca se dibuja un punto por ellos. Solo el administrador ve si un agente no aceptó el aviso o no lo respondió.
- **Quien todavía no llega** aparece solo con las ubicaciones de su turno (desde 10 minutos antes de la hora). Si tocó «Reportar mi llegada» antes, lejos de la sede, esa ubicación queda guardada y «Sedes y relevos» la tiene en cuenta, pero el mapa no la dibuja hasta que su llegada quede registrada.
- Se actualiza solo cada 30 segundos. El filtro de zona también filtra a los agentes.
- **Si se pierde la conexión con el servidor**, los puntos se ven atenuados y la línea de arriba dice «SIN CONEXIÓN: lo que ves es de las HH:mm:ss». Vuelve a lo normal solo.
- Lo ven el administrador, el operador y los supervisores (todas las zonas). **Nunca se muestra una ubicación de fuera del turno** ni el recorrido del día, y **cada consulta queda registrada** con quién y cuándo (regla 8).

**Mover el punto o cambiar el radio** (solo el administrador):

1. Pulsa **Mover punto o cambiar radio…**.
2. Arrastra el marcador hasta la puerta de la sede, o pulsa en el mapa donde está. También puedes pegar las coordenadas copiadas de Google Maps (clic derecho sobre la puerta → clic en los números).
3. Ajusta el radio con la barra o escribiendo los metros (de 40 a 300).
4. Escribe el motivo (mínimo 10 letras) y pulsa **Guardar geocerca**.

Si el punto se mueve más de 300 m, el sistema te pide confirmar que es la sede correcta. El punto debe quedar dentro de Lima Metropolitana.

**Nada se borra:** cada cambio queda en el historial (quién, cuándo, motivo, cuánto se movió) y en la bitácora. Puedes **volver a cualquier versión anterior** o **al punto original** (el de la importación), siempre con un motivo. Si otra persona cambió la geocerca mientras la editabas, el sistema no guarda y te pide actualizar.

Un cambio de geocerca vale desde ese momento: los relevos ya validados no cambian.

**Pines adicionales (otras puertas).** Si una sede tiene más de un acceso, elige la sede, pulsa **Agregar pin…** y pulsa en el mapa donde está la otra puerta. Ponle un nombre («Puerta de emergencia»), su radio y el motivo. El agente cuenta como «en su puesto» dentro de cualquiera de los pines, y la bitácora anota desde cuál se validó. Reglas:

- Un pin adicional debe quedar a **500 m o menos** del punto principal: es otra puerta de la misma sede, no otro local.
- Máximo **5** por sede. Se ven en el mapa con un círculo punteado.
- Un pin no se edita: si hay que moverlo, pulsa **Eliminar pin…** (con motivo) y agrégalo de nuevo. Eliminado no es borrado: queda en la historia.
- Los agrega y elimina solo el administrador.

**Sedes nuevas y bajas (solo el administrador).**

- **Nueva sede…**: pulsa en el mapa donde está la puerta, escribe el nombre, elige la zona y el radio. El sistema le da el código que sigue (S33, S34…). Cuántos agentes tiene por turno se define después, en la programación.
- **Dar de baja esta sede…**: pide un motivo. La sede deja de verse en el mapa y en el tablero, pero **no se borra**: conserva su historia. Sus turnos futuros salen de la programación (el sistema te dice cuántos antes de confirmar). No se puede mientras tenga un turno en curso o por empezar.
- Las sedes dadas de baja aparecen en el panel (cuando no hay ninguna sede elegida) con el botón **Reactivar…**.

**Importar sedes desde Excel (solo el administrador).** Debajo del mapa, abre «Importar sedes desde Excel»:

1. **Descargar plantilla.** Una fila por sede: Nombre, Zona (Norte, Sur, Este o Centro), Dirección (opcional), Latitud, Longitud y Radio (opcional; si lo dejas vacío, 80 m). La latitud y la longitud son el punto de la sede: en Lima la latitud empieza con -11 o -12 y la longitud con -76 o -77.
2. **Revisar archivo.** Verás una vista previa fila por fila. **Nada se guarda todavía.** «Se cargará» son las sedes nuevas; «Ya registrado» son las que ya existen con ese nombre (no se tocan); «Repetido» es un nombre que está dos veces en el archivo; «Con error» dice qué falta (zona desconocida, punto fuera de Lima, radio fuera de 40 a 300 m…).
3. **Crear N sedes nuevas.** Solo se crean las marcadas «Se cargará». Cada una recibe el código que sigue (S33, S34…) y queda en la bitácora.

Después revisa cada punto en el mapa (puedes afinarlo con «Mover el punto») y define en Programación → Agentes por sede cuántos agentes pide cada sede nueva. El máximo es de 100 filas por archivo.

Los cuadritos del mapa los trae el servidor desde OpenStreetMap; si un día no hay internet, las sedes y sus círculos se ven igual sobre fondo gris. La vista satelital (Esri) se agregará cuando exista la cuenta de ArcGIS de SISOL.

## 7.2 Programación: personal, agentes por sede, supervisores y feriados (solo el administrador)

La pestaña **Programación** guarda los datos con los que después se arma la programación semanal. Solo el administrador la ve: aquí están el DNI y el celular de las personas. Tiene cuatro partes; se cambia de una a otra con los botones de arriba.

**Personal.** La lista de agentes.
- **Titular:** tiene una sede y un turno fijos (día o noche). Su zona es la de su sede.
- **Descansero:** no tiene sede fija; cubre los descansos de los titulares de su zona.
- **Nuevo agente…** abre el formulario: apellidos, nombres, documento con su número, celular (opcional, 9 números), tipo y, según el tipo, la sede con su turno o la zona. En **Documento** eliges **DNI** (8 números) o, si la persona es extranjera, **Carnet de extranjería** (de 9 a 12 números, sin letras). En la lista, el carnet aparece como «CE» y su número.
- **Editar** cambia cualquier dato, incluso pasar a un titular a descansero o cambiarlo de sede. Si cambias la **sede, el turno, el tipo o los días de descanso** y esa persona ya tiene días programados, antes de guardar aparece la lista de los días que cambiarían: qué tiene hoy y cómo quedará.
  - **Guardar y cambiar esos días** guarda los datos y cambia la semana. **Guardar sin tocar la semana** guarda los datos y deja lo programado como estaba. **Volver** no guarda nada.
  - No se tocan las vacaciones, permisos, descansos médicos ni feriados libres; tampoco lo que programaste aparte (retén, coberturas, cambios de sede con motivo, dobles turnos) ni un turno que ya empezó. Los días sin programar siguen sin programar, con una excepción: el **descanso nuevo de un descansero** (D279). En las semanas que ya armaste sale en la lista («Sin programar» → «Descanso»); en las demás se pone solo al armarlas.
  - Si la sede nueva ya tiene todos los agentes que pide un día, ese día **se queda como estaba** y la lista lo dice. Para **intercambiar a dos agentes** de sede: en «Agentes por sede» sube en 1 el número de la sede del segundo, cambia al primero, luego al segundo, y vuelve a poner el número que tenía.
  - Si entraría de día justo después de trabajar la noche, la lista te avisa. El sistema no lo impide: decides tú.
- **Dar de baja…** pide un motivo. El agente no se borra: pasa a «Ver los de baja» y desde ahí se puede **Reactivar**. No se da de baja a quien tiene turnos programados.
- El buscador filtra por apellido, nombre, número de documento o sede. La casilla **«Ver solo sin celular»** deja solo a los marcados.
- **No tiene celular…** marca a quien se quedó sin un celular donde usar la app (se le perdió, se lo robaron o se malogró) y no tiene otro. Escribe el motivo, sin datos de salud. Si tenía la app activa, **ese celular se desconecta en ese momento**. Desde ahí el operador registra su ingreso a mano (7.0). La columna «Celular» es otra cosa: es el número para llamarlo; si tiene uno, déjalo.
- **Ya tiene celular…** abre su panel de la app: genera el código y, cuando lo active, **la marca se quita sola**. Mientras tanto se le sigue registrando a mano. Si el celular solo estaba malogrado y lo arregló, también necesita un código nuevo. Si lo marcaste por error, pulsa **«Quitar la marca (se puso por error)»**: su app sigue bloqueada, y hasta que active una nueva nadie podrá registrar su ingreso.

**Agentes por sede.** Cuántos agentes necesita cada sede de día y de noche. Cambia el número (de 0 a 50) y pulsa **Guardar** en esa fila. Las columnas «Titulares» comparan ese número con los agentes que tienen esa sede y ese turno: «Falta 1» o «Sobran 2» son avisos, no bloquean.

**Supervisores.** La lista de supervisores con su turno, sus zonas a cargo (una o varias) y sus días de descanso. Todo se puede editar. **Quitar de la lista…** pide un motivo y conserva el registro. *Importante:* por ahora esta lista no cambia lo que cada supervisor ve al entrar a la consola; eso sigue dependiendo de su cuenta en «Usuarios».

**Feriados.** Vienen cargados los feriados nacionales. **Agregar feriado** suma uno (por ejemplo, un día no laborable que declare el Gobierno); se puede cambiar el nombre o **Quitar**. Para cambiar la fecha, quítalo y agrégalo de nuevo.

Todo cambio queda en la bitácora con quién lo hizo. En la bitácora el DNI (o el carnet de extranjería) aparece solo por sus tres últimos números y el celular no aparece.

### Qué ve y qué hace el supervisor

El supervisor **mira todo y no edita**: ve todas las sedes (las cuatro zonas) en el Mapa con los agentes, en Sedes y relevos (el personal programado del turno), en la Programación (Semana y Descanseros), en Solicitudes, en la Bitácora y en el Tareo, y puede filtrar por zona. No cambia geocercas, programación, personal ni tareo, y no descarga el Excel. Lo único que hace es **autorizar o rechazar** dobles turnos, cambios de sede y coberturas de **su zona** (y pedir un cambio de sede en su zona).

En **Programación** el supervisor ve solo dos partes, **Semana** y **Descanseros**, sin botones para cambiar nada. No ve el DNI ni el celular de nadie, y un permiso y un descanso médico le aparecen juntos como «P/M» (no se le dice cuál fue, ni el motivo).

### 7.2.0 Importar agentes desde Excel (solo el administrador)

En **Programación → Personal**, abajo, abre **«Importar agentes desde Excel»**:

1. Pulsa **Descargar plantilla**. Trae tres hojas: Agentes (para llenar), Instrucciones y Sedes (con los códigos).
2. Llena la hoja Agentes, **una fila por agente**: DNI, apellidos, nombres, tipo (Titular o Descansero); para titulares, sede (código como S05 o el nombre exacto) y turno (Día o Noche); para descanseros, zona. Celular, descansos, «con arma» y «documento» son opcionales. Para una persona extranjera, escribe el número de su carnet de extranjería en la columna DNI y **CE** en la columna Documento (vacía quiere decir DNI). No uses fórmulas.
3. Elige el archivo y pulsa **Revisar archivo**. Aparece la **vista previa**: todavía no se guarda nada. Cada fila dice qué pasará: «Se cargará», «Repetido: no se carga», «Ya registrado: no se toca» o «Con error: no se carga», con el motivo.
4. Si estás conforme, pulsa **Cargar N agentes nuevos**. Solo entran las filas «Se cargará». Si quieres corregir algo, arregla el Excel y vuelve a revisarlo.

Reglas: un agente que ya existe (mismo DNI) nunca se modifica desde el Excel; si el mismo DNI o el mismo nombre aparece dos veces, esas filas se marcan y no se cargan (regístralas a mano si de verdad son personas distintas); máximo 500 filas. Mientras el sistema esté en tu PC de pruebas, **usa solo datos ficticios**.

### 7.2.1 La semana

**Semana** muestra, por sede, qué tiene cada persona cada día. De aquí sale el tablero de «Sedes y relevos»: quien no esté programado no aparece ahí.

1. Antes de la primera vez: en **Personal**, marca en cada agente sus **días de descanso habituales**, y en **Agentes por sede** pon cuántos agentes pide cada sede.
2. Elige la semana (botones «Semana anterior» y «Semana siguiente») y pulsa **Programar la semana automáticamente…**: cada titular queda en su sede y turno habituales, con sus descansos. Si la semana tiene un feriado, eliges si ese día todos trabajan o todos quedan libres. Lo que ya programaste a mano no se toca.
3. **Para cambiar un día, tócalo** (D278). Debajo de la fila de esa persona aparece un menú con un botón por opción: **D · Día**, **N · Noche**, **RD · Retén de día**, **RN · Retén de noche**, **X · Descanso**, **P · Permiso**, **M · Descanso médico**, **V · Vacaciones**, **F · Feriado libre** (solo en un feriado) y **— · Sin programar**. **Un toque y queda guardado**; abajo de la fila dice cómo quedó, y el aviso de arriba ya no empuja la tabla. Lo que el día ya tiene sale marcado con ✓ y un borde oscuro, y no se puede volver a tocar. «Día» y «Noche» son en **su sede**; a un descansero se le pone en la sede que estás mirando. Si algo no se puede (por ejemplo, la sede ya tiene todos los agentes que pide), el motivo sale ahí mismo y no cambia nada. Para mandarlo a **otra sede** (con su motivo), pulsa **«Otra sede u otras opciones…»**. Para cerrar el menú, pulsa «Cerrar», toca el mismo día otra vez o presiona la tecla Esc. Mientras se guarda, el menú dice **«Guardando…»** y la tabla espera: lo que toques en ese momento no cuenta. Si la persona es titular de otra sede, el botón lo dice: «D · Día en S01». Se pueden cambiar días **hasta 62 días después de hoy**: si la semana pasa de ahí, un aviso dice hasta qué fecha, y los días siguientes se ven pero no se tocan; en las semanas que empiezan después tampoco sale «Programar la semana automáticamente…» (D288). Si al cambiar de semana o de sede el internet está lento, el título dice **«Cargando…»** y la tabla anterior se ve más clara: espera, no hace falta tocar nada. Si al guardar **se corta la conexión**, el aviso dice que no se sabe si se guardó: cuando vuelva, hazlo de nuevo; si ya estaba guardado, te lo dice y no cambia nada (D289).
4. **Para cambiar varios días de una persona y guardarlos juntos**, pulsa **«Editar su semana»**, debajo de su nombre (D278). Debajo de su fila aparece una lista en cada día: elige lo que tendrá cada uno. Los días que cambias se marcan en ámbar y el botón dice cuántos son: **«Guardar la semana (3 días cambiados)»**. Al guardar, **se guardan todos o ninguno**: si un día no se puede, no cambia nada y el aviso dice qué día fue y por qué. Los días que ya pasaron o cuyo turno ya empezó se ven, pero no se cambian. Si un día tiene algo que no está en la lista (otra sede o dos turnos), dice «Igual: …» y queda como está si no lo tocas. A un descansero le eliges además la sede de los días que pongas en Día o Noche. Para mandar a un titular a otra sede un solo día, primero guarda (o cancela); después toca ese día y usa «Otra sede u otras opciones…». Si tienes días cambiados sin guardar y tocas otra cosa (otro día, otra persona, otra semana, otra sede o sección), primero pregunta **«¿Salir sin guardarlos?»**: «Aceptar» los deja sin guardar y «Cancelar» te deja seguir editando. También pregunta al pulsar **«Salir»**, y si recargas la página o cierras la pestaña pregunta el navegador, con sus propias palabras (D288). El botón «Cancelar» de «Su semana» los descarta sin preguntar. Si esos días ya se están guardando, no pregunta: el aviso de arriba dice si se guardaron o qué día no se pudo. Si vas a otra pantalla de la consola y vuelves, lo que elegiste sigue ahí. Si **otra persona cambió uno de esos días** mientras lo editabas, no se guarda ninguno: el aviso dice qué día fue y qué tiene ahora, ese día vuelve a lo que puso la otra persona y los demás siguen elegidos (D287). Revisa y vuelve a guardar; si ese día todavía hace falta cambiarlo, elígelo otra vez. Si un día que elegiste **ya no se puede cambiar** (por ejemplo, su turno empezó), se quita y el aviso dice cuál. Si la pantalla queda vacía porque **no se pudo cargar**, lo elegido no se perdió: pulsa otra vez la misma sección, arriba («Semana» o «Descanseros»).
5. Para **varios días seguidos** de vacaciones, descanso médico o permiso, pulsa **Vacaciones, descanso médico o permiso…**: elige a la persona, el motivo, desde qué día y hasta qué día (los dos incluidos) y guarda una sola vez. También puedes tocar un día y pulsar «Varios días seguidos (vacaciones, permiso…)». Se marcan **todos** los días del rango, también sus días de descanso, y al terminar aparece la lista de los puestos que quedan libres. Si un día no se puede cambiar (su turno ya empezó o ya tiene actividad), no se guarda ninguno y el aviso dice qué día es. Puedes cambiar de sede o de día para mirar mientras lo llenas: lo escrito no se pierde (sí al cambiar de semana). Para corregir el motivo, guarda otra ausencia encima; para quitarla, cambia cada día.
6. Las dos filas de abajo dicen cuántos hay programados cada día contra los que pide la sede.

Letras: **D** día · **N** noche · **RD / RN** retén · **X** descanso · **P** permiso · **M** descanso médico · **V** vacaciones · **F** feriado libre · **—** sin programar. En ámbar, trabaja en otra sede; en azul oscuro, feriado trabajado. Si una persona tiene dos turnos el mismo día (doble turno), la casilla dice los dos: **D + N · S07**.

Lo que el sistema no deja hacer: poner en una sede más agentes de los que pide; dar desde aquí dos turnos a una persona el mismo día (eso solo pasa con un doble turno autorizado, en «Sedes y relevos»); cambiar un día que ya pasó o un turno que ya empezó (eso se resuelve en «Sedes y relevos»).

### 7.2.2 Los descanseros

**Descanseros** muestra, para el día que elijas, los puestos que quedan libres: los de los titulares que no trabajan ese día y las plazas que no tienen titular. En cada uno eliges qué descansero lo cubre (salen primero los de la zona), o pulsas **Repartir a los disponibles automáticamente**. Abajo está la semana de cada descansero. Lo que asignes, quites o repartas vale para **el día que dice el título**, aunque hayas tocado otro que todavía está cargando (D289).

Si das de baja a un agente, sus turnos futuros salen de la programación y esos puestos quedan libres.

Si un puesto amanece sin asignar y el turno ya empezó, todavía puedes asignarle un descansero desde aquí: aparecerá como «pendiente» en «Sedes y relevos» hasta que llegue. Lo que no se puede es quitar o cambiar un turno que ya empezó.

### 7.2.3 La semana de los supervisores

En **Supervisores**, debajo de la lista, está su semana. Cada casilla dice «Trabaja» o «Descansa»; púlsala para cambiarla. Lo que no toques sigue el descanso habitual de cada uno; los cambios se ven con borde ámbar. Las dos filas de abajo dicen cuántos quedan en servicio cada día contra los que se requieren. Ese número (vienen 2 de día y 1 de noche) se cambia ahí mismo. No se puede poner a trabajar a más supervisores que los requeridos. También aquí se cambian días hasta 62 días después de hoy (D288).

### 7.2.4 Servicios del turno

En **Sedes y relevos**, arriba, el recuadro «Servicios del turno» resume el turno:
- **Agentes:** cuántos hay programados contra los que piden las sedes, y de ellos cuántos ya están en su puesto, cuántos faltan confirmar y cuántos puestos están **sin asignar** (nadie programado).
- **Supervisores:** cuántos trabajan ese día contra los requeridos, con sus nombres.

Una sede con un puesto sin asignar lo dice en su tarjeta y no figura «Cubierta». Si pide agentes y no tiene a nadie programado, figura «Sin asignar».

### 7.2.5 Cubrir un puesto sin asignar (con autorización)

Cuando a una sede le falta asignar un puesto en el turno en curso:

1. **El operador** abre la sede en **Sedes y relevos** y pulsa **Pedir cobertura…**. Elige al agente (la lista dice si es descansero o titular, su zona y si está «sin turno ese día», «en su día de descanso» o «en su feriado libre») y escribe el motivo (mínimo 10 letras).
2. El pedido queda **por autorizar**. El agente todavía **no** está en el puesto.
3. **El supervisor de la zona o el administrador** lo ve en la misma sede y en la pestaña **Solicitudes** («Cobertura de puestos sin asignar») y pulsa **Autorizar** o **Rechazar** (motivo opcional).
4. Al autorizar, el agente queda programado en ese puesto y aparece como pendiente hasta que llegue; su relevo se valida como cualquier otro. Si estaba en su día de descanso, ese día pasa a ser trabajado.
5. En el **Tareo**, ese día sale marcado **cob.** y cuenta en la columna «Cob.».

**Doble turno (apoyo en otra sede):** la lista de agentes tiene un segundo grupo, «En doble turno (salen del turno anterior)». Son quienes acaban de trabajar el turno anterior con su relevo validado, en esa sede o en otra; al lado dice de qué sede salen. Al elegir a uno, indica las **horas extras (1 a 12)**. Se autoriza igual. Cuando llega a la sede y se valida su relevo, las horas entran a su tareo como doble turno («+8 h» y la sede de apoyo). **Si se queda en la misma sede donde acaba de trabajar,** su llegada no se valida sola: tiene que tocar **«Reportar mi llegada»** en su celular (D273), igual que en un doble turno de «Sedes y relevos» (si está marcado «No tiene celular», lo registras tú: 7.0): su tarjeta dice «Doble turno autorizado: falta que marque» y el botón le sale cuando empieza el turno (y, si después le toca su propio turno, solo hasta dos horas antes: pasada esa hora no se puede autorizar; rechaza la solicitud y cubre el puesto con otro); mientras no lo toque no sale en el Mapa y, si se va, su celular deja de enviar. Si va a otra sede, se valida al llegar, como siempre. Al terminar sus horas, si el turno sigue, el puesto vuelve a quedar **sin asignar**: la sede dice quién lo cubrió y hasta qué hora, y puedes pedir otra cobertura, también para la misma persona (esas horas se cuentan desde que la pides). Si mientras alguien venía otro se quedó unas horas en doble turno en ese puesto, a quien llega se le cuentan las que quedaban. Si después del apoyo al agente le toca su turno propio, el sistema lo avisa al pedir y al autorizar (serían más de 24 horas seguidas); quien autoriza decide.

Reglas: para cubrir el turno completo no puede quien ya tiene turno ese día ni quien trabaja el turno pegado (esos van por doble turno, con horas); tampoco quien está de permiso, descanso médico o vacaciones. El supervisor autoriza pero no pide. Quien pidió puede **Retirar** el pedido mientras siga pendiente. Si el puesto deja de faltar o el turno termina, el pedido queda sin efecto. Todo queda en la bitácora: quién pidió y quién autorizó.

El **retén** se sigue enviando como siempre, sin este pedido. El administrador también puede asignar el puesto directamente en Programación → Descanseros.

## 7.3 Tareo de asistencia

La pestaña **Tareo** muestra la asistencia del mes: una fila por persona y una columna por cada día. Nadie la llena a mano: el sistema la arma con la programación y con la hora real de cada relevo validado.

- **Día trabajado:** arriba la hora de ingreso, en medio la hora de salida y abajo la sede, por su nombre abreviado («S. Mirones», «S. V. Salvador»). La salida es la hora en que llegó su relevo; si nadie lo relevó, es el fin de su turno y lleva un asterisco (*). Si de la misma sede salen varios, a cada uno le cuenta la llegada que lo liberó (D265); cuando el sistema no sabe cuál fue, la primera.
- **FALTA:** tenía turno y no llegó, o su puesto lo cubrió otra persona. Aparece sola cuando termina el turno.
- **«a mano»** debajo de la sede: el agente no tiene celular y una persona registró su ingreso (7.0). La hora de ingreso es la que esa persona escribió; su ubicación no se comprobó. Si después se corrige o se anula, el tareo cambia solo. Al pasar el cursor también dice si unas horas extras se registraron a mano.
- **Si nadie registró a quien no tiene celular,** el día sale como **FALTA**. Al pasar el cursor dice: «No tiene celular y nadie registró su ingreso: confirma si vino».
- **X** descanso · **P** permiso · **M** descanso médico · **V** vacaciones · **F** feriado libre · **R** retén · **·** programado (aún no llega ese día).
- En azul oscuro, **feriado trabajado** (se paga doble). **+12 h** es un doble turno. **cob.** marca el día en que cubrió un puesto sin asignar, con autorización (ver 7.2.5).
- A la derecha, los totales del mes. **Total días** = días trabajados + dobles turnos.

Elige el mes y, si quieres, una sede o «Solo descanseros». El administrador, el operador y el supervisor ven a todo el personal de todas las sedes. El operador y el supervisor solo miran: ven permiso y descanso médico juntos («P/M»), no corrigen y no descargan el Excel.

### 7.3.1 Corregir un día (solo el administrador)

1. En el Tareo, pulsa el día de la persona (solo se puede en días que ya terminaron).
2. Elige **qué pasó ese día**: trabajó (indica la sede y el turno), falta, descanso, permiso, descanso médico, vacaciones o feriado libre.
3. Escribe el **motivo** (mínimo 10 letras) y pulsa **Guardar corrección**.

El día corregido lleva un lápiz (✎); al pasar el cursor se ve quién lo corrigió, cuándo, qué figuraba antes y por qué. Las horas de ingreso y salida no se cambian: si corriges una falta a «trabajó», el día cuenta como trabajado pero sin horas. Nada se pisa: debajo del formulario aparecen las correcciones anteriores de ese día, y con «Quitar la corrección» el día vuelve a lo que calcula el sistema. El operador y el supervisor ven el lápiz, pero no el motivo.

### 7.3.2 Descargar el Excel del mes (solo el administrador)

En el Tareo, elige el mes y pulsa **Descargar Excel del mes**. Baja el archivo `tareo-AAAA-MM.xlsx` con estas hojas:

- **Tareo:** todo el personal (aunque en pantalla tengas un filtro), con DNI o carnet de extranjería (columna «DNI / CE»), tipo, sede, turno, un código por día y los totales, incluidas las horas extras.
- **Detalle:** día por día, con hora de ingreso y de salida, sede, horas extras y el texto de cada corrección. La última columna, «Ingreso a mano», dice si lo registró una persona o si nadie lo registró.
- **Dobles turnos** y **Cambios de sede** del mes. En los dobles turnos, la columna «A mano» dice cuáles registró una persona.
- **Correcciones:** todas las correcciones del mes (también las que luego se quitaron), con motivo, quién y cuándo.
- **Coberturas:** cada pedido de cobertura de un puesto sin asignar o de doble turno de apoyo, con quién pidió, quién autorizó y cuándo.
- **Ingresos a mano:** cada ingreso, corrección, anulación y doble turno que registró una persona, con la hora escrita, la hora del registro, quién y por qué.
- Si una persona aparece en dos filas (mismo DNI o mismo nombre), la columna «Aviso» dice **REPETIDO**. En la pantalla lleva la marca «Repetido». No debería pasar: revisa en Programación → Personal si está registrada dos veces.
- **Leyenda:** qué significa cada código (T trabajó, F falta, X descanso, P permiso, M descanso médico, V vacaciones, FL feriado libre, R retén, «+8h» horas extras, «*» día corregido).

El archivo tiene **datos personales** (el DNI de todos): guárdalo en un lugar seguro y no lo reenvíes sin necesidad. Cada descarga queda en la bitácora con tu usuario.

## 7.4 Reportes de los agentes

La pestaña **Reportes y alertas** muestra el reporte periódico que todos los agentes en servicio envían desde su celular, de día y de noche.

- **Horas de las rondas.** Se cuentan desde el inicio del turno: de día cada 180 minutos (10:00, 13:00 y 16:00) y de noche cada 150 (21:30, 00:00, 02:30 y 05:00). El **administrador** puede cambiar esos minutos con «Cambiar los minutos…» (de 30 a 360).
- **Activar o desactivar los reportes (D243).** Solo el **administrador**: «Desactivar los reportes…» los apaga en todo el sistema, de día y de noche. Los celulares dejan de pedir el reporte (la próxima vez que se conectan) y no salta la alarma de reporte omitido; arriba aparece el aviso «Reportes de ronda DESACTIVADOS». Las alarmas que ya estaban siguen para atender, y la confirmación de asistencia y las emergencias siguen funcionando. «Activar los reportes…» los vuelve a encender: cuentan las rondas que empiezan desde ese momento (las de antes no dan alarma). Las dos cosas quedan en la bitácora.
- **Cuándo vale un reporte.** Tiene que llegar dentro de los **10 minutos** siguientes a la hora de la ronda, y el celular del agente tiene que estar dentro de la geocerca de su sede, con una ubicación reciente (3 minutos o menos) y confiable. La hora que cuenta es la del servidor.
- **Quién debe reportarse.** Quien está en servicio: el agente con el relevo validado, el retén cuya llegada se confirmó y quien ya marcó su doble turno, mientras duran sus horas. Las rondas anteriores a su llegada no le tocan (aparecen con «—»).
- **«Sin cel.»:** está marcado «No tiene celular» (7.0). No se le pide el reporte y no hay alarma. Cuando recupera su app, cuentan las rondas que siguen, no las de antes.
- **Alarmas.** Si pasan los 10 minutos sin el reporte, aparece una **alarma** y la pestaña se pone roja con el número de alarmas sin atender. El supervisor, el operador o el administrador llaman al agente o a la sede, pulsan **Atender…** y escriben qué pasó. La alarma no se borra: queda como atendida, con quién y a qué hora, y pasa a la bitácora.
- **Varias alarmas a la vez (D216).** Si hay dos o más sin atender (por ejemplo, se cayó la señal en una zona), márcalas con su casilla o con **«Marcar todas»**, pulsa **«Atender las N marcadas…»** y escribe una sola nota. Cada alarma queda en la bitácora con esa nota. Lo mismo vale para las alertas de asistencia.
- **Quién ve y quién hace.** Administrador, operador y supervisor ven la pantalla (de todas las zonas). Atienden alarmas el supervisor, el operador y el administrador. Solo el administrador cambia los minutos.
- La pantalla se actualiza sola cada medio minuto.

**Agentes fuera de su puesto, sin señal o con ubicación simulada** (en la misma pestaña, D227, D246, D247, D249):

- **Salió de su puesto.** Salta cuando un agente que ya estuvo en su puesto en ese turno queda fuera de la geocerca de su sede **con seguridad**: 2 ubicaciones seguidas del GPS en las que la distancia, menos el margen de error del celular, supera el radio. Si el celular solo tiene la ubicación aproximada (Wi-Fi o antenas, sin GPS), hacen falta 4 seguidas. Una ubicación en el borde, con mala precisión o simulada no cuenta. «Seguidas» es también en el tiempo: entre una y otra no pueden pasar más de **15 minutos**; si pasan, la cuenta empieza de nuevo (así, dos rebotes de la señal separados por horas no abren la alerta). Esos minutos los cambia el administrador en **Configuración → Ubicación del celular** (de 5 a 120; nunca cuentan menos de 3 veces el intervalo de envío). Si el agente vuelve, la alerta se cierra sola. No se abren alertas en los últimos 10 minutos del turno.
  - **Si ya llegó su relevo (D265):** desde una hora antes del fin de su turno, el que sale se va sin alerta y el sistema deja de seguir su ubicación. Cada llegada libera a **uno solo**, el primero que se va: si se van dos y llegó uno, el segundo sí abre la alerta. También la abre quien se va **antes** de que su relevo marque. La regla para los agentes: **primero marca el que entra y después se va el que sale**.
- **Sin señal (D249).** Salta cuando un agente **en servicio** (su llegada ya está registrada) y con la app activada lleva **10 minutos** sin que llegue ninguna ubicación de su celular: el celular cerró la app, tiene el GPS apagado o se quedó sin datos. El detalle dice desde qué hora y si el celular sigue conectado o tampoco responde. Se cierra sola cuando vuelve a llegar una ubicación. Atendida, no insiste hasta que la señal vuelva y se pierda otra vez. Los minutos los cambia el administrador en **Configuración → Ubicación del celular** (de 5 a 120). Quien todavía no tiene la app activada no alerta, y quien está marcado «No tiene celular» tampoco; el día que active su app, los minutos se cuentan desde que se le quitó la marca. Si se quitó sola al activarla, es desde ese momento; si la quitaste a mano antes, la alerta puede saltar apenas la active. En la última hora del turno tampoco alerta si ya llegó alguien que todavía no liberó a nadie: puede haberse ido con el celular apagado (D265). Quien marcó su llegada antes de la hora sí alerta desde ese momento: el puesto ya depende de él.
- **Ubicación simulada (GPS falso).** Salta cuando el celular de un agente envía una ubicación que el propio celular marca como simulada. Mientras siga así, su llegada y sus reportes no valen. **No se cierra sola**, ni al cambiar el turno: queda hasta que alguien la atienda. Si 15 minutos después de atendida el celular sigue igual, salta otra.
- Las tres se atienden igual: llama al agente o a su sede, pulsa **Atender…** y escribe qué se hizo. Cuentan en el número rojo de la pestaña y quedan en la bitácora.
- **Pitido (D250).** Mientras haya alguna de estas alertas sin atender, la consola da un **pitido corto** cada medio minuto, en cualquier pantalla (y enseguida cuando aparece una nueva). Deja de sonar cuando se atienden o se cierran solas. El navegador solo deja sonar después de que pulsas algo en la página: al entrar, haz clic en cualquier parte. Es distinto del sonido de emergencia, que es más fuerte y seguido.
- **Lo que el sistema no detecta:** una ubicación falsa hecha con un celular modificado (root), porque Android no la marca como simulada.

**Mientras no exista la app del celular**, en la PC de pruebas los reportes se envían desde el **Simulador**: primero «Todos dentro de su geocerca» y después «Enviar el reporte de todos». Solo funciona cuando hay una ronda abierta.

### 7.4.1 Confirmación de asistencia

En la misma pestaña (que ahora se llama **Reportes y alertas**), abajo, está la confirmación de asistencia del **próximo turno**.

- **Dos horas antes** de su turno, cada agente programado (titular o retén) confirma desde su celular si asistirá.
- Si **avisa que no irá**, escribe el motivo y aparece aquí de inmediato como alerta «Avisó que no irá». Ese aviso no reemplaza el permiso formal.
- Si faltan **50 minutos** para el turno y no respondió, aparece la alerta «No confirmó», con su nombre y su sede.
- **Quién atiende:** el supervisor (de cualquier zona), el operador y el administrador. Pulsan **Atender…** y escriben qué se hizo: «Se le llamó: confirma que viene», «Se pidió un retén»… El sistema **no cambia la programación** por su cuenta.
- Si el agente confirma después de la alerta, la alerta se cierra sola («Ya no aplica»). También si ya marcó su llegada: cuenta como que confirmó (D265). Cuando el turno empieza, estas alertas dejan de estar activas: desde ahí manda el relevo.
- El **administrador** cambia los dos tiempos con «Cambiar los tiempos…». Valen para el turno de día y el de noche. Por ejemplo, con 60 y 40, al turno de las 07:00 le suena a las 06:00 y a las 06:15, y la alerta salta a las 06:20. Cámbialo con horas de anticipación: cada celular lo recibe la próxima vez que se conecta.
- Quien está marcado «No tiene celular» sale como «No tiene celular», aparte de «Sin responder», y no da la alerta «No confirmó». Si necesitas saber si vendrá, llámalo.
- No se guarda la ubicación del agente: todavía no está en su turno.

En la PC de pruebas, el Simulador tiene «Próximo turno: confirman todos menos dos» y «Próximo turno: uno avisa que no irá» (antes hay que pulsar «Crear turno de prueba», que también programa el turno que viene).

## 7.5 Emergencias

Cuando un agente pulsa **emergencia** en su celular, el aviso le llega **a todos a la vez**: administrador, operador y supervisores de cualquier zona.

- Aparece una **barra roja** arriba de todas las pantallas, con el nombre del agente, su sede, la hora y lo que escribió. **Suena** cada pocos segundos, y la pestaña del navegador muestra «(1) EMERGENCIA».
- Suena **hasta que alguien la atiende**: cualquiera de los tres pulsa **Atender…** y escribe qué se hizo («Se llamó a la policía y al supervisor; el agente está bien»). La emergencia no se borra: queda con quién la atendió y a qué hora, y pasa a la bitácora.
- Las emergencias de las últimas 24 horas quedan en la pestaña **Reportes y alertas**.
- Una emergencia nunca se rechaza, aunque el agente esté fuera de su turno.
- **Quien no tiene celular no tiene este botón** (7.0): necesita otra forma de avisar.
- **Dónde está** (desde la app, D204): la barra muestra la ubicación que envió el celular con la emergencia (en su turno va siempre; fuera de turno, solo si el agente la eligió), con la hora, la precisión y a cuántos metros de su sede está, y el botón **«Ver en el mapa»**. Si no envió ninguna, la última de su turno, si es de los últimos 10 minutos. Solo lo ven quienes pueden ver ubicaciones, y cada consulta queda en el registro de accesos.
- Si el agente pulsa otra vez mientras su emergencia sigue sin atender, no suena otra: su ubicación nueva se agrega a la misma. Un agente no puede enviar más de 5 en 10 minutos.
- **Si salió tarde** (el agente estaba sin señal y la app la envió al volver), la barra dice también **«La pulsó a las HH:MM según su celular»**: esa es la hora en que pidió ayuda; la de arriba es la hora en que llegó.
- **Sobre el sonido:** los navegadores solo dejan sonar una página después de que la persona la tocó. Si la barra dice «El sonido está apagado en este navegador», pulsa en cualquier parte. Deja la consola abierta en una pestaña a la vista, con el volumen de la PC encendido.

En la PC de pruebas: Simulador → «Enviar una emergencia de prueba».

## 7.6 Ocurrencias

Una **ocurrencia** es algo que el agente reporta desde su celular: qué pasó, con un texto y hasta 3 fotos tomadas en el momento.

- La pestaña **Ocurrencias** muestra las que nadie ha atendido y las atendidas de los últimos 7 días. El número de la pestaña son las que faltan atender.
- **Ver fotos:** las abre en la pantalla. **Cada vez que alguien abre las fotos queda en la bitácora**, con su nombre. Las fotos pueden mostrar a otras personas: ábrelas solo si hace falta y no las copies ni las compartas.
- **Atender…:** escribe la respuesta o qué se hizo. La ocurrencia no se borra: queda con quién la atendió y a qué hora.
- Ven la lista, abren las fotos y atienden: el administrador, el operador y los supervisores.
- El sistema guarda cada foto sin los datos ocultos de la cámara (por ejemplo, la ubicación). A los **90 días** la imagen se vacía sola; queda el texto y la constancia de que hubo foto.

En la PC de pruebas: Simulador → «Enviar una ocurrencia de prueba (con 2 fotos)». Las fotos de prueba son franjas de colores.

## 7.7 Configuración (solo el administrador)

La pestaña **Configuración** reúne los valores con los que trabaja el sistema: tiempos, límites y cantidades.

- **Cambiar…** abre el valor: escribe el número nuevo y **el motivo**. El cambio vale desde ese momento y queda en la bitácora con el valor de antes.
- Cada valor tiene límites y el sistema no acepta un número fuera de ellos.
- Los de **«Ubicación del celular»** deciden cuándo una ubicación es confiable: cámbialos solo por indicación de una persona técnica y después de probar en campo.
- Algunos valores se cambian en su propia pantalla (los minutos de los reportes y los tiempos de la asistencia, en «Reportes y alertas»; los supervisores requeridos, en «Programación»). Aquí aparecen abajo, solo para verlos.
- **Versión instalada (D284).** Arriba de todo: cuál es el último pull request que incluye lo que corre el servidor, cuándo lo aprobaste, cuándo se instaló y su código. Si en GitHub aprobaste otro después de esa fecha, falta instalarlo (si solo cambia pruebas o documentos, no hace falta). Guíate por la **fecha**, no por el número: puedes aprobar el 17 después del 32. Es solo para mirar; la consola no pregunta a GitHub.
- **Horario de los turnos (D219).** Debajo de la versión. «Cambiar el horario…»: elige desde qué día (mañana o después), a qué hora empieza el turno de día y a qué hora el de noche, y el motivo. Cada turno dura de 8 a 16 horas. Los turnos de hoy y los pasados no cambian, y tampoco su tareo. Hasta esa fecha puedes corregirlo.
- **Exportar (D242).** Elige el mes y pulsa «Exportar tareo» (lo trabajado por cada persona, para la planilla) o «Exportar programación» (una fila por persona y una columna por día, con su turno y su sede; además lo programado en cada sede, los supervisores y el detalle de coberturas). Solo el administrador. Llevan datos del personal: guárdalos en un lugar seguro. La antigua «Copia de todo el sistema (ZIP)» se retiró a pedido del usuario.
- **Qué se borra solo (D218).** A los 3 meses, solo las **ubicaciones** de los celulares y las **fotos** de las ocurrencias. El tareo se guarda 5 años (lo pide la ley); la bitácora, los reportes, las ocurrencias y las alarmas se quedan.
- **Las ubicaciones de los celulares se guardan 90 días** y después el sistema las borra solo, una vez por hora. Ese plazo es fijo: lo pide la ley y lo dice el texto de consentimiento. Lo que pasó (relevos, reportes, excepciones) se conserva con su distancia; solo se pierde el punto exacto en el mapa.
- Al final, **«Qué puede hacer cada rol»** muestra los permisos de cada rol. Es solo para mirar.

El **teléfono de la central** (para el botón «Llamar a la central» de la app) es el único valor de texto: solo números y espacios, con o sin +51; déjalo vacío para quitar el botón.

## 7.8 Parte diario

La pestaña **Parte diario** arma el resumen de un día de operación: el turno de día y el turno de noche que empiezan ese día.

- Elige la **fecha**. El parte de hoy cambia a lo largo del día; el de un día pasado ya no cambia.
- **Resumen por turno:** puestos programados, relevos validados (y cuántos de ellos se registraron a mano, sin ubicación comprobada), validados con excepción, cubiertos, sin relevo; dobles turnos marcados (los autorizados que nadie marcó no cuentan), cambios de sede, retenes y coberturas; reportes aceptados y rechazados, alarmas por reporte omitido y cuántas se atendieron; confirmaciones de asistencia.
- Debajo: las **ocurrencias** del día, las **emergencias** (con qué se hizo), los **puestos sin relevo** (si alguien lo cubrió un rato en doble turno, «Detalle» dice quién y hasta qué hora; si es alguien sin celular a quien nadie registró, te pide confirmar si vino), los **relevos validados con excepción**, con su motivo, y los **ingresos a mano**, también los de doble turno, con la hora escrita, quién los registró y por qué.
- **Imprimir** abre la ventana de impresión del navegador; ahí también se puede guardar como PDF.
- Lo ven el administrador, el operador y los supervisores. Lleva nombres de agentes: no lo dejes a la vista ni lo compartas fuera de la empresa.

## 7.9 La app del agente: dar el código y bloquear (solo el administrador)

El agente **no tiene contraseña**. Entra a la app una sola vez, con su DNI (o el número de su carnet de extranjería, desde la app 0.6.9) y un **código** que tú le das. Desde ese momento su celular queda registrado a su nombre.

En **Programación → Personal**, cada agente tiene la columna **App** y el botón **«App…»**.

**Dar el código**

1. Pulsa **«App…»** en la fila del agente y luego **«Generar código para la app»**.
2. La consola muestra el código **una sola vez** (por ejemplo `K7PM-4XQ9`). Anótalo o díctaselo en ese momento.
3. El agente lo escribe en la app junto con su DNI o el número de su carnet de extranjería. Puede escribirlo en minúsculas y sin el guion.
4. Cuando el agente termine en su celular, pulsa **«Actualizar estado»**: la consola no se entera sola. El panel dice el estado de ese momento (por ejemplo «Activa en Redmi Note 12 · Android 13»).

- El código vale **24 horas** y sirve **una sola vez**. Ese plazo se cambia en Configuración («App del agente»).
- A los **5 intentos fallidos** el código se anula: genera otro.
- Si generas un código nuevo, el anterior deja de servir.
- Entrégalo **solo al agente**, en persona o por llamada. Quien tenga el código y sepa el DNI puede registrar su propio celular a nombre de ese agente.

**Qué dice la columna App**

- **Sin activar:** nunca entró.
- **Código pendiente:** tiene un código sin usar, con su hora de vencimiento.
- **Activa:** muestra el modelo del celular, su último contacto y si aceptó el aviso de uso de la ubicación. Comprueba que el modelo sea el del celular del agente.
- **No tiene celular:** está marcado así; debajo dice desde cuándo y por qué. Su ingreso lo registra a mano el operador (7.0).
- **App bloqueada:** la app fue bloqueada, el agente la quitó de su celular o pasó 60 días sin conectarse. Si no tiene otro celular, pulsa «No tiene celular…».

**Cambio de celular.** Genera un código nuevo. El celular anterior sigue funcionando hasta que el nuevo se active; en ese momento queda bloqueado. Un agente tiene **un solo celular** registrado.

**Celular perdido o robado.** Si no tiene otro, pulsa **«No tiene celular…»** en su fila y escribe el motivo: el celular deja de estar registrado en ese mismo momento y el operador puede registrar su ingreso a mano. Cuando tenga uno, pulsa **«Ya tiene celular…»** y genera su código: la marca se quita sola al activar la app. Si ya tiene otro celular, basta con generarle un código nuevo. **«App…» → «Bloquear la app…»** solo desconecta el celular: a quien queda así, sin la marca, nadie le puede registrar el ingreso.

**Baja de un agente.** Al darlo de baja, su app se bloquea sola.

**Desde la app 0.6.5** (D233, D234) el agente no puede quitar su cuenta desde el celular ni ver o cambiar la dirección del servidor. Para liberar un celular, usa **«Bloquear la app…»** o genera un código para el celular nuevo. Si el agente retira su aceptación del aviso de ubicación, la app se lo hace confirmar antes.

Todo queda en la bitácora: quién generó el código, cuándo se activó la app y en qué celular, y quién la bloqueó. El código nunca se escribe en la bitácora.

## 7.10 Probar la app en tu celular: modo Wi-Fi (solo en la PC de pruebas)

> **Desde la app 0.6.5 este modo ya no se usa** (D233). La app que se reparte se conecta sola a `https://cecomcontrol.com` y no deja escribir otra dirección. Lo que sigue queda como referencia de las versiones anteriores.

Mientras el sistema no esté en internet (F1.9), la app de pruebas se conecta a tu PC por el Wi-Fi. **Solo datos ficticios.**

**Qué necesitas:** el sistema encendido en la PC (`instalar.bat`), tu celular Android **conectado al mismo Wi-Fi** que la PC (o al mismo router, si la PC va por cable) y un agente ficticio.

**1. Encender el modo Wi-Fi.** Doble clic en **`modo-wifi.bat`**.

- La primera vez, Windows pide permiso de administrador para dejar pasar el puerto 8081 **solo en redes privadas**: pulsa **«Sí»**.
- Si tu red está marcada como «Pública», te pregunta si la marcas como «Privada» (la de tu casa u oficina). Escribe **S**: en una red pública el celular no puede llegar a la PC.
- Al final muestra una dirección como **`http://192.168.1.50:8081`**. Anótala.

**2. Instalar la app de pruebas en el celular.** Abre el navegador del celular y escribe esa dirección. Toca **«Descargar la app de pruebas»** y abre el archivo.

- El celular te pide permitir instalar apps «desconocidas» desde el navegador: permítelo para esta instalación. En un Xiaomi o Redmi el aviso lleva a **«Permitir de esta fuente»**.
- Puede aparecer un aviso de Google Play Protect o del análisis de seguridad de Xiaomi (la app no viene de Google Play). Elige instalar de todas formas: es la app de pruebas de CECOM.
- Se instala como **«CECOM Agente (pruebas)»**. Las versiones nuevas se instalan encima, sin borrar nada. **Excepción: la versión 0.2.0 viene firmada con una llave nueva** (D186): antes de instalarla, desinstala la app de pruebas anterior y después vuelve a activarla con un código nuevo.

**3. Activar.** Abre la app y escribe la misma dirección (`http://…:8081`). En la consola, genera un código para un agente ficticio (7.9). En la app escribe el DNI de ese agente y el código. Después responde el aviso de ubicación (sale solo la primera vez, o cuando cambie su texto; después queda el enlace «Aviso de uso de la ubicación» al final del inicio, para leerlo o retirar el consentimiento), revisa los ajustes del celular (la app te dice qué falta y te lleva a cada ajuste) y verás su turno. En la consola, pulsa «Actualizar estado»: el agente aparece como **«Activa»** con el modelo de tu celular.

**4. Apagar el modo Wi-Fi.** Doble clic otra vez en `modo-wifi.bat` y escribe **S**. También se apaga al reiniciar la PC, con `instalar.bat` y con `apagar.bat`.

**Qué abre y qué no.** El modo Wi-Fi abre a tu red **solo las rutas de la app del celular** y la página de descarga, por el puerto 8081. **La consola no pasa por ahí**: sigue respondiendo solo en tu PC (`http://localhost:8080`). Aun así, mientras esté encendido, cualquier equipo de tu red puede intentar activar una app: por eso, solo datos ficticios.

## 7.11 La app del agente durante el turno (F2.2)

**Qué hace el agente**

1. **Abre la app al empezar su turno** (desde 10 minutos antes). La app empieza sola a enviar su ubicación y muestra la notificación fija **«CECOM · Turno en curso»**. Después puede bloquear el celular y guardarlo: el envío sigue.

   **Si llega antes** (desde la app 0.6.13, D265): desde **una hora antes** del turno, el inicio muestra la tarjeta **«¿Ya llegaste a tu puesto?»** con el botón **«Reportar mi llegada»**. Tan temprano la llegada **no se marca sola**: hay que tocar el botón. La app toma una sola ubicación, la de ese momento. Cuando la llegada queda registrada, empieza el envío del turno. Quien todavía está trabajando el turno anterior puede marcar desde 10 minutos antes, como siempre.

   **Quien sale** no marca nada: su salida es la llegada de su relevo (D178). Cuando su relevo ya marcó y él se va, la app deja de enviar su ubicación y muestra su próximo turno.

   **Si se queda en doble turno** (D273): cuando se lo autorizan, en el inicio le sale otra vez **«Reportar mi llegada»**. Si se queda, lo toca dentro de la sede: recién ahí cubre el puesto y cuentan sus horas extras. No se marca sola. Si no se queda, no toca nada y avisa al operador. Desde la app 0.6.18 la tarjeta dice **«¿Te quedas en doble turno?»**; en las anteriores (0.6.12 a 0.6.17) sale el botón de siempre. Si tenía la app cerrada, puede tardar hasta una hora en enterarse: conviene llamarlo y que la abra.
2. **Al llegar a la sede**, casi siempre la llegada se valida sola y le llega la notificación **«Llegada validada»**. Si no, toca **«Reportar mi llegada»**: la app toma su ubicación de ese momento (hasta 25 segundos) y muestra lo que decidió el servidor, por ejemplo «Todavía estás fuera de la zona de la sede» o «Tu GPS no está preciso», con **«Intentar de nuevo»**. El botón aparece solo mientras le falta llegar: cuando la llegada queda registrada, desaparece (lo decide el servidor, D197).

   **Si a un agente no le aparece el botón**, mira qué dice su tarjeta del turno:
   - «Tu llegada está registrada»: ya se marcó sola; no tiene que hacer nada.
   - «Tu próximo turno», y falta más de una hora: todavía no se puede marcar. Si falta menos de una hora, que pulse «Actualizar». Si sigue sin salirle, su app es anterior a la 0.6.13 o todavía está en el turno anterior: le saldrá 10 minutos antes.
   - Otro día u otra hora, o «No tienes turnos programados por ahora»: revisa su turno en **Programación → Semana**.
   - «Retén»: le aparece cuando lo envían a un puesto.
   - «El puesto lo cubre…»: ya lo cubre otra persona; lo resuelve el operador.
   - Se queda en doble turno: el botón sale solo si ya está autorizado y el puesto sigue pendiente. Sale desde la hora en que empieza ese turno, no antes. Si otro lo cubrió, se retiró la autorización o pasaron sus horas, ya no sale. Si le toca marcar su propio turno, primero sale el suyo: desde dos horas antes de su turno ya no se le ofrece el doble que no marcó.
   - «La app no usará tu ubicación»: no aceptó el aviso; tiene que pulsar «Ver o cambiar mi respuesta».
   - Nada de eso: que pulse **«Actualizar»**.

3. **Relevo de equipos:** el botón **«Relevo de equipos»** aparece cuando la llegada ya está registrada. Marca lo que recibió y responde si recibe arma. Lo que no marque se avisa a la base como faltante; su relevo sigue normal. Una vez registrado, el botón desaparece.
4. Al terminar el turno, el envío se detiene solo y la notificación desaparece.

**Lo que ve el agente en el inicio** (tarjeta «Tu ubicación en el turno»)

- **Enviando:** todo bien; dice cada cuánto se envía y la hora del último envío.
- **En espera:** por ejemplo, un retén al que todavía no envían a cubrir. No se usa el GPS; cuando lo envían, empieza solo.
- **Atención:** sin conexión (lo tomado se guarda y se envía solo al volver la señal) sin GPS (salir a un lugar abierto y revisar que esté encendido) o celular sin espacio (borrar fotos o videos: mientras tanto no se puede guardar su ubicación).
- **Detenido:** el envío no está funcionando (por ejemplo, después de reiniciar el celular). Botón **«Empezar a enviar mi ubicación»**.
- **Falta el permiso de ubicación precisa:** lleva a la revisión del celular.

**Avisos que puede recibir el agente**

- **«Tu turno empieza pronto»:** 9 minutos antes de su turno, si ya abrió la app antes y conocía ese turno. **Hay que tocarlo y abrir la app:** desde Android 11 el envío de la ubicación solo puede empezar con la app en pantalla. Cuando sale «Turno en curso», ya se puede guardar el celular.
- **«Tu turno sigue: toca para continuar»:** el celular se reinició o la marca cerró la app. Al tocarla, el envío vuelve a empezar.
- **«Te autorizaron un doble turno»** (desde la app 0.6.18): si se queda, abre la app dentro de la sede y toca «Reportar mi llegada». Avisa una sola vez por cada doble turno.
- **«Llegada validada».**
- **«Este celular ya no está registrado»:** la base bloqueó la app o se activó otro celular. La app borra sus datos; hay que pedir un código nuevo (7.9).

**Lo que ve la base.** En el tablero, la ubicación, el estado del celular (GPS, permiso, ahorro de batería y versión) y la llegada validada «por sistema (app)». En la bitácora, las llegadas validadas por la app y el relevo de equipos con lo faltante.

**Importante.** Sin abrir la app, el envío no puede empezar: Android no lo permite con el permiso «mientras se usa la app», el único que pide la app (nunca «todo el tiempo»). Si un agente no la abre, la base lo ve sin ubicación y lo resuelve como siempre (llamada o excepción con motivo).

## 7.12 Reportes y confirmación de asistencia en la app (F2.3)

**Reporte en cada ronda.** Las rondas son las de siempre (de día 10:00, 13:00 y 16:00; de noche 21:30, 00:00, 02:30 y 05:00; las cambia el administrador en «Reportes y alertas»). Le tocan a quien está en servicio: desde que su llegada queda registrada (D141).

1. A la hora de la ronda **el celular suena como despertador**, con una alarma fuerte y vibración, aunque esté en silencio o en vibración (D199, D203), y aunque la app esté cerrada o la pantalla apagada. El sonido lo pone la propia app: mientras suena, sube el volumen de alarma al máximo y al callarse lo deja como estaba. Se calla al abrir la app o al quitar su aviso. Suena unos 30 segundos y vuelve a sonar cada minuto hasta que el agente envía su reporte o se cierra la ronda (10 minutos).
2. El agente abre la app y toca **«Enviar mi reporte»** desde su puesto. La app manda su ubicación de ese momento y **el servidor decide** si vale: dentro de la geocerca y con el GPS preciso. Si no vale, la app dice por qué («Estás fuera de la zona de la sede», «Tu GPS no está preciso») y ofrece **«Intentar de nuevo»** mientras la ronda siga abierta.
   **Desde la app 0.6.8 (D248)** el reporte se decide siempre con la ubicación del GPS de ese momento. Si el celular tiene activada una ubicación simulada, la app le dice que la desactive (D247).
   **Mientras se envía (desde la app 0.6.7, D244)** la app dice qué está haciendo: «Buscando tu ubicación… puede tardar hasta 25 segundos. No cierres la app.» y luego «Enviando tu reporte…». Bajo techo el GPS tarda: es normal. Si el agente cierra la app antes de ver la respuesta, el reporte queda guardado y sale solo en el siguiente envío.
3. **Sin señal:** el reporte queda guardado con la hora en que lo hizo y se envía solo cuando vuelve la señal. Si llega con la ronda ya cerrada, no se acepta solo: la consola lo muestra junto a la alarma («Reporte tardío: lo hizo a las 13:04 sin señal; llegó a las 13:16») y **decide quien la atiende** (D198).

En la consola, en «Reportes y alertas», el reporte aparece con ✔ como con el Simulador; el tardío aparece con ⏱.

**Confirmación de asistencia.** Dos horas antes de su turno (editable en «Reportes y alertas»), **el celular suena aunque la app esté cerrada**: «¿Asistirás a tu turno?». **Desde la app 0.6.19 (D280)** suena más bajo que las rondas: a la mitad del volumen, 20 segundos y como mucho 2 veces (al abrirse y a los 15 minutos). Si en la «Revisión del celular» falta «Alarmas y recordatorios», puede sonar con el volumen de alarma que tenga el celular: hay que activarlo. Con una app anterior suena como antes: al máximo y cada 15 minutos. En la app responde:

- **«Sí, asistiré»**.
- **«No asistiré»**: escribe el motivo (al menos 5 letras). El centro de control lo ve de inmediato; no reemplaza el permiso formal.

Si no responde, el aviso queda en el celular sin sonar y, 50 minutos antes del turno, salta la alerta del centro de control (D200). Puede cambiar su respuesta hasta que empieza el turno. La confirmación **no usa la ubicación** y funciona aunque el agente no haya aceptado el aviso de ubicación.

**Batería sin restricciones, desde la app 0.6.20** (D286). Google Play ya no deja que la app lo pida con un cuadro de «Permitir»: se cambia a mano. A quien ya lo tenía no se le pierde al actualizar. En **Revisión del celular → Batería sin restricciones** están los pasos:

1. Toca **«Abrir los ajustes de batería»**.
2. Si no ves la app, toca el filtro de arriba y elige **«Todas las apps»**.
3. Busca la app y tócala.
4. Elige **«No optimizar»** o **«Sin restricciones»** (cambia según el celular) y confirma con «Listo» si aparece ese botón.
5. Si sale **«Permitir uso en segundo plano»**, **no lo apagues**; si está apagado, préndelo primero. Toca una vez las letras, no el interruptor, y en la pantalla que se abre elige «Sin restricciones». Apagado, el celular puede cortar el envío de la ubicación.
6. Vuelve a la app: debe decir **«Listo»**. Si sigue diciendo «Falta», no quedó hecho y el celular puede cerrar la app en pleno turno.

En **Samsung** se apaga el interruptor de la app en la lista, y en **Huawei y Honor** las opciones se llaman «Permitir» y «No permitir»: la app muestra los pasos de cada marca.

Quien instale la app a los agentes debe comprobar ese «Listo» en cada celular.

**Para que suene bien** (Revisión del celular): notificaciones permitidas, «Alarmas y recordatorios» permitido, **sonido de «Reportes y asistencia»** activado y el **volumen de alarma** del celular por encima de cero. En «Sonido de las alarmas», el botón **«Probar la alarma (5 segundos)»** la hace sonar: cada agente debe oírla fuerte y sentir la vibración en su celular, porque la app no puede comprobar sola que el celular la deje sonar. En los Xiaomi, además, «Inicio automático» activado y la app con candado en las apps recientes. Android muestra el ícono del despertador con la hora de la próxima alarma de la app: es normal.

**Límite conocido.** Si el celular se reinicia sin internet, la app no puede saber la hora del servidor y no suena hasta que vuelva a conectarse (D201). Para eso están la alarma por reporte omitido y la alerta de los 50 minutos en la consola.

## 7.13 Emergencia y ocurrencias en la app (F2.4)

**Emergencia.** El botón rojo **«EMERGENCIA»** está siempre arriba del inicio: también fuera de turno y aunque el agente no haya aceptado el aviso de ubicación.

1. Al tocarlo se abre la confirmación (es el segundo toque, para que no salga por error). Puede escribir qué pasa, si puede; no es obligatorio.
2. **En su turno**, toca **«Enviar emergencia»**: va con su ubicación de ese momento. **Fuera de turno**, elige **«Enviar con mi ubicación»** o **«Enviar sin ubicación»**: es solo esa vez, no un rastreo (D204).
3. La pantalla dice cómo va: **Recibida** («Te van a llamar») y, cuando alguien la atiende en la consola, **Atendida**, con lo que escribió. Con la app abierta se actualiza sola.
4. **Sin señal**, la app sigue intentando cada 5 segundos, y sola en el fondo hasta 30 minutos. Si está puesto el número de la central, el botón **«Llamar a la central»** abre el teléfono con el número marcado.
5. **Desde la app 0.6.10** (D259): la app dice **«Recibida»** solo cuando el servidor confirmó esa emergencia. Si se cierra la app, la emergencia se envía sola cuando vuelve la señal, también fuera del turno (con el celular en reposo, Android puede demorarlo unos minutos). Si pasan 30 minutos sin poder enviarla, o el servidor la rechaza, la pantalla y una notificación dicen **«Tu emergencia NO salió: llama a la central»**. Si el agente toca EMERGENCIA otra vez mientras la primera sigue esperando señal, se envía una sola: con la hora de la primera, los dos textos juntos y la ubicación más reciente.
6. **Desde la app 0.6.11** (D263): la notificación **«Tu emergencia NO salió: llama a la central»** llega aunque el celular **siga sin señal**, con la app cerrada o el celular en el bolsillo, más o menos un minuto después de los 30 minutos. Respeta el modo silencioso, para no delatar a un agente escondido: en silencio aparece, pero no suena. **Límites:** con el celular apagado, avisa al encenderlo; si se usó «Forzar detención», o si la marca cierra la app (por ejemplo, un Xiaomi sin «Inicio automático»), avisa al volver a abrirla; sin «Alarmas y recordatorios» permitido, puede tardar varios minutos más.
7. **Desde la app 0.6.13** (D267): cada vez que el agente toca EMERGENCIA es una emergencia nueva. Si la anterior todavía esperaba señal, la nueva la reemplaza y lleva todo junto: lo que escribió ahora, a qué hora pulsó antes y lo que escribió antes («Entraron dos · Pulsó también a las 18:05 · Me amenazan»); llega una sola alarma, con la hora de la última pulsación (esto cambia lo que decía el punto 5), y los 30 minutos del aviso «NO salió» se cuentan desde esa última pulsación. Si la anterior ya había llegado, vale la regla de siempre: sin atender no suena otra; ya atendida, suena una nueva. La pantalla dice **«Tu ubicación se envió»** solo de la ubicación que de verdad salió, y **«Atendida»** solo cuando el centro de control atendió esa emergencia. Con la app abierta en la emergencia, el celular no suena «Tu emergencia llegó»: lo dice la pantalla.

**Ocurrencia.** En el inicio, **«Reportar una ocurrencia»**: escribe qué pasó (al menos 5 letras) y, si ayuda, toma hasta 3 fotos con **«Tomar una foto»** (se abre la cámara del celular). Toca **«Enviar al centro de control»**. Sin señal, queda guardada en el celular con sus fotos y se envía sola después. En el inicio, **«Tus ocurrencias»** muestra las de la última semana: «Recibida» y, cuando la atienden, «Respondida» con la respuesta.

**El número de la central** lo pone el administrador en **Configuración → «App del agente»** (solo números, con o sin +51; vacío quita el botón).

En la PC de pruebas: el Simulador sigue enviando emergencias y ocurrencias de prueba sin celular.

## 7.14 Mi semana, mis horas y la ayuda en la app (F2.5)

**«Mi semana»** (en el inicio): la programación del agente de **hoy y los 7 días siguientes**. Cada día dice si trabaja (de día o de noche, con su sede, dirección y horario), si es retén de su zona o si es su día libre (descanso, permiso, descanso médico, vacaciones o feriado libre). Un día «Sin programar» le pide consultar con la base. De madrugada, el primer día es el turno de noche que está trabajando. Si la base cambia la programación, el agente lo ve al tocar **«Actualizar»**.

**«Mis horas»** (en el inicio): su mes en curso, **del día 1 a hoy**, semana por semana (la de hoy primero). Arriba, el total del mes: días trabajados, horas normales y horas extras, y sus faltas y días libres. Cada día trabajado cuenta **12 horas normales** (D210); las extras son las horas autorizadas de sus dobles turnos en los que su llegada quedó registrada. Cada día muestra su hora de ingreso y de salida, como en el tareo. Si el centro de control corrigió un día, dice «corregido por el centro de control» (sin quién ni por qué). Lo que ve es siempre lo último: si hay un error, que lo consulte con su supervisor.

**Colores** (D212): la app es siempre clara, aunque el celular esté en modo oscuro. El botón **azul lleno** es lo que toca hacer ahora; los **grises con borde** llevan a otra pantalla o actualizan; los textos **azules subrayados** son enlaces (ayuda, volver sin cambiar); el **rojo** es la emergencia.

**Ayuda:** en cada pantalla de la app, **«¿Cómo se usa esta pantalla?»** (debajo de «CECOM SISOL · Agente») muestra para qué sirve y los pasos. Se cierra con «Ocultar la ayuda» o al cambiar de pantalla.

**Topes de envío** (D213, desde la app 0.5.2): cada agente puede enviar hasta **20 reportes en 15 minutos** y **10 ocurrencias por hora**. Si pasa el tope, la app los guarda en el celular y los envía sola después: en la consola llegan un poco más tarde, con su hora. La emergencia sigue con su propio límite (5 en 10 minutos: la sexta le dice «Si sigues en peligro, llama a la central»).

## 8. Solicitudes y bitácora

**Solicitudes:** los dobles turnos, los cambios de sede y las coberturas de puestos sin asignar (7.2.5), pendientes y resueltos en las últimas 24 horas. Quien debe decidir ve **Autorizar** y **Rechazar** (el motivo es opcional al rechazar). Quien pidió puede **Retirar** mientras siga pendiente. Un doble turno autorizado que el agente todavía no marcó también se puede **Retirar**: lo hace quien lo pidió o quien puede autorizarlo. En los dobles turnos, «Detalle» dice si falta que marque, a qué hora marcó y a cuántos metros, a qué hora terminó o si no marcó. El de quien no tiene celular dice «falta registrar que se quedó» y, después, «registrado a mano», con la hora y «sin ubicación comprobada».

**Urgencia:** si una solicitud lleva **10 minutos** sin respuesta, un supervisor de **otra zona** la ve en «Urgentes de otras zonas» y puede autorizarla escribiendo por qué. Solo ve esa solicitud, no el resto de la otra zona. La urgencia no sirve para rechazar.

**Bitácora:** todo lo que pasa, por día, lo más reciente primero. El operador escribe notas; el supervisor ve los registros de las sedes de todas las zonas, pero no los de administración (usuarios, personal, importaciones). Un registro equivocado no se borra: el **administrador** lo anula con un motivo y queda un registro nuevo que apunta al original. **Verificar integridad** comprueba que nadie alteró ni borró registros.

**Simulador (solo PC de pruebas):** mientras no existe la app del celular, crea un turno con agentes ficticios y envía ubicaciones ficticias («dentro», «cerca pero fuera», «lejos», «mala precisión»). No existe en el sistema real.

## 9. Reglas de seguridad que conviene conocer

- **5 intentos fallidos** bloquean el usuario **15 minutos**, aunque después escriba la clave correcta.
- El mensaje de error es siempre el mismo («Usuario o clave incorrectos…»): así nadie puede averiguar qué usuarios existen.
- Demasiados intentos fallidos desde una misma conexión detienen esa conexión por 10 minutos.
- Como máximo **3 sesiones abiertas** por persona; al abrir una cuarta se cierra la más antigua.
- Cada alta, bloqueo, baja, cambio de rol y restablecimiento de clave queda en la **bitácora**, que no se puede editar ni borrar. Las claves nunca se escriben en ella.
- Nunca compartas tu usuario. Cada persona debe tener el suyo: la bitácora dice quién hizo cada cosa.

## 10. Problemas frecuentes

| Qué pasa | Qué hacer |
|---|---|
| «Usuario o clave incorrectos» y estás seguro de la clave | Puede estar bloqueado por intentos: espera 15 minutos o pide al administrador «Desbloquear» |
| La clave temporal no funciona | Vence a los 60 minutos: pide otra al administrador |
| «La página venció. Recárgala e intenta de nuevo» | Pulsa F5 y vuelve a escribir tus datos |
| El sistema te saca a la pantalla de ingreso | Pasaron 15 minutos sin uso, o el administrador bloqueó o cambió tu cuenta |
| El administrador olvidó su clave y no hay otro administrador | En una instalación de prueba: borra todo y reinstala (sección 2). En operación real se resolverá con un procedimiento de recuperación que se definirá antes del despliegue |
| «No hay una lectura reciente del celular» | El agente no envió ubicación en los últimos 5 minutos. En la PC de pruebas, envíala desde el Simulador |
| No aparece nadie para doble turno | Solo puede quedarse quien trabajó en esa sede el turno anterior y está libre ahora |
| En un doble turno el agente aparece «sin señal» | Llámalo y pídele que abra la app: ve su doble turno y el envío se reanuda solo. Si ya lo marcó, no lo marca otra vez. Al terminar sus horas la app deja de enviar y el agente sale del Mapa; si el turno sigue, el puesto vuelve a pendiente y hay que cubrirlo |
| Autoricé un doble turno y el puesto sigue pendiente (o «Sin relevo») | Es así a propósito (D273): falta que el agente toque **«Reportar mi llegada»** dentro de la sede. Llámalo y pídele que abra la app; si el turno todavía no empieza, el botón le sale a la hora de inicio. Si no se queda o su celular falla, el operador no puede marcar por él: cubre el puesto con otro. Si está marcado «No tiene celular», regístralo tú con «Registrar que se quedó…» (7.0) |
| A un agente le robaron el celular y no puede marcar su llegada | El administrador lo marca en Programación → Personal («No tiene celular…») y en su puesto te sale «Registrar ingreso a mano…» (7.0) |
| Registré a mano una hora equivocada | En el mismo puesto, «Corregir la hora…» o «Anular el ingreso…». Si el turno ya pasó, entra por «Otro turno»: el operador tiene 2 días; después, solo el administrador |
| Le di su celular nuevo y sigue diciendo «No tiene celular» | La marca se quita sola cuando **activa** la app con su código. Pulsa «Actualizar estado» en su panel |
| El puesto estaba cubierto por un doble turno y volvió a pendiente | Terminaron las horas autorizadas y el turno sigue. La tarjeta dice quién dobló y hasta qué hora. Cúbrelo otra vez |
| `http://localhost:8080` no abre | Abre Docker Desktop y espera «Engine running»: desde la versión 0.4 el sistema se enciende solo. Si no, ejecuta `instalar.bat` |
| «Confirmar llegada» dice que aún no llega una ubicación del retén | Su celular debe enviar una ubicación DESPUÉS de que lo enviaste. En la PC de pruebas, envíala desde el Simulador |
| «Demasiados intentos desde esta conexión» | Espera 10 minutos |

## 11. Próximos capítulos

Se agregarán al terminar cada fase: acceso de los supervisores por zonas y turno; correcciones del tareo e intercambio con Excel; reportes y alertas; ocurrencias, emergencia y televisor; app Android del agente; operación en la nube.
