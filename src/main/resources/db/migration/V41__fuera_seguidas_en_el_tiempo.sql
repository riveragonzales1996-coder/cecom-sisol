-- =====================================================================
-- V41 · «Lecturas fuera SEGUIDAS» también en el tiempo (hallazgo 221, regla 3).
--
-- La alerta «salió de su puesto» pide N lecturas fuera seguidas. El contador solo volvía a cero con
-- una lectura confiable dentro, y las lecturas que no prueban nada (mala precisión, en el borde) no
-- lo tocan: dos lecturas «fuera» separadas por horas contaban como dos seguidas. Desde ahora se
-- guarda la hora REAL de la última lectura que probó «fuera»; si la siguiente llega pasada la
-- ventana de Configuración, la cuenta empieza otra vez en 1.
--
-- No se toca ninguna lectura guardada (regla 2): solo el resumen vivo del agente.
-- =====================================================================

-- Hora real (la de la toma, no la de llegada al servidor) de la última lectura que probó «fuera».
-- Vacía en quien no tiene ninguna o ya volvió a su puesto. Las cuentas que ya estaban en marcha
-- quedan sin hora: como no se sabe cuándo fue su última lectura «fuera», la siguiente empieza la
-- cuenta de nuevo (es lo seguro: «seguidas» hay que poder probarlo).
ALTER TABLE estado_agente_actual ADD COLUMN fuera_ultima_en timestamptz;

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('gps.fuera_ventana_min', '15', 'ENTERO', 5, 120,
   'Minutos como máximo entre dos ubicaciones fuera de la geocerca para que cuenten como seguidas en la alerta «salió de su puesto» (nunca menos de 3 veces el intervalo de envío)');
