-- =====================================================================
-- V31 · Acabados (F1.10)
--   D215: la sesión de la consola no se cierra sola (el valor de configuración queda como registro).
--   D217: un supervisor puede tener varias zonas; el de noche, las cuatro.
-- =====================================================================

-- ---------- D217: zonas adicionales del supervisor ----------
-- La zona principal sigue en usuario.zona_id (obligatoria para el supervisor). Aquí van las demás.
CREATE TABLE usuario_zona (
    usuario_id  bigint   NOT NULL REFERENCES usuario(id),
    zona_id     smallint NOT NULL REFERENCES zona(id),
    PRIMARY KEY (usuario_id, zona_id)
);

-- Solo un supervisor tiene zonas adicionales, y nunca repite su zona principal.
CREATE FUNCTION usuario_zona_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM usuario u JOIN rol r ON r.id = u.rol_id
                  WHERE u.id = NEW.usuario_id AND r.codigo = 'SUPERVISOR'
                    AND u.zona_id IS DISTINCT FROM NEW.zona_id) THEN
    RAISE EXCEPTION 'ZONA_INVALIDA: solo un supervisor tiene zonas adicionales, distintas de la principal'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER usuario_zona_reglas_trg BEFORE INSERT OR UPDATE ON usuario_zona
  FOR EACH ROW EXECUTE FUNCTION usuario_zona_reglas();

-- ¿La zona es de esta persona? (principal o adicional).
CREATE FUNCTION usuario_tiene_zona(p_usuario bigint, p_zona smallint) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM usuario WHERE id = p_usuario AND zona_id = p_zona)
      OR EXISTS (SELECT 1 FROM usuario_zona WHERE usuario_id = p_usuario AND zona_id = p_zona)
$$;

GRANT SELECT, INSERT, DELETE ON usuario_zona TO cecom_app;
GRANT SELECT ON usuario_zona TO cecom_backup;
GRANT EXECUTE ON FUNCTION usuario_tiene_zona(bigint, smallint) TO cecom_app;

-- Las reglas de las solicitudes y de las coberturas aceptan cualquiera de las zonas del supervisor.
-- Copia de V7 y V15 con ese único cambio.
CREATE OR REPLACE FUNCTION solicitud_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
  ro relevo%ROWTYPE;
  titular bigint;
  zona_sede smallint;
  zona_origen smallint;
  rol_res text;
  zona_res smallint;
  espera integer;
  mutables text[] := ARRAY['estado','resuelto_por','resuelto_en','urgente','motivo_resolucion',
                           'llegada_en','llegada_distancia_m','llegada_lectura_id','version'];
