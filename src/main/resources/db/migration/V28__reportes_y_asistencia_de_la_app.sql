-- =====================================================================
-- V28 · Fase F2.3: reportes y confirmación de asistencia desde la app.
--   * Un reporte hecho a tiempo sin señal que llega al servidor cuando su
--     ronda ya se cerró no se acepta solo: queda guardado con la hora en
--     que se hizo y lo decide el operador (D198). Motivo nuevo:
--     LLEGO_TARDE (nunca cuenta como aceptado).
--   * Cada reporte de la app guarda cuánto tiempo pasó desde que se hizo
--     hasta que llegó, medido con el reloj interno del celular (el que no
--     se cambia desde los ajustes), igual que las ubicaciones (D168).
--   * La confirmación de asistencia no cambia: la app usa la misma tabla
--     (confirmacion_asistencia, V20) y nunca envía la ubicación (regla 8).
-- =====================================================================

ALTER TABLE pulso DROP CONSTRAINT pulso_motivo_rechazo_check;
ALTER TABLE pulso ADD CONSTRAINT pulso_motivo_rechazo_check CHECK (motivo_rechazo IN
  ('FUERA_GEOCERCA','LECTURA_ANTIGUA','BAJA_PRECISION','SIN_LECTURA','FUERA_DE_VENTANA',
   'SIN_ASIGNACION','LLEGO_TARDE'));

ALTER TABLE pulso ADD COLUMN edad_envio_ms integer
  CHECK (edad_envio_ms IS NULL OR edad_envio_ms BETWEEN 0 AND 86400000);
