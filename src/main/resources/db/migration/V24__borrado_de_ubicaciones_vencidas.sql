-- =====================================================================
-- V24 · Borrado automático de las ubicaciones con más de 90 días
--   (regla 8, D24, hallazgo 49 de la F1.8).
--   * La tarea que borra la hace el servidor (ServicioRetencion). Aquí se
--     refuerza el candado de la base para que esa tarea no se pueda usar
--     para «corregir» ubicaciones recientes (regla 2).
--   * Hallazgo de esta revisión: el candado de V6 leía los días de la
--     configuración, y la aplicación puede cambiar ese valor (mínimo 1).
--     Bastaba bajarlo a 1 para poder borrar una lectura de ayer y enviar
--     otra en su lugar. Ahora el piso es 90 días, en la base: se puede
--     guardar MÁS tiempo, nunca menos.
--   * Al borrar una lectura, los relevos, reportes, excepciones, envíos de
--     retén, cambios de sede y avisos se conservan con su distancia y su
--     resultado; solo pierden el enlace a la lectura (ON DELETE SET NULL,
--     ya previsto desde V1).
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

CREATE OR REPLACE FUNCTION lectura_borrado_solo_vencida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  dias integer;
BEGIN
  SELECT valor::integer INTO dias FROM configuracion WHERE clave = 'datos.retencion_ubicacion_dias';
  -- Piso fijo de 90 días: ni un valor mal puesto ni una aplicación manipulada lo bajan.
  IF dias IS NULL OR dias < 90 THEN
    dias := 90;
  END IF;
  IF OLD.hora_recepcion > now() - make_interval(days => dias) THEN
    RAISE EXCEPTION 'RETENCION_VIGENTE: la lectura % aún no cumple % días y no se puede borrar', OLD.id, dias
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN OLD;
END $$;

-- El valor de la configuración tampoco acepta menos de 90 (coherente con el texto de
-- consentimiento, que promete 90 días). Los límites están protegidos por configuracion_valida():
-- se cambian solo aquí, en una actualización probada.
ALTER TABLE configuracion DISABLE TRIGGER configuracion_valida_trg;
UPDATE configuracion SET minimo = 90 WHERE clave = 'datos.retencion_ubicacion_dias';
ALTER TABLE configuracion ENABLE TRIGGER configuracion_valida_trg;

-- La tarea busca las lecturas vencidas por hora de recepción (el índice existe desde V1:
-- lectura_recepcion_ix). Permisos: la aplicación ya puede INSERT y DELETE (V3), no UPDATE.
REVOKE ALL ON FUNCTION lectura_borrado_solo_vencida() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION lectura_borrado_solo_vencida() TO cecom_app;
