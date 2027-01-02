# Google Play: ficha, formularios y video

Borrador del 2027-01-02 (hora de Lima) para la app 0.6.21. **Nada de esto se ha enviado a Google.** El nombre lo decidió el usuario el 2027-01-02: **CECOM Control**. Los textos los aprueba él; lo legal, el abogado.

Lo de la Ayuda de Google Play se leyó a través del buscador: desde esta sesión no abre `support.google.com`. Antes de enviar, comparar cada respuesta con lo que pregunte la consola.

## 1. Ficha de la tienda

| Campo | Texto propuesto | Límite |
|---|---|---|
| Nombre | CECOM Control | 30 letras |
| Descripción corta | Turno del agente de vigilancia: llegada, rondas, ubicación y emergencia. | 80 letras |
| Categoría | Empresa | — |
| País | Perú | — |
| Precio y anuncios | Gratis, sin anuncios ni compras | — |
| Correo y teléfono públicos | [DE LA EMPRESA TITULAR] | — |
| Política de privacidad | [DIRECCIÓN DE LA PÁGINA] | — |

### Descripción completa

> CECOM Control es una app de control de personal para empresas de vigilancia. Solo la usan agentes registrados por su empresa: para entrar necesitas el código que ella te entrega.
>
> QUÉ HACE CON TU UBICACIÓN
> Registra y envía tu ubicación exacta al centro de control de tu empresa durante tu turno, también con la app cerrada o la pantalla apagada. Empieza cuando tocas «Empezar mi turno» (desde 10 minutos antes) o cuando reportas tu llegada (desde 1 hora antes). Mientras lo hace, tu celular muestra una notificación fija, si permites las notificaciones.
>
> Fuera de tu turno no sigue tu ubicación. Si pides ayuda en una emergencia fuera de turno, tú eliges si enviarla; aunque elijas que no, el centro de control puede ver la última que ya tenía de los 10 minutos anteriores.
>
> Antes de usar tu ubicación, la app te explica cómo la usa y te pide aceptar. Puedes cambiar tu respuesta cuando quieras.
>
> QUÉ PUEDES HACER
> • Confirmar si irás a tu turno.
> • Reportar tu llegada a la sede.
> • Registrar los equipos que recibes en el relevo.
> • Responder tus rondas, con una alarma que te avisa.
> • Reportar ocurrencias con texto y fotos.
> • Pedir ayuda con el botón EMERGENCIA.
> • Sin señal, tus ubicaciones, rondas y ocurrencias se guardan y se envían cuando vuelve; una emergencia se intenta enviar por 30 minutos. Para la llegada, los equipos y la asistencia necesitas internet.
>
> QUÉ NECESITAS
> • Un celular con Android 8 o superior, GPS e internet.
> • Estar registrado por tu empresa y tener tu código de activación.
>
> El botón EMERGENCIA avisa al centro de control de tu empresa. No reemplaza a la policía, los bomberos ni el servicio médico.
>
> No es una app del gobierno. No tiene publicidad y no vende tus datos.

No usar las palabras «espiar», «vigilar en secreto» ni «oculto», y no enlazar a la página donde hoy se descarga la app.

### Imágenes

| Imagen | Medida | Estado |
|---|---|---|
| Icono | 512 × 512, PNG con transparencia | Hecho: `graficos/icono-512.png` |
| Gráfico destacado | 1024 × 500, PNG sin transparencia | Hecho, con el nombre nuevo: `graficos/destacado-1024x500.png` |
| Capturas de celular | De 4 a 8, de 1080 × 1920 | Faltan: se toman con datos inventados y el nombre nuevo |

## 2. Seguridad de los datos

Respuestas generales:

| Pregunta | Respuesta |
|---|---|
| ¿Recopila datos? | Sí |
| ¿Todo viaja cifrado? | Sí |
| ¿Se puede pedir el borrado? | **Hoy no hay cómo.** Responder «sí» solo cuando existan el correo o la página de solicitud y alguien que la atienda |
| ¿Se puede crear una cuenta en la app? | No: la crea la empresa. Sí se entra con una cuenta creada fuera de la app |
| ¿Se comparten con terceros? | No, si solo los ve la empresa. Google Cloud los guarda por encargo. **Si los ve una entidad cliente, volver a revisar** |

Datos que se declaran como recopilados. Ninguno se usa para publicidad ni para análisis:

| Tipo en el formulario | Qué es en la app | Para qué | ¿Obligatorio? |
|---|---|---|---|
| Ubicación precisa y aproximada | Ubicación durante el turno, la llegada, las rondas y la emergencia | Funciones de la app; seguridad | Opcional: se puede no aceptar |
| Nombre | El nombre visible del celular, que puede llevar el de la persona. Nombres y apellidos los carga la empresa; la app no los envía | Administrar la cuenta | Obligatorio |
| ID de usuario y otra información personal | Número de documento | Administrar la cuenta | Obligatorio |
| Teléfono | Lo carga la empresa en la consola; la app no lo pide | No se declara si la app no lo envía | — |
| Información de salud | El motivo de «No asistiré» puede mencionar una enfermedad | Funciones de la app | Opcional: solo se pide a quien avisa que no irá. Ahí es obligatorio (mínimo 5 letras), pero no tiene que ser de salud |
| Fotos | Las que toma al reportar una ocurrencia | Funciones de la app | Opcional |
| Otro contenido del usuario | Textos de ocurrencias, emergencias y comentarios | Funciones de la app | Opcional |
| Otras acciones en la app | Asistencia, llegada, rondas, equipos y arma recibidos, respuesta al aviso | Funciones de la app | Obligatorio |
| Diagnóstico | Batería, GPS, permisos, ahorro de batería, versión de la app y si la ubicación es simulada | Funciones de la app | Obligatorio |
| ID del dispositivo u otros | Marca, modelo y versión de Android; dirección de internet al intentar activar la app, guardada 90 días (confirmar en la consola en qué tipo va) | Administrar la cuenta; seguridad | Obligatorio |

