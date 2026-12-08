-- =====================================================================
-- V18 · Cierre de la F1.6 (D136): el supervisor VE la programación de la
--   semana (Semana y Descanseros), sin poder cambiar nada.
--   * Permiso nuevo PROGRAMACION_VER: solo para mirar. Cambiar la
--     programación sigue exigiendo ASIGNACIONES_EDITAR (el administrador).
--   * A quien solo mira, el servidor no le distingue «permiso» de
--     «descanso médico» ni le envía los motivos escritos.
-- =====================================================================

INSERT INTO permiso (id, codigo, descripcion) VALUES
  (36, 'PROGRAMACION_VER', 'Ver la programación de la semana, sin cambiarla');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo = 'PROGRAMACION_VER';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'PROGRAMACION_VER';
