-- D243: los reportes de ronda se pueden activar o desactivar en todo el sistema (solo el
-- administrador, desde «Reportes y alertas»). 1: activados; 0: desactivados. actualizado_en dice
-- desde cuándo vale: al activarlos, cuentan las rondas que empiezan desde ese momento. La fecha
-- inicial es antigua para que las rondas de hoy sigan contando igual que antes de este cambio.
INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion, actualizado_en) VALUES
  ('reporte.activo', '1', 'ENTERO', 0, 1,
   'Reportes de ronda activados (1) o desactivados (0) en todo el sistema',
   TIMESTAMPTZ '2024-01-01 00:00:00-05');
