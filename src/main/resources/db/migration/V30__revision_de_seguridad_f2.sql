-- =====================================================================
-- V30 · Revisión de seguridad de toda la F2 (F2.5)
--   * Los intentos de activación de la app guardan la IP de la conexión
--     (sirven para el tope de 30 fallos en 10 minutos por conexión). Es un
--     dato personal y no tenía plazo: ahora se borra a los 90 días
--     (regla 8, hallazgo 124). Nadie cambia un intento; solo se borra el
--     que ya cumplió el plazo, y el piso de 90 días está en la base.
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

DROP TRIGGER app_intento_sin_cambios ON app_intento;

CREATE FUNCTION app_intento_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'SOLO_AGREGAR: un intento de activación no se cambia'
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  IF OLD.hora > now() - interval '90 days' THEN
    RAISE EXCEPTION 'RETENCION_VIGENTE: el intento % aún no cumple 90 días y no se puede borrar', OLD.id
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN OLD;
END $$;
CREATE TRIGGER app_intento_reglas_trg BEFORE UPDATE OR DELETE ON app_intento
  FOR EACH ROW EXECUTE FUNCTION app_intento_reglas();

-- La tarea de retención busca los vencidos por hora.
CREATE INDEX app_intento_hora_ix ON app_intento (hora);

REVOKE ALL ON FUNCTION app_intento_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_intento_reglas() TO cecom_app;
GRANT DELETE ON app_intento TO cecom_app;
