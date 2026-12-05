# Informe de pruebas · Fase F1.3 (relevos y contingencias)

Fecha: 2026-12-05. **Esta revisión no reemplaza una auditoría independiente.** El sistema todavía NO está listo para datos reales de personal: falta la app del celular (F2), el despliegue con HTTPS (F1.9), la revisión legal y la auditoría externa.

## 1. Filtro 1 · estructura y ejecución

| Qué | Resultado |
|---|---|
| Compilación y formato oficial | Sin errores |
| Pruebas unitarias | 54 de 54 (10 nuevas: estado de sede, turno anterior, mensajes de la base) |
| Pruebas con el sistema completo y PostgreSQL real | 36 de 36 (14 nuevas de esta fase) |
| Análisis estático (SpotBugs) | 0 hallazgos |
| Base de datos | 171 de 171 (43 nuevas); respaldo restaurado idéntico |
| Instalación real con Docker (Linux y preparación en Windows) | Correcta, con ingreso real de extremo a extremo |
| Marcadores de relleno, funciones sin definir | Ninguno |

## 2. Qué cubren las pruebas nuevas

**Con el sistema completo (14):**
1. Validar dentro de la geocerca: el servidor mide la distancia, valida y deja el registro en la bitácora de la sede; no se valida dos veces.
2. Fuera de la geocerca no se valida; un motivo corto no sirve; con motivo escrito queda «validado con excepción».
3. Sin lectura reciente, o con mala precisión (±120 m), el sistema no valida.
4. El supervisor solo ve su zona en el tablero y no valida relevos; la pantalla del televisor no ve el tablero; el operador ve las cuatro zonas.
5. Doble turno: solo se queda quien salió de esa sede; no hay dos solicitudes a la vez; ni el operador ni un supervisor de otra zona (antes de los 10 minutos) lo autorizan; el supervisor de la zona sí, y las horas pasan al tareo con su registro de bitácora.
6. Doble turno rechazado: el puesto sigue pendiente, sin horas extras, con su registro.
7. Urgencia: a los 15 minutos sin respuesta, un supervisor de otra zona ve la solicitud y la autoriza solo con motivo; no puede rechazarla.
8. Cambio de sede: lo pide el supervisor con motivo; ni él ni el operador lo autorizan; lo autoriza el administrador; autorizado no es cubierto; el servidor confirma la llegada con la ubicación real; el agente figura fuera de su sede de origen.
9. Una sede no puede quedarse sin agentes por un cambio de sede.
10. Retén: solo de la misma zona; al enviarlo el puesto queda cubierto y el retén ya no está disponible.
11. Bitácora: nota con texto peligroso guardado como texto; el supervisor solo ve su zona y no escribe; solo el administrador anula, con motivo; no se anula dos veces; el original se conserva; la cadena está íntegra.
12. Si el titular llega antes que el agente en cambio de sede, se valida y ese agente vuelve a su sede (registro en las dos sedes); con un cambio en camino no se pide otra cobertura.
13. Fuera de su turno no se guarda la ubicación del agente.
14. Ver distancias en el tablero queda en el registro de acceso a ubicaciones, una sola vez aunque la pantalla se actualice.

**De base de datos (43):** solicitudes que nacen pendientes y con hora del servidor; solo cubre quien salió; una pendiente por puesto; el operador no autoriza; el supervisor de otra zona no autoriza sin urgencia; urgencia antes de tiempo, de la misma zona, para rechazar o sin motivo: rechazadas; lo resuelto y lo pedido no se cambian; las solicitudes no se borran; un puesto «cubierto» exige su respaldo (doble turno, retén o llegada); horas extras iguales a las autorizadas; contingencias solo sobre puestos pendientes; cambio de sede sin motivo, desde una sede que se quedaría sola, entre zonas o de un puesto ajeno: rechazados; llegada solo una vez y solo tras autorizar; permisos nuevos de la matriz.

## 3. Filtro 2 · los 12 puntos

