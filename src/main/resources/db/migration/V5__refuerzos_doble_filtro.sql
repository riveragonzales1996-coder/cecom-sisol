-- =====================================================================
-- V5 · Refuerzos encontrados en el doble filtro de F1.1 (2026-12-03).
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- 1) La aplicación no puede "gastar" números de la bitácora.
--    El número lo pone el disparador (que corre como dueño), así que la
--    aplicación no necesita la secuencia. Sin esto podría crear huecos en
--    la numeración que un auditor confundiría con registros borrados.
REVOKE ALL ON SEQUENCE bitacora_id_seq FROM cecom_app;

-- 2) Regla 6: un relevo solo queda "validado con excepción" si antes se
--    registró la excepción con el motivo escrito del operador.
--    Solo se revisa cuando CAMBIA el estado: el borrado automático de
--    ubicaciones (90 días) pone lectura_id en blanco y debe seguir funcionando.
CREATE FUNCTION relevo_excepcion_requerida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NEW.estado = 'VALIDADO_CON_EXCEPCION'
     AND (TG_OP = 'INSERT' OR OLD.estado IS DISTINCT FROM NEW.estado)
     AND NOT EXISTS (SELECT 1 FROM excepcion_relevo e WHERE e.relevo_id = NEW.id) THEN
    RAISE EXCEPTION 'EXCEPCION_REQUERIDA: el relevo % no tiene excepción con motivo registrada', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER relevo_excepcion_requerida_trg BEFORE INSERT OR UPDATE ON relevo
  FOR EACH ROW EXECUTE FUNCTION relevo_excepcion_requerida();

REVOKE ALL ON FUNCTION relevo_excepcion_requerida() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION relevo_excepcion_requerida() TO cecom_app;
