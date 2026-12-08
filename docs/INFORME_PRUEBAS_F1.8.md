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
