# Informe de pruebas · F1.4 (primera parte): mapa, geocercas y retén con llegada

Fecha: 2026-12-07 · Rama `f1.4-mapa` · Versión 0.4.0-F1.4

**Esta revisión no reemplaza una auditoría independiente.** Antes de usar datos reales de personal hace falta la auditoría externa y la revisión legal.

## 1. Qué se construyó
- Pestaña **Mapa**: sedes y geocercas sobre OpenStreetMap; el servidor trae los cuadritos (D85).
- **Geocercas editables** con motivo, historial, vuelta a una versión o al original (D83).
- **Retén con llegada confirmada** (D76) y cancelación del envío con motivo.
- **Cambio de sede** autorizado por el administrador o el supervisor de la zona (D84).
- Encendido automático de los contenedores (D86).

## 2. Filtro 1 · estructura y ejecución
Seis filtros de GitHub en verde (ejecución 47851688337):

| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **213 de 213** (42 nuevas) + respaldo restaurado idéntico |
| Java | 59 unitarias + 41 de integración con PostgreSQL real; SpotBugs 0 |
| Seguridad | sin secretos; dependencias sin vulnerabilidades conocidas |
| Instalación con Docker | completa, igual que la guía |
| Instalador de Windows | preparación correcta |
| Prototipo | sin cambios, en verde |

## 3. Filtro 2 · seguridad y reglas

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Ver mapa: MAPA_VER; cambiar: GEOCERCA_EDITAR y zona (servicio y base). El supervisor ve y edita solo su zona; el operador solo ve; el televisor no ve el mapa. |
| 2 | Autenticación | OK (sin cambios; las rutas nuevas exigen sesión y ficha CSRF). |
| 3 | Inyección / XSS | OK. SQL con parámetros; todo texto con textContent; el mapa no usa ventanas emergentes con HTML. |
| 4 | Geocerca | OK. La distancia la calcula el servidor; la base rechaza una llegada fuera del radio y exige que la ubicación sea del celular del retén y posterior al envío. Ningún código mueve ubicaciones de agentes (lo vigila ProhibicionesTest). |
| 5 | Bitácora | OK. GEOCERCA_CAMBIADA, RETEN_DESPACHADO, RETEN_LLEGADA, RETEN_CANCELADO, RETEN_SIN_LLEGADA. Historial de geocerca y envíos de retén no se borran. |
| 6 | Excepciones | OK (sin cambios). |
| 7 | Secretos | OK. La clave de Esri, cuando exista, se quedará en el servidor. |
| 8 | Datos personales | OK. El mapa no muestra agentes; el navegador no contacta a terceros. |
| 9 | Transporte y respaldo | OK en pruebas; HTTPS se configura al desplegar (F1.9). |
| 10 | Casos límite | OK: dos personas editando la misma geocerca (versión); punto fuera de Lima; retén y cambio de sede en camino a la vez (cubre el primero que llega); titular que llega antes que el retén. |
| 11 | Dependencias | OK. Leaflet 1.9.4 incluido en el proyecto, con su huella (sin CDN). |
| 12 | Exportaciones | NO APLICA. |

### Hallazgos de esta revisión

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| H1 | Una persona con sesión podía pedir miles de cuadritos y hacer que OpenStreetMap bloquee al servidor | Media | `Teselas` | Freno: 2 descargas a la vez y 600 por minuto; solo Lima y zoom 10 a 19 | Corregido y probado |
| H2 | Tras reiniciar la PC el sistema no se encendía | Media | `docker-compose.yml` | `restart: unless-stopped` | Corregido |
| H3 | Un retén enviado que nunca llega y cuyo turno termina queda «en camino» | Baja | `envio_reten` | Pendiente: cerrarlo solo al terminar el turno (F1.7, con las alertas) | Pendiente |

## 4. Pendiente
- Vista satelital: cuenta de ArcGIS Location Platform de SISOL.
- Coordenadas verificadas de las 32 sedes (el usuario las copiará de Google Maps).
- Prueba del usuario en su PC (sección 5).

## 5. Cómo probarlo en tu PC
1. Pestaña **Mapa**: pulsa una sede, «Mover punto o cambiar radio…», arrastra el marcador, cambia el radio, escribe el motivo y guarda. Revisa el historial y prueba «Volver a esta versión».
2. **Simulador** → «Crear turno de prueba». En **Sedes y relevos**, en un puesto pendiente, «Enviar retén…». Debe decir «Retén en camino».
3. **Simulador**: elige a ese retén y envía una lectura «Dentro de la geocerca». Vuelve al puesto y pulsa «Confirmar llegada»: queda «Cubierto: retén».

## 6. Prueba en la PC del usuario (2026-12-07)
Claude copió la versión a `C:\cecom-sisol`, ejecutó `instalar.bat` y probó desde el navegador integrado, con la sesión del usuario:

