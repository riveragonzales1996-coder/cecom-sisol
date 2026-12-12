-- =====================================================================
-- V34 · Sesiones sin ingresar (revisión de seguridad del 12/12, hallazgo 134).
--   Hasta ahora, cada visita anónima a una ruta protegida (por ejemplo, los
--   robots que recorren internet) dejaba una sesión en la base por 30 días
--   (D215). Desde esta versión ya no se crean y, si se crean, vencen a los
--   30 minutos. Las que ya existían vencen como cualquier sesión sin ingresar.
--   Las sesiones de quien ingresó (con usuario) no se tocan.
-- =====================================================================

UPDATE spring_session
   SET max_inactive_interval = 1800,
       expiry_time = LEAST(expiry_time, last_access_time + 1800000)
 WHERE principal_name IS NULL;