| # | Punto | Estado | Comentario |
|---|---|---|---|
| 1 | Permisos en servidor | OK | Cada ruta exige su permiso; el supervisor queda limitado a su zona en el servidor y la base revisa quién autoriza |
| 2 | Autenticación | OK | Sin cambios respecto de F1.2 |
| 3 | Inyección | OK | Consultas con parámetros; la consola pinta todo como texto; la bitácora guarda texto peligroso de forma inerte |
| 4 | Geocerca | OK | Calculada en el servidor; nada mueve ubicaciones; lecturas dudosas no validan; hora del celular y de recepción guardadas |
| 5 | Bitácora | OK | Solo agregar; anulación como registro nuevo; ahora con la sede de cada acción |
| 6 | Excepciones | OK | Solo con motivo escrito (10 a 500 caracteres) y permiso; la base lo exige |
| 7 | Secretos | OK | Ninguno en el código (filtro gitleaks en verde) |
| 8 | Datos personales | PARCIAL | Corregido: fuera del turno no se guarda la ubicación y se registra quién ve distancias. Falta: consentimiento en la app (F2), tarea de borrado a los 90 días (F1.7), revisión legal |
| 9 | Transporte y respaldo | PARCIAL | Respaldo restaurado en cada subida. HTTPS recién en el despliegue (F1.9) |
| 10 | Casos límite | OK | Sede sin puestos, sin señal, reloj desfasado (lado seguro), dos personas a la vez (gana una, la otra recibe aviso), usuario bloqueado, turno terminado |
| 11 | Dependencias | OK | Ninguna nueva; OSV-Scanner en verde |
| 12 | Exportaciones | NO APLICA | Llegan en F1.6 |

## 4. Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| R1 | Si el titular llegaba antes que el agente enviado en cambio de sede, ese agente seguía figurando «fuera» de su sede y su sede de origen quedaba como incompleta todo el turno | Media | Tablero y conteo de agentes de origen | El agente vuelve a su sede cuando el puesto se cubre de otra forma; queda en la bitácora de ambas sedes; no se pide otra cobertura con un cambio en camino | Corregido y probado |
| R2 | Dos pedidos simultáneos de cambio de sede desde la misma sede podían dejarla sin agentes | Baja | Base (V7) | Candado sobre la sede de origen al pedir y al autorizar | Corregido |
| R3 | La puerta de ubicaciones aceptaba lecturas de un agente sin turno asignado | Media | ServicioUbicacion | Fuera del turno no se guarda nada (regla 8) | Corregido y probado |
| R4 | Ver distancias en el tablero no quedaba en el registro de acceso a ubicaciones | Media | ServicioTablero | Se anota una vez cada 30 minutos por persona | Corregido y probado |
| R5 | El administrador puede pedir y autorizar él mismo un cambio de sede | Baja | Regla de negocio | Ninguna (no está definido) | **Decisión pendiente del usuario** |
| R6 | Algunos mensajes de la base nombran una tabla si alguien intenta algo prohibido | Baja | Manejo de errores | Aceptado: no revela datos ni claves | Aceptado |

En las pruebas también apareció un comportamiento correcto: una prueba mal planteada «teletransportaba» a un agente 14 km en el mismo segundo y el sistema lo marcó como salto imposible. Se corrigió la prueba, no el sistema.

## 5. Veredicto

La fase F1.3 cumple su objetivo y pasa los seis filtros. No hay hallazgos críticos ni altos abiertos. **NO está lista para datos reales de personal** hasta completar la app (consentimiento), el despliegue con HTTPS, la revisión legal y la auditoría externa.

## 6. Pruebas manuales para el usuario (en su PC)

Con el simulador (solo existe en la PC de pruebas):

1. Entrar como administrador → **Simulador** → **Crear turno de prueba**.
2. **Todos dentro de su geocerca**. Ir a **Sedes y relevos**, abrir una sede y pulsar **Validar relevo** en un puesto: debe quedar «Relevo validado» con la distancia.
3. En el Simulador, enviar a un agente «Cerca, pero fuera». En su puesto, **Validar relevo** debe negarse; **Excepción con motivo** debe pedir al menos 10 letras y luego validar.
4. En otro puesto, **Pedir doble turno**: debe ofrecer a los agentes que salen de esa sede. Luego, como supervisor de esa zona (crear uno en Usuarios), **Autorizar** en **Solicitudes**: el puesto queda «Cubierto: doble turno».
5. **Enviar retén** en otro puesto: queda «Cubierto: retén».
6. **Pedir cambio de sede** con un agente validado de otra sede de la zona; autorizar como administrador; en el Simulador enviar a ese agente «Dentro» (ahora su geocerca es la de destino); **Confirmar llegada**.
7. **Bitácora**: ver todo lo anterior; escribir una nota; anularla con motivo; **Verificar integridad**.