BEGIN
  -- ------------------------------------------------------------ nueva solicitud
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'PENDIENTE' OR NEW.resuelto_por IS NOT NULL OR NEW.resuelto_en IS NOT NULL
       OR NEW.urgente OR NEW.motivo_resolucion IS NOT NULL OR NEW.llegada_en IS NOT NULL
       OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: una solicitud nace pendiente y sin resolver'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.solicitado_en := now();   -- la hora la pone la base, nunca quien la envía
    SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el puesto % no existe', NEW.relevo_id USING ERRCODE = 'check_violation';
    END IF;
    SELECT zona_id INTO zona_sede FROM sede WHERE id = r.sede_id;
    IF r.sede_id <> NEW.sede_id OR r.fecha_operativa <> NEW.fecha_operativa OR r.turno <> NEW.turno
       OR zona_sede <> NEW.zona_id THEN
      RAISE EXCEPTION 'SOLICITUD_INCOHERENTE: sede, zona, fecha o turno no coinciden con el puesto %', NEW.relevo_id
        USING ERRCODE = 'check_violation';
    END IF;
    IF r.estado <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
    END IF;
    SELECT agente_id INTO titular FROM asignacion WHERE id = r.asignacion_id;
    IF titular = NEW.agente_id THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el titular no puede cubrir su propio puesto' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente WHERE id = NEW.agente_id AND activo) THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el agente no está activo' USING ERRCODE = 'check_violation';
    END IF;

    IF NEW.tipo = 'DOBLE_TURNO' THEN
      -- Cubre quien sale: trabajó en ESA sede el turno anterior y no tiene puesto propio ahora.
      IF NOT EXISTS (
           SELECT 1 FROM asignacion a
            WHERE a.agente_id = NEW.agente_id AND a.tipo = 'TITULAR' AND a.estado <> 'CANCELADA'
              AND a.sede_id = NEW.sede_id
              AND (a.fecha_operativa, a.turno) = (
                    CASE WHEN NEW.turno = 'DIURNO' THEN NEW.fecha_operativa - 1 ELSE NEW.fecha_operativa END,
                    CASE WHEN NEW.turno = 'DIURNO' THEN 'NOCTURNO' ELSE 'DIURNO' END)) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: solo cubre el agente que trabajó en esta sede el turno anterior'
          USING ERRCODE = 'check_violation';
      END IF;
      IF EXISTS (SELECT 1 FROM asignacion a WHERE a.agente_id = NEW.agente_id AND a.estado <> 'CANCELADA'
                    AND a.fecha_operativa = NEW.fecha_operativa AND a.turno = NEW.turno) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: el agente ya tiene un puesto en este turno'
          USING ERRCODE = 'check_violation';
      END IF;
    ELSE
      -- Cambio de sede: sale un agente ya validado en otra sede, que queda con al menos otro agente.
      SELECT * INTO ro FROM relevo WHERE id = NEW.relevo_origen_id;
      SELECT agente_id INTO titular FROM asignacion WHERE id = ro.asignacion_id;
      IF NOT FOUND OR ro.sede_id <> NEW.sede_origen_id OR ro.sede_id = NEW.sede_id
         OR ro.fecha_operativa <> NEW.fecha_operativa OR ro.turno <> NEW.turno
         OR titular <> NEW.agente_id THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: el agente debe salir de su propio puesto, en otra sede y en el mismo turno'
          USING ERRCODE = 'check_violation';
      END IF;
      IF ro.estado NOT IN ('VALIDADO','VALIDADO_CON_EXCEPCION') THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: solo sale un agente que ya validó su relevo'
          USING ERRCODE = 'check_violation';
      END IF;
      -- Candado sobre la sede de origen: si dos personas piden a la vez sacar agentes de la misma
      -- sede, la segunda espera a la primera y cuenta con su solicitud ya guardada.
      SELECT zona_id INTO zona_origen FROM sede WHERE id = ro.sede_id FOR UPDATE;
      IF zona_origen <> NEW.zona_id AND coalesce(
           (SELECT valor::integer FROM configuracion WHERE clave = 'cambio_sede.otra_zona'), 0) <> 1 THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: no se permiten cambios de sede entre zonas'
          USING ERRCODE = 'check_violation';
      END IF;
      IF agentes_que_quedan(ro.sede_id, ro.fecha_operativa, ro.turno, ro.id) < 1 THEN
        RAISE EXCEPTION 'ORIGEN_SIN_AGENTES: la sede de origen se quedaría sin ningún agente'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
    RETURN NEW;
  END IF;

  -- ------------------------------------------------------------ cambios
  IF (to_jsonb(NEW) - mutables) <> (to_jsonb(OLD) - mutables) THEN
    RAISE EXCEPTION 'SOLICITUD_INMUTABLE: lo que se pidió no se modifica' USING ERRCODE = 'check_violation';
  END IF;

  IF OLD.estado <> 'PENDIENTE' THEN
    -- Ya resuelta: solo se registra UNA vez la llegada de un cambio de sede autorizado (o la base
    -- pone en blanco la lectura al vencer su plazo de retención).
    IF NEW.estado <> OLD.estado OR NEW.resuelto_por IS DISTINCT FROM OLD.resuelto_por
       OR NEW.resuelto_en IS DISTINCT FROM OLD.resuelto_en OR NEW.urgente <> OLD.urgente
       OR NEW.motivo_resolucion IS DISTINCT FROM OLD.motivo_resolucion THEN
      RAISE EXCEPTION 'SOLICITUD_RESUELTA: la solicitud % ya fue resuelta', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.llegada_en IS DISTINCT FROM OLD.llegada_en OR NEW.llegada_distancia_m IS DISTINCT FROM OLD.llegada_distancia_m THEN
      IF OLD.llegada_en IS NOT NULL OR OLD.tipo <> 'CAMBIO_SEDE' OR OLD.estado <> 'AUTORIZADA'
         OR NEW.llegada_en IS NULL OR NEW.llegada_distancia_m IS NULL THEN
        RAISE EXCEPTION 'LLEGADA_INVALIDA: la llegada se registra una sola vez y solo en un cambio de sede autorizado'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.llegada_en := now();
    ELSIF NEW.llegada_lectura_id IS DISTINCT FROM OLD.llegada_lectura_id AND NEW.llegada_lectura_id IS NOT NULL THEN
      RAISE EXCEPTION 'LLEGADA_INVALIDA: la lectura de llegada no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL THEN
    RAISE EXCEPTION 'LLEGADA_INVALIDA: primero se autoriza el cambio de sede' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.estado = 'PENDIENTE' THEN
    IF NEW.resuelto_por IS NOT NULL OR NEW.urgente OR NEW.motivo_resolucion IS NOT NULL THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: una solicitud pendiente no tiene resolución' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  NEW.resuelto_en := now();
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id;

  IF NEW.estado = 'SIN_EFECTO' THEN
    -- Queda sin efecto si el puesto ya se cubrió de otra forma, o si la retira quien la pidió.
    IF NEW.urgente OR (r.estado = 'PENDIENTE' AND NEW.resuelto_por IS DISTINCT FROM NEW.solicitado_por) THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: solo queda sin efecto si el puesto ya se cubrió o si la retira quien la pidió'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  -- AUTORIZADA o RECHAZADA: ¿quién decide?
  SELECT ro2.codigo, u.zona_id INTO rol_res, zona_res
    FROM usuario u JOIN rol ro2 ON ro2.id = u.rol_id
   WHERE u.id = NEW.resuelto_por AND u.estado = 'ACTIVO';
  IF NOT FOUND THEN
    RAISE EXCEPTION 'AUTORIZACION_INVALIDA: quien decide debe ser un usuario activo' USING ERRCODE = 'check_violation';
  END IF;
  IF NOT NEW.urgente THEN
    IF NOT tiene_permiso(NEW.resuelto_por,
             CASE NEW.tipo WHEN 'DOBLE_TURNO' THEN 'DOBLE_TURNO_AUTORIZAR' ELSE 'CAMBIO_SEDE_AUTORIZAR' END) THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: no tiene permiso para decidir esta solicitud' USING ERRCODE = 'check_violation';
    END IF;
    IF rol_res = 'SUPERVISOR' AND NOT usuario_tiene_zona(NEW.resuelto_por, NEW.zona_id) THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la solicitud no es de su zona' USING ERRCODE = 'check_violation';
    END IF;
  ELSE
    -- Urgencia (D69): un supervisor de OTRA zona, solo para autorizar, con motivo y tras la espera.
    IF NEW.estado <> 'AUTORIZADA' OR rol_res <> 'SUPERVISOR' OR usuario_tiene_zona(NEW.resuelto_por, NEW.zona_id)
       OR NOT tiene_permiso(NEW.resuelto_por, 'AUTORIZACION_URGENTE') THEN
      RAISE EXCEPTION 'AUTORIZACION_INVALIDA: la autorización urgente es solo para un supervisor de otra zona'
        USING ERRCODE = 'check_violation';
    END IF;
    espera := coalesce((SELECT valor::integer FROM configuracion WHERE clave = 'autorizacion.urgente_min'), 10);
    IF OLD.solicitado_en > now() - make_interval(mins => espera) THEN
      RAISE EXCEPTION 'AUTORIZACION_ANTICIPADA: aún no pasan % minutos sin respuesta', espera
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;

  IF NEW.estado = 'AUTORIZADA' THEN
    IF r.estado <> 'PENDIENTE' THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.tipo = 'CAMBIO_SEDE' THEN
      SELECT * INTO ro FROM relevo WHERE id = NEW.relevo_origen_id;
      PERFORM 1 FROM sede WHERE id = ro.sede_id FOR UPDATE;
      IF ro.estado NOT IN ('VALIDADO','VALIDADO_CON_EXCEPCION') THEN
        RAISE EXCEPTION 'CAMBIO_SEDE_INVALIDO: el agente ya no está validado en su sede' USING ERRCODE = 'check_violation';
      END IF;
      -- Al revisar, esta misma solicitud aún figura como pendiente: no se cuenta dos veces.
      IF agentes_que_quedan(ro.sede_id, ro.fecha_operativa, ro.turno, ro.id) < 1 THEN
        RAISE EXCEPTION 'ORIGEN_SIN_AGENTES: la sede de origen se quedaría sin ningún agente'
          USING ERRCODE = 'check_violation';
      END IF;
    END IF;
  END IF;
  RETURN NEW;
