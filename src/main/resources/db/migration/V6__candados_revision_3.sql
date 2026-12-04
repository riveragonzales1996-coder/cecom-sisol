-- =====================================================================
-- V6 · Candados de la base encontrados en la revisión 3 (2026-12-04).
-- Idea común: aunque el programa tenga un error (o alguien lo manipule),
-- la base de datos no acepta operaciones que rompen una regla del proyecto.
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- 1) Una lectura de ubicación solo se borra cuando ya venció su plazo de
--    retención. Sin esto se podía borrar una lectura reciente y agregar
--    otra: en la práctica, "corregir" la ubicación de un agente (regla 2).
CREATE FUNCTION lectura_borrado_solo_vencida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  dias integer;
BEGIN
  SELECT valor::integer INTO dias FROM configuracion WHERE clave = 'datos.retencion_ubicacion_dias';
  IF dias IS NULL OR dias < 1 THEN
    dias := 90;
  END IF;
  IF OLD.hora_recepcion > now() - make_interval(days => dias) THEN
    RAISE EXCEPTION 'RETENCION_VIGENTE: la lectura % aún no cumple % días y no se puede borrar', OLD.id, dias
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN OLD;
END $$;
CREATE TRIGGER lectura_borrado_solo_vencida_trg BEFORE DELETE ON lectura_ubicacion
  FOR EACH ROW EXECUTE FUNCTION lectura_borrado_solo_vencida();

-- 2) Todo cambio de geocerca (pin o radio) debe dejar su registro en el
--    historial, con el usuario que lo hizo, dentro de la misma operación.
--    Se revisa al confirmar la transacción (el orden de las dos escrituras no importa).
CREATE FUNCTION sede_geocerca_con_historial() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NOT EXISTS (
       SELECT 1 FROM sede_geocerca_historial h
        WHERE h.sede_id = NEW.id
          AND h.latitud_nueva = NEW.latitud AND h.longitud_nueva = NEW.longitud
          AND h.radio_nuevo = NEW.radio_m
          AND h.hora >= transaction_timestamp()) THEN
    RAISE EXCEPTION 'GEOCERCA_SIN_HISTORIAL: el cambio de geocerca de la sede % no tiene registro en el historial', NEW.codigo
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER sede_geocerca_con_historial_trg
  AFTER UPDATE OF latitud, longitud, radio_m ON sede
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
  WHEN (OLD.latitud IS DISTINCT FROM NEW.latitud OR OLD.longitud IS DISTINCT FROM NEW.longitud
        OR OLD.radio_m IS DISTINCT FROM NEW.radio_m)
  EXECUTE FUNCTION sede_geocerca_con_historial();

-- 3) Un SUPERVISOR siempre tiene zona (su permiso es "solo su zona").
ALTER TABLE usuario ADD CONSTRAINT usuario_supervisor_con_zona
  CHECK (rol_id <> 3 OR zona_id IS NOT NULL);

-- 4) Contingencias coherentes: corresponden al puesto (relevo) indicado, y un
--    retén solo se despacha si es retén, de la MISMA zona, del mismo turno y
--    no está ya despachado a otra sede (decisión D18).
CREATE FUNCTION contingencia_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
  a asignacion%ROWTYPE;
BEGIN
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;
  IF r.sede_id <> NEW.sede_id OR r.fecha_operativa <> NEW.fecha_operativa OR r.turno <> NEW.turno THEN
    RAISE EXCEPTION 'CONTINGENCIA_INCOHERENTE: sede, fecha o turno no coinciden con el puesto %', NEW.relevo_id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.tipo = 'DESPACHO_RETEN' THEN
    SELECT * INTO a FROM asignacion WHERE id = NEW.asignacion_reten_id;
    IF a.tipo <> 'RETEN' OR a.estado = 'CANCELADA' OR a.agente_id <> NEW.agente_que_cubre_id
       OR a.fecha_operativa <> NEW.fecha_operativa OR a.turno <> NEW.turno
       OR a.zona_id <> (SELECT zona_id FROM sede WHERE id = NEW.sede_id) THEN
      RAISE EXCEPTION 'RETEN_INVALIDO: debe ser un retén vigente de la misma zona y del mismo turno'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER contingencia_coherente_trg BEFORE INSERT ON contingencia
  FOR EACH ROW EXECUTE FUNCTION contingencia_coherente();
CREATE UNIQUE INDEX contingencia_reten_uq ON contingencia (asignacion_reten_id)
  WHERE asignacion_reten_id IS NOT NULL;

-- Las horas extras son del agente que cubrió el doble turno, en ese mismo turno.
CREATE FUNCTION hora_extra_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  c contingencia%ROWTYPE;
BEGIN
  SELECT * INTO c FROM contingencia WHERE id = NEW.contingencia_id;
  IF c.tipo <> 'DOBLE_TURNO' OR c.agente_que_cubre_id <> NEW.agente_id
     OR c.fecha_operativa <> NEW.fecha_operativa OR c.turno <> NEW.turno THEN
    RAISE EXCEPTION 'HORA_EXTRA_INCOHERENTE: no coincide con el doble turno registrado'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER hora_extra_coherente_trg BEFORE INSERT ON hora_extra
  FOR EACH ROW EXECUTE FUNCTION hora_extra_coherente();