## 3. Declaraciones

**Ubicación precisa. Qué funciones la usan:**

> El agente de vigilancia comparte su ubicación en tiempo real con el centro de control de su empresa durante su turno. Se usa para registrar su llegada, comprobar que está en el puesto asignado, responder las rondas, avisar si sale del puesto y enviar ayuda en una emergencia.

**Por qué no basta la aproximada ni el botón de ubicación:**

> La ubicación aproximada abarca varios kilómetros cuadrados y no permite saber si el agente está en su puesto ni a dónde enviar ayuda. El botón de ubicación sirve para pedidos de una sola vez; aquí se comparte de forma continua durante un turno con hora de inicio y de fin.

No usar la palabra «geocerca» como motivo: deja de ser un uso aprobado el 27/01/2027.

**Servicios en primer plano:**

| Tipo | Para qué | Si Android lo detiene |
|---|---|---|
| Ubicación | Compartir la ubicación durante el turno, con notificación fija | El centro de control deja de ver al agente y no sabe si necesita ayuda |
| `systemExempted` | Hacer sonar a su hora la alarma de la ronda y la que pide confirmar la asistencia al próximo turno | El agente no se entera |
| `shortService` | Segundo intento de la misma alarma, de menos de 3 minutos | Igual que el anterior |

**Herramienta de monitoreo:** la app lleva la marca `isMonitoringTool` con el valor `enterprise_management` (empresas que siguen a sus empleados). Falta confirmar en la página de Google (`answer/12955211`) en qué lugar del manifiesto va; no moverla antes.

**Otras:**

| Declaración | Respuesta |
|---|---|
| App del gobierno | No |
| Anuncios | No |
| Público | Solo 18 años o más. No marcar la casilla que bloquea a menores: puede dejar fuera a agentes con la edad mal puesta en su cuenta |
| Clasificación de contenido | Sin violencia, sexo ni apuestas. Comparte la ubicación del usuario: sí, con su empresa |
| Salud | No es una app de salud |
| Funciones financieras | Ninguna |

## 4. Acceso para el revisor de Google

**Todavía no se puede dar.** Google pide un acceso que no venza y que funcione desde cualquier país. Hoy se entra con un código de un solo uso y la llegada exige estar en una sede de Lima. La propuesta es un servidor de demostración aparte, con datos inventados (unos US$ 24 al mes, precio de lista). Lo decide el usuario.

## 5. Guion del video

Se graba cuando el servidor de demostración esté listo y el aviso aprobado por el abogado ya salga en la app. Se sube a YouTube como «no listado». Datos inventados: ningún nombre, documento ni sede real.

**Video 1: ubicación (unos 30 segundos)**

| Segundos | Qué se ve | Texto en pantalla |
|---|---|---|
| 0–6 | El aviso «Uso de tu ubicación». Se marca «He leído» y se toca «Acepto» | The app explains location use and asks for consent |
| 6–10 | En «Revisión del celular» se toca «Permitir ubicación» y se elige «Mientras se usa la app», con ubicación precisa | Location permission |
| 10–17 | El agente toca «Empezar mi turno» | The guard starts sharing location for the shift |
| 17–24 | La notificación fija. Se sale de la app y se apaga y enciende la pantalla: la notificación sigue | Sharing continues with a visible notification |
| 24–30 | El centro de control ve al agente en el mapa. Al terminar el turno, la notificación desaparece | It stops when the shift ends |

**Video 2: alarma de la ronda (unos 15 segundos)**

| Segundos | Qué se ve | Texto en pantalla |
|---|---|---|
| 0–8 | Pantalla apagada. Llega la hora de la ronda y suena la alarma | The patrol alarm rings on time |
| 8–15 | El agente la detiene y responde la ronda | The guard stops it and reports the patrol |

Antes de grabar: permitir las notificaciones en los ajustes de Android, cerrar las demás apps y activar «No molestar» permitiendo las alarmas. En «Revisión del celular» deben salir «Listo» las notificaciones, la batería, «Alarmas y recordatorios» y «Sonido de las alarmas».

## 6. Qué está decidido y qué falta

**Decidido por el usuario el 2027-01-02:**

1. **El nombre:** CECOM Control, sin SISOL, en la app y en la consola.
2. **Cómo empieza el envío:** con un botón «Empezar mi turno». Google pide que sea la continuación de algo que el usuario hizo, y que él pueda detenerlo.
3. **La cuenta:** de la empresa. No tiene página web; Google la exige.
4. **La venta:** a otras empresas.

**Falta decidir:**

1. **El servidor de demostración** para el revisor.
2. **Qué pasa si el agente niega las notificaciones.** Google exige un aviso fijo a la vista mientras se comparte la ubicación, y sin ese permiso la notificación no se ve en el panel.
3. **Datos que se podrían dejar de enviar:** el porcentaje de batería, que no se muestra en la consola («Diagnóstico» se declara igual por el GPS y los permisos), y el nombre visible del celular, que la consola usa para reconocerlo. Sin ese nombre no habría que declarar «Nombre».
4. **Cómo se atiende un pedido de borrado de datos.** Hoy el sistema no puede borrar los datos de una persona.