END $$;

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
  IF rol_res = 'SUPERVISOR' AND NOT usuario_tiene_zona(NEW.resuelto_por, NEW.zona_id) THEN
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

-- ---------- D215: la consola no se cierra sola ----------
-- Este valor ya no se usa: la sesión dura hasta «Salir» (30 días sin uso como tope técnico).
UPDATE configuracion
   SET descripcion = 'Sin uso desde D215: la consola no se cierra sola, solo con «Salir»'
 WHERE clave = 'seguridad.inactividad_min';

-- ---------- D219: horario de los turnos editable ----------
-- Cada fila vale desde su fecha operativa hasta la siguiente. Solo se agregan o cambian horarios
-- desde mañana: los de hoy y los pasados no se tocan (el tareo y la bitácora no cambian).
CREATE TABLE horario_turno (
    vigente_desde    date        PRIMARY KEY,
    inicio_diurno    time(0)     NOT NULL CHECK (extract(minute FROM inicio_diurno)::int % 15 = 0),
    inicio_nocturno  time(0)     NOT NULL CHECK (extract(minute FROM inicio_nocturno)::int % 15 = 0),
    creado_por       bigint      REFERENCES usuario(id),
    creado_en        timestamptz NOT NULL DEFAULT now(),
    motivo           text        CHECK (motivo IS NULL OR length(motivo) BETWEEN 5 AND 300),
    CHECK (inicio_diurno < inicio_nocturno),
    CHECK (inicio_nocturno - inicio_diurno BETWEEN interval '8 hours' AND interval '16 hours')
);
INSERT INTO horario_turno (vigente_desde, inicio_diurno, inicio_nocturno)
VALUES (DATE '2000-01-01', TIME '07:00', TIME '19:00');