-- 5) Relevo coherente con su puesto, y un relevo ya validado o cubierto nunca
--    vuelve a "pendiente" (se perdería quién lo validó). Decisión D31.
CREATE FUNCTION relevo_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  a asignacion%ROWTYPE;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.asignacion_id <> OLD.asignacion_id THEN
      RAISE EXCEPTION 'RELEVO_INCOHERENTE: un relevo no cambia de puesto' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.estado <> 'PENDIENTE' AND NEW.estado = 'PENDIENTE' THEN
      RAISE EXCEPTION 'RELEVO_NO_RETROCEDE: el relevo % ya fue validado o cubierto', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  SELECT * INTO a FROM asignacion WHERE id = NEW.asignacion_id;
  IF a.tipo <> 'TITULAR' OR a.sede_id <> NEW.sede_id
     OR a.fecha_operativa <> NEW.fecha_operativa OR a.turno <> NEW.turno THEN
    RAISE EXCEPTION 'RELEVO_INCOHERENTE: sede, fecha o turno no coinciden con la asignación %', NEW.asignacion_id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER relevo_coherente_trg BEFORE INSERT OR UPDATE ON relevo
  FOR EACH ROW EXECUTE FUNCTION relevo_coherente();

-- 6) Matriz de permisos: límites que ni el ADMIN puede cruzar por error.
--    ADMIN conserva todo (no se queda fuera del sistema); AGENTE no entra a la
--    consola; PANTALLA solo ve el televisor; SUPERVISOR siempre "solo su zona".
CREATE FUNCTION rol_permiso_limites() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  rol_codigo text;
  permiso_codigo text;
BEGIN
  IF TG_OP = 'DELETE' THEN
    SELECT codigo INTO rol_codigo FROM rol WHERE id = OLD.rol_id;
    IF rol_codigo = 'ADMIN' THEN
      RAISE EXCEPTION 'MATRIZ_PROTEGIDA: al ADMIN no se le quitan permisos' USING ERRCODE = 'check_violation';
    END IF;
    RETURN OLD;
  END IF;
  SELECT codigo INTO rol_codigo FROM rol WHERE id = NEW.rol_id;
  SELECT codigo INTO permiso_codigo FROM permiso WHERE id = NEW.permiso_id;
  IF rol_codigo = 'AGENTE'
     OR (rol_codigo = 'PANTALLA' AND permiso_codigo <> 'TV_VER')
     OR (rol_codigo = 'SUPERVISOR' AND NEW.alcance <> 'ZONA')
     OR (rol_codigo = 'ADMIN' AND NEW.alcance <> 'TODO') THEN
    RAISE EXCEPTION 'MATRIZ_PROTEGIDA: el rol % no admite el permiso % con alcance %', rol_codigo, permiso_codigo, NEW.alcance
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER rol_permiso_limites_trg BEFORE INSERT OR UPDATE OR DELETE ON rol_permiso
  FOR EACH ROW EXECUTE FUNCTION rol_permiso_limites();

-- 7) Configuración: el valor debe ser del tipo declarado y estar dentro de su
--    mínimo y máximo (p. ej. un radio por defecto de 5000 m ya no entra).
CREATE FUNCTION configuracion_valida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  n numeric;
BEGIN
  IF TG_OP = 'UPDATE' AND (NEW.clave <> OLD.clave OR NEW.tipo <> OLD.tipo
       OR NEW.minimo IS DISTINCT FROM OLD.minimo OR NEW.maximo IS DISTINCT FROM OLD.maximo) THEN
    RAISE EXCEPTION 'CONFIG_INVALIDA: clave, tipo y límites de % no se modifican', OLD.clave
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.tipo IN ('ENTERO', 'DECIMAL') THEN
    IF (NEW.tipo = 'ENTERO' AND NEW.valor !~ '^-?[0-9]{1,9}$')
       OR (NEW.tipo = 'DECIMAL' AND NEW.valor !~ '^-?[0-9]{1,9}(\.[0-9]{1,6})?$') THEN
      RAISE EXCEPTION 'CONFIG_INVALIDA: % debe ser un número', NEW.clave USING ERRCODE = 'check_violation';
    END IF;
    n := NEW.valor::numeric;
    IF (NEW.minimo IS NOT NULL AND n < NEW.minimo) OR (NEW.maximo IS NOT NULL AND n > NEW.maximo) THEN
      RAISE EXCEPTION 'CONFIG_INVALIDA: % debe estar entre % y %', NEW.clave, NEW.minimo, NEW.maximo
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.tipo = 'HORA' AND NEW.valor !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' THEN
    RAISE EXCEPTION 'CONFIG_INVALIDA: % debe ser una hora HH:MM', NEW.clave USING ERRCODE = 'check_violation';
  ELSIF NEW.tipo = 'TEXTO' AND length(NEW.valor) > 500 THEN
    RAISE EXCEPTION 'CONFIG_INVALIDA: % es demasiado largo', NEW.clave USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER configuracion_valida_trg BEFORE INSERT OR UPDATE ON configuracion
  FOR EACH ROW EXECUTE FUNCTION configuracion_valida();

-- Permisos de las funciones nuevas (las ejecuta la base al dispararse).
REVOKE ALL ON FUNCTION lectura_borrado_solo_vencida(), sede_geocerca_con_historial(), contingencia_coherente(),
  hora_extra_coherente(), relevo_coherente(), rol_permiso_limites(), configuracion_valida()
FROM PUBLIC;
GRANT EXECUTE ON FUNCTION lectura_borrado_solo_vencida(), sede_geocerca_con_historial(), contingencia_coherente(),
  hora_extra_coherente(), relevo_coherente(), rol_permiso_limites(), configuracion_valida()
TO cecom_app;
