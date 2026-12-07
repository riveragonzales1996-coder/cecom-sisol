# Plan de construcción del sistema completo

Acordado con el usuario el 2026-12-05 (decisiones D68 a D71). El camino elegido es **construir todo antes de usarlo con personas**.
La referencia de qué debe hacer cada pantalla es el prototipo (`docs/mockup/`) y las decisiones D33 a D67.

Reglas de trabajo (no cambian): una fase a la vez; cada fase trae su migración de base de datos, su código, sus pantallas y sus pruebas; no se pasa a la siguiente hasta que los filtros automáticos estén en verde y el usuario la haya probado en su PC.

## Avance

- **F1.2 Ingreso y usuarios: terminada, verificada y probada en la PC del usuario el 2026-12-05.**
- **F1.3 Relevos y contingencias: terminada y verificada el 2026-12-05** (seis filtros en verde, revisión de seguridad con 4 hallazgos corregidos). Falta la prueba del usuario en su PC.
- Hecha: F1.4 Mapa y geocercas (mapa de calles, edición con historial, sedes nuevas y bajas, varios pines por sede). Sin vista satelital por decisión del usuario (D93). En curso: F1.5 Personal y programación. Hechas la primera parte (personal, agentes por sede, supervisores y feriados editables: D95 a D99) la segunda (programación semanal y descanseros: D100 a D108) y la tercera (semana de los supervisores y «Servicios del turno»: D109 a D112). Pendiente de la F1.5: acceso de supervisores por varias zonas y por turno (D88). En curso: F1.6 Tareo; hecha la primera parte (pantalla del tareo: D114 a D116). Siguen: cobertura con autorización del supervisor (D113), correcciones y Excel.

## Fases

| Fase | Qué queda funcionando | Cómo se sabe que está lista | Qué necesita Claude del usuario |
|---|---|---|---|
| **F1.2** Ingreso y usuarios | Pantalla de ingreso; bloqueo a los 5 intentos por 15 min; clave temporal y cambio obligatorio; sesiones que vencen; usuarios (crear, bloquear, rol y zona); cada ruta revisa permiso y zona; primer administrador creado por el instalador | Pruebas de ingreso, bloqueo, permisos por rol y zona; un usuario bloqueado pierde su sesión al instante | Probar el ingreso en su PC |
| **F1.3** Relevos y contingencias | Tablero de sedes y puestos en vivo; validar relevo con geocerca calculada en el servidor; excepción con motivo; doble turno (autoriza el supervisor); cambio de sede (autoriza el administrador); retén; autorización urgente por otro supervisor (D69); bitácora con anulación | Pruebas de cada estado del relevo, de quién puede autorizar qué, y de la bitácora | Confirmar cuántos minutos se espera antes de permitir la autorización urgente (propuesto: 10) |
| **F1.4** Mapa y geocercas | Mapa satelital (Esri) con las 32 sedes; mover el punto y cambiar el radio con historial | Pruebas de permisos y de historial; el mapa carga con la clave de Esri | Cuenta de ArcGIS Location Platform y coordenadas verificadas de las sedes |
| **F1.5** Personal y programación | Personal (alta, edición, baja); programación semanal de titulares, descanseros y supervisores; feriados; tipos de día; tope de servicios (D60); panel «Servicios del día» | Pruebas del tope, de la cobertura por descansero y de los números del panel | Dotación real por sede y turno (los 142 servicios), número real de supervisores y si los descanseros son aparte de los 140 |
| **F1.6** Tareo e intercambio de datos | Tareo mensual de asistencia; dobles turnos y cambios de sede; exportar a Excel (todo el personal); importar personal y programación desde Excel con vista previa de errores | Pruebas de totales del tareo; exportaciones sin datos que el rol no debe ver; importación que rechaza filas inválidas | Un Excel de ejemplo con el formato que usa hoy |
| **F1.7** Reportes y alertas | Reportes periódicos de todos los agentes (intervalos editables); pulso; alarma por reporte faltante; confirmación de asistencia 2 horas antes y alerta a los 50 minutos | Pruebas con el reloj controlado (ventanas, tolerancias, alarmas) | Confirmar intervalos (propuesto: 180 min de día, 150 de noche) |
| **F1.8** Ocurrencias, emergencia y cierre de la consola | Ocurrencias con foto (hasta 3) y atención desde la base; emergencia con alarma en la consola; parte diario; modo televisor; configuración; matriz de permisos; instrucciones por pantalla | Pruebas de quién ve las fotos, de su borrado por retención y del registro de consultas | A quién le llega una emergencia y en cuánto tiempo se escala |
| **F2.1 a F2.5** App Android (Kotlin) | Ingreso y consentimiento; llegada al relevo y relevo de equipos; reportes, pulso y confirmación de asistencia con alerta sonora; ocurrencias con foto y emergencia; semana y horas; envío diferido cuando no hay señal; ubicación solo durante el turno | Pruebas automáticas en GitHub y un archivo instalable (APK) por cada parte. **La prueba en celulares reales la hace el usuario** | Dos o tres celulares Android de distintas marcas para probar en una sede |
| **F1.9** Despliegue | Servidor en internet con HTTPS, dominio, respaldos diarios probados, vigilancia de caídas; n8n para correos y avisos | Restaurar un respaldo real en otro servidor; revisar la configuración ya desplegada | Contratar servidor y dominio (referencia: US$ 30 a 90 al mes) |
| **Cierre** | Prueba en campo, auditoría externa, revisión legal y carga de datos reales | Informe del auditor y visto bueno del abogado | Contratar al auditor y al abogado; datos reales del personal |

## Lo que Claude no puede hacer

- Probar la app en un celular real: el GPS, la batería y las alertas con la app cerrada cambian según la marca.
- Contratar servidores, dominios o cuentas, ni firmar documentos.
- Declarar el sistema legalmente conforme o seguro: eso lo dicen el abogado y el auditor.

## Advertencia sobre el camino elegido

Construir todo antes de probar con personas retrasa lo que más enseña: el uso real en las sedes. Para reducir ese riesgo, cada fase se prueba en la PC del usuario apenas termina, y la app se prueba en celulares reales desde su primera parte (F2.1), aunque todavía no se use en la operación.