CREATE FUNCTION horario_turno_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  hoy date := (now() AT TIME ZONE 'America/Lima')::date;
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'HORARIO_INMUTABLE: un horario no se borra' USING ERRCODE = 'insufficient_privilege';
  END IF;
  IF NEW.vigente_desde <= hoy OR (TG_OP = 'UPDATE' AND OLD.vigente_desde <= hoy) THEN
    RAISE EXCEPTION 'HORARIO_INMUTABLE: el horario de hoy y de los días pasados no se cambia'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.creado_por IS NULL OR NOT tiene_permiso(NEW.creado_por, 'CONFIG_EDITAR') THEN
    RAISE EXCEPTION 'HORARIO_SIN_PERMISO: solo el administrador cambia el horario'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER horario_turno_reglas_trg BEFORE INSERT OR UPDATE OR DELETE ON horario_turno
  FOR EACH ROW EXECUTE FUNCTION horario_turno_reglas();

GRANT SELECT, INSERT, UPDATE ON horario_turno TO cecom_app;
GRANT SELECT ON horario_turno TO cecom_backup;

-- Los valores viejos de configuración quedan solo como referencia.
UPDATE configuracion SET descripcion = 'Inicio del turno diurno por defecto. El horario vigente se cambia en Configuración → Horario de los turnos (D219)'
 WHERE clave = 'turno.diurno.inicio';
UPDATE configuracion SET descripcion = 'Inicio del turno nocturno por defecto. El horario vigente se cambia en Configuración → Horario de los turnos (D219)'
 WHERE clave = 'turno.nocturno.inicio';
