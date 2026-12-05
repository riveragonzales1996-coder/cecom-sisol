# Informe de pruebas · Fase F1.2 (ingreso y usuarios)

Fecha: 2026-12-05. **Esta revisión no reemplaza una auditoría independiente.**

## 1. Filtro 1 · estructura y ejecución

| Qué | Resultado |
|---|---|
| Compilación (advertencias como errores) y formato oficial | Sin errores |
| Pruebas unitarias | 44 de 44 |
| Pruebas de arranque completo con PostgreSQL real | 22 de 22 (14 nuevas de esta fase) |
| Análisis estático (SpotBugs) | 0 hallazgos |
| Base de datos | 128 de 128; respaldo restaurado idéntico |
| Instalación real con Docker | El instalador enciende todo y se hace un ingreso real por HTTP: clave equivocada (401), clave correcta (200), cambio obligatorio de clave, lista de usuarios, salida |
| Pantallas en un navegador real | Ingreso, clave temporal, usuarios y vista de celular abiertas con la misma política de seguridad del sistema y datos ficticios: sin errores ni bloqueos |

## 2. Qué cubren las 14 pruebas nuevas

1. El primer administrador se crea solo y debe cambiar su clave; la clave inicial no queda en la bitácora.
2. Ingreso correcto: abre sesión, dice quién soy, deja usar la API; la cookie lleva HttpOnly, Secure y SameSite=Strict.
3. El rechazo es idéntico si el usuario no existe, si la clave falla o si está de baja.
4. Un agente no entra a la consola aunque su clave sea correcta.
5. A los 5 intentos fallidos se bloquea 15 minutos, incluso con la clave correcta; queda en bitácora; pasado el plazo vuelve a entrar.
6. Demasiados fallos desde una misma conexión detienen esa conexión (429) sin afectar a otras.
7. Un usuario bloqueado por el administrador pierde su sesión al instante.
8. Clave temporal: se entrega una vez, obliga a cambiarla, rechaza claves débiles y la anterior deja de servir.
9. Una clave temporal vencida ya no sirve.
10. Solo el administrador gestiona usuarios (operador, supervisor y pantalla reciben 403); la lista nunca trae huellas de claves.
11. Reglas de usuarios: supervisor con zona, sin duplicados, sin bloquearse ni darse de baja a sí mismo; bitácora en orden.
12. Salir cierra la sesión; como máximo 3 sesiones por persona.
13. Sin la ficha contra falsificación de peticiones no se puede ni intentar entrar.
14. Sin sesión, el navegador va a la pantalla de ingreso; la pantalla es pública y el resto de la consola no se entrega.

## 3. Filtro 2 · los 12 puntos

| # | Punto | Estado |
|---|---|---|
| 1 | Permisos en servidor | **OK** para lo construido: cada función declara su permiso y se probó con los cuatro roles. La revisión por zona se estrena en F1.3, cuando haya datos por zona. |
| 2 | Autenticación | **OK**: Argon2id, bloqueo por intentos, tope por conexión, vencimiento de sesión, sesión nueva al entrar, máximo 3 sesiones. Fichas cifradas de la app: fase F2. |
| 3 | Inyección / XSS | **OK**: consultas con parámetros; las pantallas nunca pintan HTML recibido (se probó con un nombre que traía etiquetas); política CSP sin scripts ni estilos en línea. |
| 4 | Geocerca | NO APLICA en esta fase. |
| 5 | Bitácora | **OK**: altas, bloqueos, bajas, cambios de rol y restablecimientos quedan registrados; las claves nunca se escriben en ella (probado). |
| 6 | Excepciones de relevo | NO APLICA en esta fase. |
| 7 | Secretos | **OK**: sin secretos en el código ni en el historial; la clave del primer administrador la genera el instalador y no aparece en los registros del servidor. |
| 8 | Datos personales | Sin cambios: parcial (ver informe F1.1 §H). |
| 9 | Transporte y respaldo | **Corregido A1**: cookie de sesión con todas sus marcas. HTTPS real: al desplegar (F1.9). |
| 10 | Casos límite | **OK**: usuario bloqueado a mitad de sesión, último administrador, clave temporal vencida, cuarta sesión. |
| 11 | Dependencias | Sin dependencias nuevas. OSV-Scanner sin vulnerabilidades. |
| 12 | Exportaciones | NO APLICA en esta fase. |

## 4. Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| A1 | La cookie de sesión dependía de los valores por defecto del marco. En el entorno de pruebas salía sin HttpOnly, sin Secure y sin SameSite. | Alta (si llegaba a producción así) | `SeguridadConfig` | Se define de forma explícita y se comprueba en las pruebas y contra el servidor real. | Corregido |
| A2 | La cookie contra falsificación de peticiones exigía HTTPS también en la PC de pruebas; en algunos navegadores habría impedido entrar. | Media | `SeguridadConfig` | Sigue la misma regla que la cookie de sesión. | Corregido |
| A3 | Tras restaurar el repositorio en GitHub, las subidas ya no disparan los filtros solas. | Media (proceso) | GitHub | Los filtros se ejecutaron a mano sobre cada cambio. El usuario debe revisar la pestaña Actions. | Pendiente (usuario) |
| A4 | El tope por conexión (30 fallos en 10 minutos) y las reglas de la clave están fijos en el código, no en Configuración. | Baja | `ServicioIngreso` | Pasarlos a Configuración en F1.8. | Pendiente |
| A5 | Cuando alguien queda bloqueado por intentos, el administrador solo lo ve en la bitácora y en la lista de usuarios. | Baja | — | Aviso en pantalla con las alertas de F1.7. | Pendiente |
| A6 | La ficha contra falsificación no se renueva al ingresar. | Baja | `SesionController` | Mitigado por SameSite=Strict; renovar al construir F1.3. | Pendiente |
| A7 | Si el único administrador olvida su clave, no hay recuperación desde la pantalla. | Media (operación) | — | Definir el procedimiento antes del despliegue (F1.9); mientras tanto, crear siempre dos administradores. | Pendiente |

## 5. Veredicto

La fase F1.2 pasa los seis filtros. El sistema **sigue sin estar listo para datos reales**: faltan las fases F1.3 en adelante, la app, el despliegue con HTTPS, la auditoría externa y la revisión legal.

## 6. Pruebas manuales para el usuario (en su PC)

1. Instalar con `instalar.bat` y anotar el usuario y la clave temporal.
2. Entrar a `http://localhost:8080`, ingresar y cambiar la clave.
3. Crear un operador y un supervisor (con zona). Anotar sus claves temporales.
4. En otra ventana de incógnito, entrar como el operador: debe pedir cambio de clave y no mostrar «Usuarios».
5. Desde la ventana del administrador, bloquear al operador: su ventana debe volver al ingreso al siguiente clic.
6. Escribir mal una clave 5 veces y comprobar que la sexta, aun correcta, no entra.
