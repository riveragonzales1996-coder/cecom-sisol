# Revisión hostil del demo HTML (referencia de diseño)

Fecha: 2026-12-03. Archivo revisado: demo «Centro de Control Base» (3.635 líneas).
Conclusión: **el demo sirve solo como referencia visual y como catálogo de sedes. Su lógica NO se copia.**

## 1. Claves y secretos (punto 25 de tu lista)

| Qué encontré | ¿Hay que revocar algo? |
|---|---|
| Ninguna clave de API ni token (búsqueda de `key`, `token`, `AIza…`, `sk_…`). | No hay claves que revocar. |
| 7 contraseñas escritas en el código y visibles en la pantalla de ingreso, de los usuarios `admin`, `operador1`, `sup_norte`, `sup_sur`, `sup_este`, `sup_centro` y `agente_ate` (demo, líneas 167–221 y 1608–1614). No se copian aquí a propósito. | **Considéralas públicas.** Si alguien usó alguna de esas contraseñas en otro sistema real (correo, Windows, WhatsApp Web, router), cámbiala hoy. El sistema nuevo no las usará. |
| Si el demo se publicó en internet (GitHub Pages, Netlify, Drive compartido), cualquiera pudo verlas. | Retíralo o déjalo marcado como DEMO sin datos reales. |

## 2. Fallas encontradas (con severidad)

| # | Falla | Severidad | Dónde | Qué hace el sistema nuevo |
|---|---|---|---|---|
| 1 | **Puerta trasera:** cualquier DNI de agente entra con la clave `123456`. | Crítica | `authenticateUser`, línea 1796 | Solo se acepta el hash Argon2id del usuario. Prueba automática lo verifica. |
| 2 | **Mueve la ubicación de los agentes** en 8 lugares (reportar relevo, ping, IVR, validar, «sincronizar agentes», SMS GPS). | Crítica | líneas 2010, 2044, 2410, 2419, 2646, 2975, 3043, 3311 | Prohibido por regla. La ubicación solo llega de lecturas del celular y nunca se modifica. Una prueba busca en el código cualquier escritura de coordenadas de agentes. |
| 3 | Validar relevo con agente fuera de geocerca lo «acerca» y lo pone en verde. | Crítica | `validateSedeRelevoDirectly` | Fuera de geocerca solo con excepción del OPERADOR con motivo escrito, marcada y en bitácora. |
| 4 | Contraseñas guardadas en texto legible, mostradas en la tabla de usuarios y **escritas en la bitácora** al restablecerlas. | Crítica | líneas 1916, 1950, 1952 | Hash Argon2id; la clave temporal se muestra una sola vez y nunca se registra. |
| 5 | Todo vive en el navegador (`localStorage`): cualquiera con el navegador abierto puede cambiar datos, roles o bitácora. | Crítica | `saveDatabase` | Todo en el servidor con permisos verificados en cada petición. |
| 6 | Permisos solo en pantalla (botones ocultos). | Crítica | `enterApplicationShell` | Permisos en el servidor con tabla configurable y prueba por cada celda rol × acción. |
| 7 | XSS: 17 usos de `innerHTML` con nombres, observaciones, notas de bitácora y popups del mapa sin sanear. | Alta | tablas, popups, toasts | Se pinta siempre como texto (`textContent`), CSP estricta. |
| 8 | Bitácora: «Anular» modifica el registro original, sin motivo y sin dejar rastro. | Alta | `annulBitacoraEntry` | Anular crea un registro nuevo con motivo; la base rechaza UPDATE/DELETE; cadena de hashes. |
| 9 | Fases de relevo y pulso omitido se simulan con botones manuales. | Alta | `setRelevoPhase`, `simulatePulsoTimeout` | Las calcula el servidor con la hora real. Sin botones de simulación. |
| 10 | Mapa satélite+calles usa **tiles de Google** sin licencia. | Alta (legal) | línea 2528 | Eliminado. Las 4 vistas salen de Esri con clave en el servidor. |
| 11 | Vistas calle y oscura usan CARTO (uso comercial requiere licencia). | Media (legal) | líneas 2534, 2540 | Reemplazado por Esri (calles y gris oscuro). |
| 12 | Supervisor puede editar geocercas. | Alta | `canUserEditGeofence` | Solo ADMIN (según tu prompt). |
| 13 | «En tránsito» con distancia fija de 650 m. | Media | `recalculateAgentsForSede` | 3 × radio (configurable). |
| 14 | Retén de otra zona si no hay en la misma. | Media | `openContingencyModal` | Solo misma zona; si no hay, se avisa y se ofrece doble turno. |
| 15 | Horas extras se suman por sede, no por agente; un doble clic las duplica; acepta números fuera de 1–12 si se manipula. | Alta (planilla) | `executeDoubleShift` | Por agente + fecha operativa + turno, único en la base, 1–12 validado en el servidor. |
| 16 | Excel sin protección contra inyección de fórmulas; incluye DNI y celulares a cualquier rol. | Alta | `exportToExcel` | Excel generado en el servidor; celdas que empiezan con `= + - @` se escriben como texto; columnas según permiso. |
| 17 | «Agentes en puesto» cuenta todos los agentes de una sede cubierta, aunque no estén. | Media | `updateKPIs` | Se cuenta por agente con relevo validado y lectura válida. |
| 18 | Pulso se acepta sin verificar geocerca. | Alta | `agentSendPulso`, `confirmPulsoManual` | Solo con lectura reciente, de buena precisión y dentro de geocerca. |
| 19 | «Silenciar alarma» no deja rastro. | Media | `dismissCriticalBanner` | Queda en bitácora (quién y cuándo). |
| 20 | Hora tomada del reloj de la PC. | Media | `getLimaTimeFormatted` | Hora del servidor. |
| 21 | Dependencias por CDN sin control de integridad (Tailwind CDN, unpkg, SheetJS). | Media | `<head>` | Todo incluido en el proyecto; Tailwind compilado. |
| 22 | Aviso al supervisor es solo un mensaje en pantalla. | Media | `executeDispatchReten` | Evento real (outbox) que n8n enviará en la fase siguiente. |

## 3. Funciones del demo que NO entran en la Fase 1
IVR y «Simular llamada entrante», simulador y bandeja de SMS, verificación SUCAMEC (modal bloqueante y KPI), licencia y serie de arma, botón «Reiniciar Demo», accesos rápidos, «Sincronizar agentes al nuevo pin», vista de app del agente dentro de la consola, acta de supervisión (supervisor es solo lectura). Ver `OPCIONES_PENDIENTES.md`.

## 4. Datos del catálogo
Las 32 sedes se extrajeron a `datos/sedes_demo.csv`. Coinciden zonas (Norte 8, Sur 9, Este 4, Centro 11) y dotación (70 diurno, 70 nocturno).
**Suposición:** los teléfonos siguen un patrón (`(01) xxx-11NN`) y parecen inventados; las coordenadas son aproximadas. Todo debe verificarse en campo antes de usarse en operación (columna `verificado_en_campo = NO`).
