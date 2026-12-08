# Traspaso: cómo retomar el proyecto en una conversación nueva

Guardado el 2026-12-08, 13:45 (hora de Lima), a pedido del usuario, antes de abrir una conversación nueva para la app Android (F2).

Actualizado el 2026-12-08, 14:35: hecha la tarea de los 90 días; sigue la F2.

Leer primero, en este orden: este archivo, `DECISIONES.md` (decisiones D1 a D161 y la sección «Estado»), `docs/INFORME_PRUEBAS_F1.8.md`, `docs/INFORME_PRUEBAS_F1.7.md` y `docs/PLAN_CONSTRUCCION.md`.

## 1. Dónde está todo

| Qué | Dónde | Estado |
|---|---|---|
| Código | GitHub, repositorio privado `riveragonzales1996-coder/cecom-sisol`, rama `main` | versión 0.8.0-F1.8e (borrado de ubicaciones a los 90 días), seis filtros en verde |
| Instalación de pruebas | PC del usuario, `C:\cecom-sisol` (Docker), http://localhost:8080 | versión 0.8.0-F1.8e funcionando (instalada el 08/12, 14:17) |
| Decisiones | `DECISIONES.md` | al día hasta D162 |
| Pruebas y hallazgos | `docs/INFORME_PRUEBAS_F1.1.md` a `F1.8.md` | hallazgos 1 a 56 |
| Manual | `docs/MANUAL_DE_USO.md` | al día hasta §7.8 |

Base de datos: migraciones V1 a V24. Pruebas: 459 de base de datos y las de Java (unidad e integración), todas en verde en GitHub.

## 2. Qué está construido (consola, F1.1 a F1.8)

Ingreso y usuarios; relevos con geocerca calculada en el servidor y excepción con motivo; doble turno, retén, cambio de sede y cobertura con autorización; mapa con sedes, pines e historial; importar agentes y sedes desde Excel; programación semanal, descanseros, supervisores y feriados; tareo con correcciones y Excel; reportes periódicos con alarma por omisión; confirmación de asistencia con alertas; emergencia; ocurrencias con foto; pantalla de configuración con tabla de permisos (solo lectura); parte diario; bitácora de solo agregar.

**Omitido por decisión del usuario:** el modo televisor (D158).

Todo lo que hará el celular hoy se prueba con la pestaña **Simulador** de la consola.

## 3. Qué sigue, en orden recomendado

1. ~~Tarea que borra las ubicaciones de más de 90 días~~ (hallazgo 49): **hecha** el 08/12 (D162, V24, informe F1.8 §5). Quedan para el despliegue la rotación de respaldos (56) y, para el abogado, el plazo del registro de consultas (55).
2. **F2: app Android (Kotlin) y las rutas del servidor para el celular:** ingreso del agente, lecturas de ubicación solo durante el turno, relevo, reportes, confirmación de asistencia, ocurrencias con una foto por envío, emergencia con límite de frecuencia. Antes de programar: resumir lo entendido y hacer como máximo 3 preguntas (regla del proyecto).
3. **Pendientes de la consola (cerca de un día):** supervisor con varias zonas y por turno (D88, D99); agrupar o atender varias alarmas a la vez (hallazgo 32); conectar los cinco valores de configuración que el sistema todavía no lee (48); reloj fijo en dos pruebas de `RelevosIT` (24).
4. **F1.9: despliegue:** servidor y dominio contratados por el usuario, HTTPS, respaldos probados, avisos por n8n (emergencia y parte diario).
5. **Cierre:** prueba en campo, auditoría externa y revisión legal (Ley 29733).

**El sistema NO está listo para datos reales de personal.** Ninguna revisión hecha por Claude reemplaza una auditoría independiente.

## 4. Autorizaciones del usuario

- A `main` solo se pasa con su visto bueno expreso. La autorización «continúa con la F1.8 y súbelo a GitHub» valía solo para la F1.8, que ya terminó.
- **Respondida (08/12, 13:53):** nada pasa a `main` sin su visto bueno expreso, parte por parte (también en la F2).
- Nunca pedir ni aceptar el archivo `.env`. El usuario no escribe su contraseña en el chat y Claude no escribe contraseñas en ninguna pantalla.
- En la PC de pruebas, solo datos ficticios (sin DNI ni celulares reales) hasta el despliegue.
- El repositorio se mantiene privado. Los ajustes de seguridad de GitHub los cambia el usuario.

## 5. Preguntas abiertas al usuario

- ¿Sonó el aviso de emergencia en su prueba de las 12:47 del 08/12? (Claude no puede oír la PC.)
- ¿Al parte diario le falta algo de lo que él reporta a SISOL?
- D141, D154; D155 (¿el supervisor ve y atiende todas las ocurrencias o solo su zona, D58?); D160 (¿tabla de permisos editable?); D149 (¿atiende alertas de cualquier zona o solo la suya?).
- Anteriores: D118, D120, D115, D116, D100, D102; revisar las 32 abreviaturas de sedes; si el supervisor conserva `CAMBIO_SEDE_SOLICITAR`.

