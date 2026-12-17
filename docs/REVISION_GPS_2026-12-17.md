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
| 3 | Con ubicación simulada constante «dentro», la alerta de salida nunca se abre y nadie recibe aviso (solo se ve en el mapa) | Media | diseño | Alerta nueva «ubicación simulada» para el centro de control | Pendiente: decide el usuario |
| 4 | Bajo techo, sin GPS, la app usa la ubicación de la red (Wi-Fi/antenas), que puede errar cientos de metros declarando buena precisión: dos seguidas abren una alerta falsa o rechazan un reporte | Media | `ServicioTurno.mejorUbicacion` (app), `ReglasGps` | Que las lecturas de la red no abran la alerta de salida | Pendiente: decide el usuario |
| 5 | Un agente en el borde (por ejemplo a 85 m con precisión ±45 m, radio 80 m) cuenta como fuera aunque puede estar dentro | Media | `ReglasGps.clasificar` | Contar «fuera» para la alerta solo si distancia − precisión > radio | Pendiente: decide el usuario |
| 6 | Precisión máxima de 50 m: en sedes cerradas muchos reportes pueden salir «GPS no preciso» | Baja | Configuración `gps.precision_max_m` | Medir en campo y subir el valor si hace falta (se cambia en Configuración) | A observar |
| 7 | Tras mover un pin o cambiar el radio, la última lectura guardada conserva el estado anterior hasta la siguiente (hasta 2 a 4 minutos) | Baja | `lectura_ubicacion.estado` | Ninguna: se corrige sola | Aceptado |
| 8 | El candado de la base para validar la llegada compara con el radio más grande de la sede, no con el del pin medido (el servidor sí compara con el pin correcto) | Baja | V26/V27 | Ninguna por ahora: es una segunda barrera | Aceptado |
| 9 | Una ubicación falsa hecha con el celular modificado (root) no la marca Android como simulada | Baja | fuera del código | Revisión por una persona técnica externa | Fuera de alcance |

## Pruebas

- Nuevas: `AppReportesIT` (reporte con ubicación simulada no se acepta) y `AppUbicacionIT` (lectura simulada no cierra la alerta).
- Resultado: ver los filtros de GitHub de la rama `revision-gps`.