| Prueba | Resultado |
|---|---|
| El mapa carga con las 32 sedes y las calles de OpenStreetMap | Bien |
| S31: arrastrar el punto (96 m), radio 80 → 120 m; sin motivo no guarda; con motivo guarda | Bien |
| Historial con quién, cuándo, motivo y metros; vuelta al punto original | Bien |
| Retén: al enviarlo queda «Retén en camino» y el puesto sigue pendiente | Bien |
| Confirmar llegada sin ubicación, y a 3 km: rechazado con explicación | Bien |
| Confirmar llegada a 45 m: «Cubierto: retén» | Bien |
| Cancelar el envío con motivo: el retén vuelve a estar disponible | Bien |
| Bitácora: todo registrado; integridad correcta | Bien |

Detalles corregidos tras la prueba: un error en la consola del navegador al abrir el mapa (no afectaba el uso), el texto «de el retén» y el enlace externo que el componente del mapa agregaba por defecto.

## 7. Segunda parte (2026-12-07): sedes y pines

Pedido del usuario: «agregar o eliminar pines de geocercas» (confirmó: las dos cosas, sedes y varios pines por sede). Decisiones D90 y D91. **Esta revisión no reemplaza una auditoría independiente.**

### 7.1 Filtro 1 · estructura y ejecución
| Filtro | Resultado |
|---|---|
| Base de datos (PostgreSQL 16 real) | **261 de 261** (48 nuevas) |
| Java | 62 unitarias + 43 de integración con PostgreSQL real; SpotBugs 0 |
| Seguridad, instalación, instalador de Windows, prototipo | en verde |

### 7.2 Filtro 2 · seguridad y reglas
| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | OK. Sedes: solo `SEDES_GESTIONAR` (ADMIN), en la ruta, el servicio y la base. Pines: `GEOCERCA_EDITAR` y zona, en los tres niveles. El supervisor no recibe la lista de sedes de baja. |
| 3 | Inyección / XSS | OK. Nombres de sedes y pines saneados; todo con parámetros y textContent. |
| 4 | Geocerca | OK. El servidor mide contra el pin que más favorece a la lectura; la base limita los pines a 500 m del principal, a 5 por sede y a radios de 40 a 300 m; mover el principal lejos de sus pines se rechaza. Nadie mueve ubicaciones de agentes. |
| 5 | Bitácora | OK. SEDE_CREADA, SEDE_BAJA, SEDE_REACTIVADA, GEOCERCA_PIN_AGREGADO, GEOCERCA_PIN_ELIMINADO; la validación anota el pin usado. Sedes y pines no se borran. |
| 10 | Casos límite | OK: baja con agentes programados; programar en una sede de baja; nombre repetido; reactivar con nombre ya usado; sexto pin; dos personas agregando pines a la vez (la sede se bloquea). |
| 2, 6, 7, 8, 9, 11, 12 | Sin cambios | OK / no aplica |

### 7.3 Hallazgos
| # | Hallazgo | Severidad | Corrección | Estado |
|---|---|---|---|---|
| H4 | Con pines adicionales, alguien con permiso podría poner un pin lejos de la sede (por ejemplo, cerca de la casa de un agente) | Alta | Tope de 500 m al punto principal en el servicio y en la base; motivo obligatorio; bitácora; el pin se ve en el mapa | Corregido en el diseño y probado |
| H5 | La bitácora no decía desde qué pin se validó un relevo | Media | Se anota el nombre del pin | Corregido |
| H6 | El simulador fallaba entero si una sede de prueba estaba de baja | Baja | El simulador solo programa sedes vigentes | Corregido |
| H7 | Un pin a 500 m con radio de 300 m extiende la zona válida hasta 800 m del punto principal | Baja | Queda a criterio de quien administra; todo cambio queda registrado. Revisar en la auditoría si conviene un tope menor | Pendiente de decisión |

### 7.4 Prueba en la PC del usuario (2026-12-07)
Claude copió la versión a `C:\cecom-sisol`, ejecutó `instalar.bat` (la migración V9 se aplicó sobre la base existente, sin perder datos) y probó desde el navegador integrado, con la sesión del usuario:

| Prueba | Resultado |
|---|---|
| Agregar un pin a MANCHAY II pulsando en el mapa (a 210 m del punto principal) | Bien; se ve con círculo punteado |
| Simulador: lectura «dentro de un pin adicional»; el tablero la muestra «En puesto» y el relevo se valida a 13 m del pin | Bien |
| La bitácora anota el pin usado («pin: Puerta de prueba») | Bien |
| Eliminar el pin: sin motivo no deja; con motivo sí | Bien |
| Nueva sede pulsando en el mapa: recibió el código S33 | Bien |
| Dar de baja una sede con agentes programados | Rechazado, con explicación |
| Dar de baja la sede de prueba, reactivarla y volver a darla de baja | Bien |
| Integridad de la bitácora | Correcta |

Detalles corregidos tras la prueba: el mensaje al faltar el motivo hablaba de «geocerca» también en bajas y pines; un botón del panel salía estirado. Se agregó al simulador la lectura «dentro de un pin adicional» para poder probar los pines sin la app.

En la PC quedó de baja la sede S33 «SEDE DE PRUEBA (BORRAR)» y, en la historia de MANCHAY II, el pin de prueba eliminado.

