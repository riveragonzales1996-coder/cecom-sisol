-- =====================================================================
-- V15 · Fase F1.6 (segunda parte, ajuste): doble turno para cubrir un
-- puesto sin asignar, también en otra sede (D121, pedido por el usuario).
--   * La solicitud de cobertura puede llevar HORAS (1 a 12): entonces es un
--     doble turno. Solo puede hacerlo quien acaba de trabajar el turno
--     anterior (su relevo quedó validado), en esa sede o en cualquier otra.
--   * Se pide y se autoriza igual (operador pide; supervisor de la zona o
--     administrador autoriza). Las horas entran al tareo cuando el servidor
--     confirma que llegó al puesto (relevo validado).
-- =====================================================================

ALTER TABLE cobertura ADD COLUMN horas smallint CHECK (horas BETWEEN 1 AND 12);

CREATE OR REPLACE FUNCTION cobertura_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  zona_sede smallint;
  rol_res text;
  zona_res smallint;
BEGIN
  -- ------------------------------------------------------------ nueva solicitud
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'PENDIENTE' OR NEW.resuelto_por IS NOT NULL OR NEW.resuelto_en IS NOT NULL
       OR NEW.motivo_resolucion IS NOT NULL OR NEW.asignacion_id IS NOT NULL THEN
      RAISE EXCEPTION 'COBERTURA_INVALIDA: una solicitud nace pendiente y sin resolver'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.solicitado_en := now();   -- la hora la pone la base, nunca quien la envía
    NEW.version := 0;
    IF NOT tiene_permiso(NEW.solicitado_por, 'COBERTURA_SOLICITAR') THEN
      RAISE EXCEPTION 'COBERTURA_SIN_PERMISO: quien pide la cobertura debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    SELECT zona_id INTO zona_sede FROM sede WHERE id = NEW.sede_id AND activa;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'SEDE_DE_BAJA: la sede no existe o está dada de baja' USING ERRCODE = 'check_violation';
    END IF;
    IF zona_sede <> NEW.zona_id THEN
      RAISE EXCEPTION 'COBERTURA_INCOHERENTE: la zona no es la de la sede' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente WHERE id = NEW.agente_id AND activo) THEN
      RAISE EXCEPTION 'AGENTE_DE_BAJA: el agente no está activo' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.horas IS NULL THEN
      -- Cobertura de un día: quien cubre no tiene otro turno ese día.
      IF EXISTS (SELECT 1 FROM asignacion a
                  WHERE a.agente_id = NEW.agente_id AND a.fecha_operativa = NEW.fecha_operativa
                    AND a.estado <> 'CANCELADA') THEN
        RAISE EXCEPTION 'COBERTURA_INVALIDA: ese agente ya tiene un turno programado ese día'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      -- Doble turno (D121): quien cubre acaba de trabajar el turno anterior (relevo validado, en
      -- cualquier sede) y no tiene puesto en el turno que va a cubrir.
      IF EXISTS (SELECT 1 FROM asignacion a
                  WHERE a.agente_id = NEW.agente_id AND a.fecha_operativa = NEW.fecha_operativa
                    AND a.turno = NEW.turno AND a.estado <> 'CANCELADA') THEN
        RAISE EXCEPTION 'COBERTURA_INVALIDA: ese agente ya tiene un puesto en ese turno'
          USING ERRCODE = 'check_violation';
      END IF;
      IF NOT EXISTS (
           SELECT 1 FROM asignacion a JOIN relevo r ON r.asignacion_id = a.id
            WHERE a.agente_id = NEW.agente_id AND a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA'
              AND r.estado IN ('VALIDADO', 'VALIDADO_CON_EXCEPCION')
              AND (a.fecha_operativa, a.turno) = (
                    CASE WHEN NEW.turno = 'DIURNO' THEN NEW.fecha_operativa - 1 ELSE NEW.fecha_operativa END,
                    CASE WHEN NEW.turno = 'DIURNO' THEN 'NOCTURNO' ELSE 'DIURNO' END)) THEN
        RAISE EXCEPTION 'COBERTURA_INVALIDA: solo se queda en doble turno quien trabajó el turno anterior (con su relevo validado)'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM dia_libre d
                WHERE d.agente_id = NEW.agente_id AND d.fecha = NEW.fecha_operativa AND d.activo
                  AND d.tipo NOT IN ('DESCANSO', 'FERIADO')) THEN
      RAISE EXCEPTION 'COBERTURA_INVALIDA: ese agente está de permiso, descanso médico o vacaciones'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- ------------------------------------------------------------ decisión
  IF OLD.estado <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'COBERTURA_RESUELTA: esta solicitud ya fue resuelta y no se cambia'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.sede_id <> OLD.sede_id OR NEW.zona_id <> OLD.zona_id OR NEW.fecha_operativa <> OLD.fecha_operativa
     OR NEW.turno <> OLD.turno OR NEW.agente_id <> OLD.agente_id OR NEW.motivo <> OLD.motivo
     OR NEW.solicitado_por <> OLD.solicitado_por OR NEW.solicitado_en <> OLD.solicitado_en
     OR NEW.horas IS DISTINCT FROM OLD.horas THEN
    RAISE EXCEPTION 'COBERTURA_INVALIDA: de una solicitud solo cambia su decisión'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'PENDIENTE' THEN
    RAISE EXCEPTION 'COBERTURA_INVALIDA: una solicitud pendiente solo se decide o se retira'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.resuelto_en := now();
  NEW.version := OLD.version + 1;

  IF NEW.estado = 'SIN_EFECTO' THEN
    -- La retira quien la pidió, o la deja sin efecto quien podía decidirla (el puesto ya se cubrió).
    IF NEW.resuelto_por IS DISTINCT FROM OLD.solicitado_por
       AND NOT tiene_permiso(NEW.resuelto_por, 'COBERTURA_AUTORIZAR') THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: solo la retira quien la pidió' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- AUTORIZADA o RECHAZADA: ¿quién decide?
  SELECT ro.codigo, u.zona_id INTO rol_res, zona_res
    FROM usuario u JOIN rol ro ON ro.id = u.rol_id
   WHERE u.id = NEW.resuelto_por AND u.estado = 'ACTIVO';
  IF NOT FOUND OR NOT tiene_permiso(NEW.resuelto_por, 'COBERTURA_AUTORIZAR') THEN
    RAISE EXCEPTION 'AUTORIZACION_INVALIDA: no tiene permiso para decidir esta solicitud'
      USING ERRCODE = 'check_violation';
  END IF;
  IF rol_res = 'SUPERVISOR' AND zona_res IS DISTINCT FROM NEW.zona_id THEN
    RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la solicitud no es de su zona' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'AUTORIZADA' AND NOT EXISTS (
       SELECT 1 FROM asignacion a
        WHERE a.id = NEW.asignacion_id AND a.agente_id = NEW.agente_id AND a.sede_id = NEW.sede_id
          AND a.fecha_operativa = NEW.fecha_operativa AND a.turno = NEW.turno
          AND a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA') THEN
    RAISE EXCEPTION 'COBERTURA_INCOHERENTE: el turno no corresponde a la solicitud autorizada'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
