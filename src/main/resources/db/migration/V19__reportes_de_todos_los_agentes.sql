-- =====================================================================
-- V19 · Fase F1.7 (primera parte): reportes periódicos de TODOS los
--   agentes, de día y de noche (D61, D139, D140).
--   * El «pulso nocturno» pasa a ser el reporte periódico: cada agente en
--     servicio lo envía cada cierto tiempo, contando desde el inicio de su
--     turno. Por defecto cada 180 minutos de día (10:00, 13:00 y 16:00) y
--     cada 150 de noche (21:30, 00:00, 02:30 y 05:00). El administrador
--     puede cambiar esos minutos.
--   * Si pasan 10 minutos (pulso.tolerancia_min) sin el reporte, el
--     servidor guarda una alarma «reporte omitido».
--   * La tabla pulso ya no limita las horas de ronda a tres fijas: la
--     ronda la calcula el SERVIDOR. Se guarda el turno y el origen (la
--     app, o el simulador de la PC de pruebas).
-- =====================================================================

ALTER TABLE pulso DROP CONSTRAINT pulso_ronda_check;
ALTER TABLE pulso ADD COLUMN turno text NOT NULL DEFAULT 'NOCTURNO'
    CHECK (turno IN ('DIURNO','NOCTURNO'));
ALTER TABLE pulso ALTER COLUMN turno DROP DEFAULT;
ALTER TABLE pulso ADD COLUMN origen text NOT NULL DEFAULT 'APP'
    CHECK (origen IN ('APP','SIMULADOR'));
CREATE INDEX pulso_turno_ix ON pulso (fecha_operativa, turno);

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('reporte.intervalo_dia_min',   '180', 'ENTERO', 30, 360, 'Minutos entre reportes de los agentes del turno de día'),
  ('reporte.intervalo_noche_min', '150', 'ENTERO', 30, 360, 'Minutos entre reportes de los agentes del turno de noche');
UPDATE configuracion SET descripcion = 'Minutos de espera sin reporte antes de la alarma'
 WHERE clave = 'pulso.tolerancia_min';

-- Quién atendió una alarma escribe una nota (queda también en la bitácora).
ALTER TABLE alerta ADD COLUMN nota text CHECK (nota IS NULL OR length(btrim(nota)) BETWEEN 5 AND 300);
ALTER TABLE alerta ADD COLUMN ronda time;
CREATE INDEX alerta_turno_ix ON alerta (fecha_operativa, turno, tipo);
