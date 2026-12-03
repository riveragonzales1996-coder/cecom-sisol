# CHANGELOG

## [0.1.0-F1.1] · 2026-12-03 (fase abierta)
### Agregado
- Modelo de datos completo (V1): usuarios, roles, permisos, zonas, sedes con geocerca e historial, agentes, asignaciones y retenes, lecturas de ubicación, estado vivo por agente, relevos, excepciones, contingencias, horas extras, pulsos, alertas, novedades, consentimientos, registro de acceso a ubicaciones, configuración, eventos para n8n (outbox), importaciones, sesiones.
- Bitácora de solo agregar con cadena de hashes SHA-256, anulación como registro nuevo con motivo, verificación de integridad (V2).
- Privilegios mínimos para `cecom_app` y `cecom_backup` (V3). Datos base y matriz de permisos configurable (V4).
- Núcleo de reglas en Java: Haversine, estados GPS, baja confianza, salto imposible, hora futura, lecturas tardías, fecha operativa, ventana de relevo, pulso nocturno, neutralización de fórmulas Excel.
- Esqueleto Spring Boot 4.1: seguridad HTTP (CSP, HSTS, cookies seguras, CSRF, 401 por defecto), arranque seguro por defecto en producción, reloj del servidor.
- Doble filtro en GitHub Actions; Dependabot; Docker y docker-compose; guía de instalación.
### Corregido (durante las pruebas)
- Anulación de bitácora sin motivo era posible (regla SQL con NULL).
- Agente en el borde exacto de la geocerca quedaba fuera por redondeo.
- Números de bitácora saltaban de 2 en 2.
- Perfil por defecto pasaba a producción (antes desarrollo).
