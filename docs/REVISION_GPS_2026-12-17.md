# Revisión del GPS y las geocercas (2026-12-17)

Revisión de lectura de código pedida por el usuario: servidor (cálculo de distancia, reglas del GPS, recepción de ubicaciones, llegada, reportes, alerta de salida, edición de geocercas, candados de la base) y app Android (toma, cola y envío de ubicaciones). No reemplaza una auditoría independiente ni las pruebas en campo.

## Lo que está bien (comprobado en el código)

- La geocerca la calcula solo el servidor (Haversine, `Geo`), con el borde exacto contado como dentro. La app no decide nada.
- Ninguna función mueve ni corrige una ubicación: se guarda tal como llegó, con la hora del celular y la de recepción.
- Lecturas dudosas (precisión peor que 50 m, salto imposible, hora adelantada) no validan llegada, reporte ni alerta.
- La hora que vale es la del servidor (recepción menos la edad medida con el reloj interno del celular): cambiar la hora del celular no sirve.
- La alerta de salida pide 2 lecturas confiables seguidas, solo si el agente ya estuvo en su puesto en ese turno, y no se abre en los últimos 10 minutos.
- La llegada exige lectura del celular registrado, reciente, no tardía, no simulada y dentro del radio; la base lo vuelve a comprobar con su candado.
- La base limita coordenadas (Lima), radio (40 a 300 m) y pines (a 500 m de la sede como máximo); todo cambio de geocerca pide motivo y queda en historial y bitácora. Solo quien tiene `GEOCERCA_EDITAR`.
- La app valida los números, guarda hasta 2000 ubicaciones sin señal, las envía en orden y no duplica (uuid).

## Hallazgos

| # | Hallazgo | Severidad | Dónde | Corrección | Estado |
|---|---|---|---|---|---|
| 1 | El reporte de ronda aceptaba una ubicación marcada como simulada por el celular | Alta | `ReporteRepositorio.lecturaHasta` / `ultimaLectura` | Tratarla como no confiable | Corregido (D245) |
| 2 | Una lectura simulada «dentro» reiniciaba el contador de lecturas fuera y cerraba sola la alerta de salida | Alta | `ServicioUbicacion.guardar` | No cuenta ni abre o cierra alertas | Corregido (D245) |
| 3 | Con ubicación simulada constante «dentro», la alerta de salida nunca se abre y nadie recibe aviso (solo se ve en el mapa) | Media | diseño | Alerta nueva «ubicación simulada» para el centro de control; el mapa la pinta distinta | Corregido (D247) |
| 4 | Bajo techo, sin GPS, la app usa la ubicación de la red (Wi-Fi/antenas), que puede errar cientos de metros declarando buena precisión: dos seguidas abren una alerta falsa o rechazan un reporte | Media | `ServicioTurno.mejorUbicacion` (app), `ReglasGps` | Las lecturas de la red necesitan el doble de lecturas seguidas; el mapa avisa de que es aproximada | Corregido (D246) |
| 5 | Un agente en el borde (por ejemplo a 85 m con precisión ±45 m, radio 80 m) cuenta como fuera aunque puede estar dentro | Media | `ReglasGps.clasificar` | Contar «fuera» para la alerta solo si distancia − precisión > radio | Corregido (D246) |
| 6 | Precisión máxima de 50 m: en sedes cerradas muchos reportes pueden salir «GPS no preciso» | Baja | Configuración `gps.precision_max_m` | Medir en campo y subir el valor si hace falta (se cambia en Configuración) | A observar |
| 7 | Tras mover un pin o cambiar el radio, la última lectura guardada conserva el estado anterior hasta la siguiente (hasta 2 a 4 minutos) | Baja | `lectura_ubicacion.estado` | Ninguna: se corrige sola | Aceptado |
| 8 | El candado de la base para validar la llegada compara con el radio más grande de la sede, no con el del pin medido (el servidor sí compara con el pin correcto) | Baja | V26/V27 | Ninguna por ahora: es una segunda barrera | Aceptado |
| 9 | Una ubicación falsa hecha con el celular modificado (root) no la marca Android como simulada | Baja | fuera del código | Revisión por una persona técnica externa | Fuera de alcance |

| 10 | En el mapa, una ubicación simulada se pintaba como una real (verde «en su puesto»); solo se avisaba al pasar el mouse | Alta | `mapa.js` | Punto negro con borde rojo, sin círculo de precisión; «Sedes y relevos» la resalta | Corregido (D247) |
| 11 | Con D244, cuando no hacía falta esperar al GPS, el reporte se decidía con la última ubicación enviada (hasta 2 minutos antes) y no con la del momento | Media | `ServicioTurno.ahora` (app) | Guardar y enviar siempre la ubicación del GPS de ese momento | Corregido (D248, app 0.6.8) |
| 12 | Si el celular de un agente deja de enviar su ubicación en pleno turno (app cerrada por el celular, GPS apagado, sin datos), nadie recibe una alerta: solo se ve «sin señal» en el mapa y en «Sedes y relevos», y la siguiente ronda de reportes puede tardar hasta 3 horas | Alta | diseño | Alerta «sin señal» a los 10 minutos (configurable) y pitido en la consola | Corregido (D249, D250) |

## Pruebas

- Nuevas: `AppReportesIT` (reporte con ubicación simulada no se acepta) y `AppUbicacionIT` (lectura simulada no cierra la alerta).
- Resultado: ver los filtros de GitHub de la rama `revision-gps`.
- Tercera ronda (misma rama): `AppUbicacionIT.sinSenal` (alerta «sin señal» completa y cuenta para el pitido) y `ConfiguracionIT` (el ajuste nuevo). La consola se abrió en un navegador con datos de prueba.
- Segunda ronda (rama `ubicacion-real`): `ReglasGpsTest` (seguro/borde y doble de lecturas de la red), `AppUbicacionIT` (borde, red, mapa «aproximada», alerta de ubicación simulada completa) y `AppReportesIT` (mensaje claro al agente).