## 6. Lo que le toca al usuario

- Contratar el servidor y el dominio (referencia dada: US$ 30 a 90 al mes).
- Elegir las sedes y los agentes de la primera prueba en campo.
- Conseguir al abogado para el texto de consentimiento y la revisión legal.
- Ubicar en el mapa las sedes que faltan.

## 7. Lo que Claude no pudo comprobar

El sonido de la emergencia; las sesiones de supervisor y de operador en la PC (solo se probó con la del administrador); la impresión del parte diario.

## 8. Datos de prueba que quedaron en la PC (todos ficticios)

Turno de prueba del 08/12 con dos relevos validados en S01; turno nocturno siguiente programado con 71 confirmaciones, un «no iré» atendido y dos alertas «No confirmó» sin atender (para que el usuario pruebe); alarmas de reporte de las 13:10 y 16:10 de dos agentes; emergencias atendidas; una ocurrencia atendida con 2 fotos. La configuración quedó en sus valores por defecto (180/150/10; 120/50; 3 fotos).

## 9. Modelo recomendado al usuario para la app

Fable 5.2 en esfuerzo Alto; Extra alto en ubicación en segundo plano, envío sin señal, ingreso, emergencia y revisión de seguridad. Si se agota, Opus 5.5 en Extra alto. Probar en celulares reales desde la primera semana.

**Pedido del usuario (2026-12-08): avisarle cuándo conviene subir la potencia**, para que él cambie el modelo o el esfuerzo antes de empezar esa parte. Al iniciar cada parte, decirle en una línea qué modelo y qué esfuerzo conviene y por qué. Guía:

| Cuándo | Modelo y esfuerzo |
|---|---|
| Textos, manual, ajustes pequeños de pantalla | Opus 5.5, Medio |
| Pantallas y funciones normales de la app o la consola | Fable 5.2, Alto |
| Ubicación en segundo plano, envío sin señal, ingreso y sesiones, emergencia, revisión de seguridad de cada fase | Fable 5.2, Extra alto |
| Una falla que sigue sin resolverse después de dos intentos; la revisión final antes de datos reales; el diseño inicial de la app | Fable 5.2, Máximo (solo para esa parte, luego volver a bajar) |

## 10. Notas técnicas para quien continúe

**Entorno.** Java 21, Spring Boot 4.2.0, JdbcClient, Flyway, PostgreSQL 16 con candados por disparadores. Consola en JavaScript sin librerías: todo texto se pinta con `textContent` mediante `CECOM.nodo`; las llamadas van por `CECOM.api`.

**Pruebas con hora controlada.** Los servicios tienen métodos públicos que reciben la hora (`Instant ahora`). Las pruebas de integración insertan sus filas en fechas que ninguna otra usa (2031-03-10 reportes, 2031-04-07 asistencia, 2021-03-15 parte diario). El revisor automático (`RevisorDeReportes`) está apagado en el perfil de pruebas.

**Los seis filtros (GitHub Actions, `doble-filtro.yml`).**
- Estado: `gh run list -R riveragonzales1996-coder/cecom-sisol --branch RAMA --limit 1 --json databaseId,headSha,status,conclusion`.
- Si `gh run view --log-failed` sale vacío: `gh api repos/riveragonzales1996-coder/cecom-sisol/actions/jobs/ID/logs`.
- Casi todo commit nuevo de Java falla una vez por formato. El registro trae el parche entre las marcas `FORMATO-INICIO` y `FORMATO-FIN` (base64 de un gzip): quitar las marcas de hora, decodificar, descomprimir y aplicar con `git apply`.
- La prueba `ProhibicionesTest.sinSecretos` rechaza cualquier línea donde una palabra como contraseña, secreto o token (en español o inglés) vaya seguida de dos puntos o del signo igual y de seis o más letras o números. Elegir otros nombres de variable.
- A `main` se pasa por avance rápido: comprobar que `origin/main` es ancestro del commit y empujar ese commit a `main`; después esperar los filtros de `main`.

**Base de datos local.** `bash /home/claude/pg_reset.sh` y luego `python3 -I db/pruebas/probar_bd.py --host /tmp/pgsock --port 55432`. Maven no está disponible fuera de GitHub.

**Instalar en la PC del usuario.** Copiar los archivos cambiados a `C:\cecom-sisol` (misma estructura) y ejecutar `instalar.bat` desde el Explorador de archivos. El servidor tarda cerca de 160 segundos en volver. Recargar la página antes de comprobar. La sesión del administrador se mantiene entre instalaciones.

**Reglas de negocio que no se rompen:** ver la skill `cecom-reglas-proyecto` y el inicio de `DECISIONES.md`.
