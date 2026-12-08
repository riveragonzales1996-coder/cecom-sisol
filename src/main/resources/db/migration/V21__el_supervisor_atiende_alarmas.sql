-- =====================================================================
-- V21 · F1.7 (D149): el supervisor también atiende las alarmas por
--   reporte omitido, igual que las alertas de asistencia. Atender es
--   escribir qué se hizo: no cambia relevos, programación ni geocercas.
-- =====================================================================

INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'ALERTA_SILENCIAR';
UPDATE permiso SET descripcion = 'Atender una alarma por reporte omitido (escribir qué se hizo)'
 WHERE codigo = 'ALERTA_SILENCIAR';
