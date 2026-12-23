-- =====================================================================
-- V42 · El doble turno se marca (D273).
--   * Autorizar un doble turno ya no cubre el puesto. Lo cubre el agente cuando toca «Reportar mi
--     llegada» dentro de la sede; recién ahí nacen su contingencia y sus horas extras.
--   * Si no lo marca, la autorización queda SIN EFECTO y el puesto se cubre con otro.
--   * Al terminar las horas autorizadas, el puesto vuelve a PENDIENTE y se puede cubrir otra vez,
--     también con la misma persona. Nada de lo anterior se borra ni se cambia.
--   * Lo mismo con la cobertura en doble turno (D121): su plaza vuelve a quedar sin asignar.
-- «Marcado» = la solicitud tiene su contingencia. Los dobles turnos autorizados antes de esta
-- migración ya la tienen: cuentan como marcados y no se cambia ninguna fila.
-- Las funciones son copia de su última versión (la de cada título), con solo lo que se comenta.
-- =====================================================================

-- ---------- 1) Solicitud: desde cuándo se cuentan las horas, su registro y cuándo terminó ----------
ALTER TABLE solicitud
  ADD COLUMN cuenta_desde timestamptz,                     -- vacío = desde que empezó el turno (D115)
  ADD COLUMN bitacora_id  bigint REFERENCES bitacora(id),  -- la autorización: anulada, no cuenta (D33)
  ADD COLUMN termino_en   timestamptz;                     -- terminó y el puesto volvió a pendiente
ALTER TABLE solicitud DROP CONSTRAINT solicitud_llegada_coherente;
ALTER TABLE solicitud ADD CONSTRAINT solicitud_llegada_coherente CHECK
  (llegada_en IS NULL OR (estado = 'AUTORIZADA' AND llegada_distancia_m IS NOT NULL));
ALTER TABLE solicitud ADD CONSTRAINT solicitud_termino_coherente CHECK
  (termino_en IS NULL OR (tipo = 'DOBLE_TURNO' AND estado = 'AUTORIZADA'));
-- Un puesto tiene a lo más una autorización EN CURSO, y un agente un doble turno en curso.
DROP INDEX solicitud_autorizada_uq;
CREATE UNIQUE INDEX solicitud_autorizada_uq ON solicitud (relevo_id)
  WHERE estado = 'AUTORIZADA' AND termino_en IS NULL;
DROP INDEX solicitud_agente_doble_uq;
CREATE UNIQUE INDEX solicitud_agente_doble_uq ON solicitud (agente_id, fecha_operativa, turno)
  WHERE tipo = 'DOBLE_TURNO' AND estado IN ('PENDIENTE','AUTORIZADA') AND termino_en IS NULL;

-- ---------- 2) Un puesto puede cubrirse más de una vez en el turno, una tras otra ----------
-- Siguen en pie: contingencia.solicitud_id UNIQUE, contingencia_reten_uq y
-- hora_extra.contingencia_id UNIQUE. Una autorización nunca se paga dos veces.
ALTER TABLE contingencia DROP CONSTRAINT contingencia_relevo_id_key;
CREATE INDEX contingencia_relevo_ix ON contingencia (relevo_id, id DESC);
ALTER TABLE hora_extra DROP CONSTRAINT hora_extra_unica;
CREATE INDEX hora_extra_agente_ix ON hora_extra (agente_id, fecha_operativa, turno);

-- ---------- 3) La cobertura en doble turno (D121) que terminó ya no ocupa la plaza ----------
ALTER TABLE asignacion ADD COLUMN termino_en timestamptz;  -- terminó antes que el turno
DROP INDEX asignacion_unica;
CREATE UNIQUE INDEX asignacion_unica ON asignacion (agente_id, fecha_operativa, turno)
  WHERE estado <> 'CANCELADA' AND termino_en IS NULL;

CREATE FUNCTION asignacion_termino_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NEW.termino_en IS NOT NULL THEN
      RAISE EXCEPTION 'TERMINO_INVALIDO: un turno nuevo no nace terminado' USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.termino_en IS DISTINCT FROM OLD.termino_en
     AND (OLD.termino_en IS NOT NULL OR NEW.termino_en IS DISTINCT FROM OLD.fin
          OR OLD.fin > clock_timestamp() OR OLD.estado = 'CANCELADA'
          OR NOT EXISTS (SELECT 1 FROM cobertura c
                          WHERE c.asignacion_id = OLD.id AND c.horas IS NOT NULL)
          OR NOT EXISTS (SELECT 1 FROM relevo r WHERE r.asignacion_id = OLD.id
                            AND r.estado IN ('VALIDADO','VALIDADO_CON_EXCEPCION'))) THEN
    RAISE EXCEPTION 'TERMINO_INVALIDO: solo termina, una vez y a su hora, una cobertura en doble turno que se marcó'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER asignacion_termino_reglas_trg BEFORE INSERT OR UPDATE OF termino_en ON asignacion
  FOR EACH ROW EXECUTE FUNCTION asignacion_termino_reglas();

-- ---------- 4) Relevo: el sistema cierra el doble turno marcado y lo reabre cuando termina ----------
ALTER TABLE relevo DROP CONSTRAINT relevo_validado_completo;
ALTER TABLE relevo ADD CONSTRAINT relevo_validado_completo CHECK (
  (estado = 'PENDIENTE' AND NOT validado_por_sistema)
  OR (estado <> 'PENDIENTE' AND validado_en IS NOT NULL AND validado_por IS NOT NULL
      AND NOT validado_por_sistema)
  OR (estado IN ('VALIDADO', 'CUBIERTO_RETEN', 'CUBIERTO_CAMBIO_SEDE', 'CUBIERTO_DOBLE_TURNO')
      AND validado_en IS NOT NULL AND validado_por IS NULL AND validado_por_sistema));

-- ¿Lo último que cubrió ese puesto fue un doble turno cuyo fin ya se anotó?
CREATE FUNCTION doble_turno_terminado(p_relevo bigint) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT coalesce((SELECT s.termino_en IS NOT NULL
                     FROM contingencia c JOIN solicitud s ON s.id = c.solicitud_id
                    WHERE c.relevo_id = p_relevo ORDER BY c.id DESC LIMIT 1), false)
$$;

-- (V32) Un relevo cubierto por un doble turno que terminó también vuelve a «pendiente».
CREATE OR REPLACE FUNCTION relevo_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  a asignacion%ROWTYPE;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    IF NEW.asignacion_id <> OLD.asignacion_id THEN
      RAISE EXCEPTION 'RELEVO_INCOHERENTE: un relevo no cambia de puesto' USING ERRCODE = 'check_violation';
    END IF;
    IF OLD.estado <> 'PENDIENTE' AND NEW.estado = 'PENDIENTE'
       AND NOT (OLD.estado = 'VALIDADO' AND fuerza_mayor_en_curso(OLD.id, NEW.sede_id))
       AND NOT (OLD.estado = 'CUBIERTO_DOBLE_TURNO' AND NEW.sede_id = OLD.sede_id
                AND doble_turno_terminado(OLD.id)) THEN
      RAISE EXCEPTION 'RELEVO_NO_RETROCEDE: el relevo % ya fue validado o cubierto', OLD.id
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.sede_id <> OLD.sede_id AND NOT fuerza_mayor_en_curso(OLD.id, NEW.sede_id) THEN
      RAISE EXCEPTION 'RELEVO_INCOHERENTE: un relevo solo cambia de sede por fuerza mayor' USING ERRCODE = 'check_violation';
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

-- (V39) El sistema registra el doble turno marcado y lo deja otra vez pendiente cuando termina.
CREATE OR REPLACE FUNCTION relevo_validado_por_sistema() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  quien bigint;
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.validado_por_sistema THEN
    IF NEW.lectura_id IS NULL AND OLD.lectura_id IS NOT NULL
       AND (to_jsonb(NEW) - 'lectura_id') = (to_jsonb(OLD) - 'lectura_id')
       AND NOT EXISTS (SELECT 1 FROM lectura_ubicacion l WHERE l.id = OLD.lectura_id) THEN
      RETURN NEW;
    END IF;
    IF NEW.estado = 'PENDIENTE' AND NOT NEW.validado_por_sistema AND NEW.lectura_id IS NULL
       AND NEW.distancia_m IS NULL AND NEW.validado_en IS NULL
       AND (fuerza_mayor_en_curso(OLD.id, NEW.sede_id)
            OR (OLD.estado = 'CUBIERTO_DOBLE_TURNO' AND NEW.sede_id = OLD.sede_id
                AND doble_turno_terminado(OLD.id))) THEN
      RETURN NEW;
    END IF;
    IF NEW.validado_por_sistema IS DISTINCT FROM OLD.validado_por_sistema
       OR NEW.lectura_id IS DISTINCT FROM OLD.lectura_id
       OR NEW.distancia_m IS DISTINCT FROM OLD.distancia_m
       OR NEW.validado_en IS DISTINCT FROM OLD.validado_en THEN
      RAISE EXCEPTION 'VALIDACION_SISTEMA: un relevo validado por el sistema no se cambia'
        USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;
  IF NOT NEW.validado_por_sistema THEN
    RETURN NEW;
  END IF;
  IF TG_OP <> 'UPDATE' OR OLD.estado <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'VALIDACION_SISTEMA: el sistema solo valida un puesto pendiente'
      USING ERRCODE = 'check_violation';
  END IF;
  -- De quién debe ser la lectura: del titular, del retén cuya llegada registró el propio sistema
  -- o del agente del cambio de sede o del doble turno autorizado, siempre con la MISMA lectura que
  -- probó la llegada.
  IF NEW.estado = 'VALIDADO' THEN
    SELECT a.agente_id INTO quien FROM asignacion a WHERE a.id = NEW.asignacion_id;
  ELSIF NEW.estado = 'CUBIERTO_RETEN' THEN
    SELECT e.agente_id INTO quien FROM envio_reten e
     WHERE e.relevo_id = NEW.id AND e.estado = 'LLEGO' AND e.cerrado_por_sistema
       AND e.llegada_lectura_id = NEW.lectura_id;
  ELSIF NEW.estado = 'CUBIERTO_CAMBIO_SEDE' THEN
    SELECT s.agente_id INTO quien FROM solicitud s
     WHERE s.relevo_id = NEW.id AND s.tipo = 'CAMBIO_SEDE' AND s.estado = 'AUTORIZADA'
       AND s.llegada_en IS NOT NULL AND s.llegada_lectura_id = NEW.lectura_id;
  ELSIF NEW.estado = 'CUBIERTO_DOBLE_TURNO' THEN
    SELECT s.agente_id INTO quien FROM solicitud s
     WHERE s.relevo_id = NEW.id AND s.tipo = 'DOBLE_TURNO' AND s.estado = 'AUTORIZADA'
       AND s.termino_en IS NULL AND s.llegada_en IS NOT NULL
       AND s.llegada_lectura_id = NEW.lectura_id;
  ELSE
    RAISE EXCEPTION 'VALIDACION_SISTEMA: el sistema solo registra llegadas (titular, retén, cambio de sede o doble turno)'
      USING ERRCODE = 'check_violation';
  END IF;
  IF quien IS NULL
     OR lectura_valida_para_sistema(NEW.lectura_id, quien, NEW.sede_id, NEW.distancia_m) IS NOT TRUE THEN
    RAISE EXCEPTION 'VALIDACION_SISTEMA: sin una lectura de la app confiable, reciente y dentro de la geocerca'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.validado_en := now();
  RETURN NEW;
END $$;

-- (V8) «Cubierto: doble turno» exige uno marcado que no haya terminado.
CREATE OR REPLACE FUNCTION relevo_cobertura_requerida() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.estado IS NOT DISTINCT FROM NEW.estado THEN
    RETURN NEW;
  END IF;
  IF (NEW.estado = 'CUBIERTO_DOBLE_TURNO' AND NOT EXISTS (
         SELECT 1 FROM contingencia c JOIN solicitud s ON s.id = c.solicitud_id
          WHERE c.relevo_id = NEW.id AND c.tipo = 'DOBLE_TURNO' AND s.termino_en IS NULL))
     OR (NEW.estado = 'CUBIERTO_RETEN' AND NOT EXISTS (
         SELECT 1 FROM contingencia c JOIN envio_reten e
             ON e.relevo_id = c.relevo_id AND e.asignacion_reten_id = c.asignacion_reten_id
          WHERE c.relevo_id = NEW.id AND c.tipo = 'DESPACHO_RETEN' AND e.estado = 'LLEGO'))
     OR (NEW.estado = 'CUBIERTO_CAMBIO_SEDE' AND NOT EXISTS (
         SELECT 1 FROM solicitud s WHERE s.relevo_id = NEW.id AND s.tipo = 'CAMBIO_SEDE'
            AND s.estado = 'AUTORIZADA' AND s.llegada_en IS NOT NULL)) THEN
    RAISE EXCEPTION 'COBERTURA_REQUERIDA: el puesto % no tiene registrada la cobertura que dice tener', NEW.id
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- ---------- 5) Contingencia (V8): sin llegada marcada no hay contingencia ni horas ----------
CREATE OR REPLACE FUNCTION contingencia_con_autorizacion() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  s solicitud%ROWTYPE;
BEGIN
  -- El candado del puesto reemplaza al «una por puesto» que se quitó: dos a la vez van en fila.
  IF (SELECT estado FROM relevo WHERE id = NEW.relevo_id FOR UPDATE) <> 'PENDIENTE' THEN
    RAISE EXCEPTION 'CONTINGENCIA_INVALIDA: el puesto ya está validado o cubierto' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.tipo = 'DOBLE_TURNO' THEN
    SELECT * INTO s FROM solicitud WHERE id = NEW.solicitud_id;
    IF NOT FOUND OR s.tipo <> 'DOBLE_TURNO' OR s.estado <> 'AUTORIZADA' OR s.relevo_id <> NEW.relevo_id
       OR s.agente_id <> NEW.agente_que_cubre_id THEN
      RAISE EXCEPTION 'DOBLE_TURNO_SIN_AUTORIZACION: el doble turno no tiene una autorización que coincida'
        USING ERRCODE = 'check_violation';
    END IF;
    IF s.llegada_en IS NULL OR s.termino_en IS NOT NULL THEN
      RAISE EXCEPTION 'DOBLE_TURNO_SIN_LLEGADA: el doble turno cubre el puesto recién cuando el agente marca su llegada'
        USING ERRCODE = 'check_violation';
    END IF;
  ELSIF NEW.solicitud_id IS NOT NULL THEN
    RAISE EXCEPTION 'CONTINGENCIA_INCOHERENTE: el despacho de retén no lleva solicitud' USING ERRCODE = 'check_violation';
  ELSIF NOT EXISTS (SELECT 1 FROM envio_reten e
                     WHERE e.relevo_id = NEW.relevo_id AND e.asignacion_reten_id = NEW.asignacion_reten_id
                       AND e.agente_id = NEW.agente_que_cubre_id AND e.estado = 'LLEGO') THEN
    RAISE EXCEPTION 'RETEN_SIN_LLEGADA: el retén cubre el puesto recién cuando se confirma su llegada'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;

-- ---------- 6) Solicitud (V31): marcar, terminar y dejar sin efecto un doble turno ----------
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
  ultimo_fin timestamptz;
  mutables text[] := ARRAY['estado','resuelto_por','resuelto_en','urgente','motivo_resolucion',
                           'llegada_en','llegada_distancia_m','llegada_lectura_id','bitacora_id',
                           'termino_en','version'];
BEGIN
  -- ------------------------------------------------------------ nueva solicitud
  IF TG_OP = 'INSERT' THEN
    IF NEW.estado <> 'PENDIENTE' OR NEW.resuelto_por IS NOT NULL OR NEW.resuelto_en IS NOT NULL
       OR NEW.urgente OR NEW.motivo_resolucion IS NOT NULL OR NEW.llegada_en IS NOT NULL
       OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL
       OR NEW.bitacora_id IS NOT NULL OR NEW.termino_en IS NOT NULL THEN
      RAISE EXCEPTION 'SOLICITUD_INVALIDA: una solicitud nace pendiente y sin resolver'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.solicitado_en := now();   -- la hora la pone la base, nunca quien la envía
    NEW.cuenta_desde := NULL;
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
                    AND a.termino_en IS NULL
                    AND a.fecha_operativa = NEW.fecha_operativa AND a.turno = NEW.turno) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: el agente ya tiene un puesto en este turno'
          USING ERRCODE = 'check_violation';
      END IF;
      -- Desde cuándo se cuentan las horas: desde que empezó el turno (D115). Si en ese turno ya
      -- terminó otro doble turno de ese puesto o de ese mismo agente (en cualquier puesto, también
      -- por una cobertura D121), desde que se pide: esas horas ya se pagaron. Uno anulado en la
      -- bitácora no cuenta.
      SELECT max(u.fin) INTO ultimo_fin FROM (
        SELECT x.termino_en AS fin FROM solicitud x JOIN contingencia c ON c.solicitud_id = x.id
         WHERE x.fecha_operativa = NEW.fecha_operativa AND x.turno = NEW.turno
           AND (x.relevo_id = NEW.relevo_id OR x.agente_id = NEW.agente_id)
           AND NOT EXISTS (SELECT 1 FROM bitacora an WHERE an.anula_a = c.bitacora_id)
        UNION ALL
        SELECT a.termino_en FROM asignacion a
         WHERE a.agente_id = NEW.agente_id AND a.fecha_operativa = NEW.fecha_operativa
           AND a.turno = NEW.turno) u;
      IF ultimo_fin IS NOT NULL THEN
        NEW.cuenta_desde := greatest(date_trunc('minute', now()), ultimo_fin);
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
    -- Un doble turno autorizado que nadie marcó queda sin efecto: se retiró, se cubrió con otro o
    -- pasaron sus horas. No cambia nada más: quién y cuándo lo autorizó se conserva.
    IF OLD.tipo = 'DOBLE_TURNO' AND OLD.estado = 'AUTORIZADA' AND NEW.estado = 'SIN_EFECTO'
       AND (to_jsonb(NEW) - ARRAY['estado','version']) = (to_jsonb(OLD) - ARRAY['estado','version'])
       AND NOT EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = OLD.id) THEN
      RETURN NEW;
    END IF;
    -- Ya resuelta: solo se registra UNA vez la llegada de un cambio de sede o de un doble turno
    -- autorizado (o la base pone en blanco la lectura al vencer su plazo de retención).
    IF NEW.estado <> OLD.estado OR NEW.resuelto_por IS DISTINCT FROM OLD.resuelto_por
       OR NEW.resuelto_en IS DISTINCT FROM OLD.resuelto_en OR NEW.urgente <> OLD.urgente
       OR NEW.motivo_resolucion IS DISTINCT FROM OLD.motivo_resolucion THEN
      RAISE EXCEPTION 'SOLICITUD_RESUELTA: la solicitud % ya fue resuelta', OLD.id USING ERRCODE = 'check_violation';
    END IF;
    -- El registro de la autorización se anota una sola vez, antes de la llegada.
    IF NEW.bitacora_id IS DISTINCT FROM OLD.bitacora_id
       AND (OLD.bitacora_id IS NOT NULL OR OLD.tipo <> 'DOBLE_TURNO' OR OLD.estado <> 'AUTORIZADA'
            OR OLD.llegada_en IS NOT NULL) THEN
      RAISE EXCEPTION 'SOLICITUD_INMUTABLE: el registro de la autorización no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    -- El fin de un doble turno se anota una sola vez, si alguien lo marcó y nunca en el futuro.
    IF NEW.termino_en IS DISTINCT FROM OLD.termino_en
       AND (OLD.termino_en IS NOT NULL OR NEW.termino_en IS NULL OR OLD.tipo <> 'DOBLE_TURNO'
            OR OLD.estado <> 'AUTORIZADA' OR NEW.termino_en > clock_timestamp()
            OR NOT EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = OLD.id)) THEN
      RAISE EXCEPTION 'DOBLE_TURNO_INVALIDO: el fin se anota una sola vez y solo en un doble turno marcado'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.llegada_en IS DISTINCT FROM OLD.llegada_en OR NEW.llegada_distancia_m IS DISTINCT FROM OLD.llegada_distancia_m THEN
      IF OLD.llegada_en IS NOT NULL OR OLD.estado <> 'AUTORIZADA'
         OR NEW.llegada_en IS NULL OR NEW.llegada_distancia_m IS NULL THEN
        RAISE EXCEPTION 'LLEGADA_INVALIDA: la llegada se registra una sola vez y solo si está autorizado'
          USING ERRCODE = 'check_violation';
      END IF;
      -- El doble turno lo marca el propio agente con su app, dentro de la geocerca, después de
      -- autorizado y con el puesto todavía pendiente. Nadie lo marca por él.
      IF OLD.tipo = 'DOBLE_TURNO' AND (
           OLD.termino_en IS NOT NULL
           OR EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = OLD.id)
           OR (SELECT estado FROM relevo WHERE id = OLD.relevo_id) <> 'PENDIENTE'
           OR lectura_valida_para_sistema(NEW.llegada_lectura_id, OLD.agente_id, OLD.sede_id,
                                          NEW.llegada_distancia_m) IS NOT TRUE
           OR NOT EXISTS (SELECT 1 FROM lectura_ubicacion l
                           WHERE l.id = NEW.llegada_lectura_id
                             AND l.hora_recepcion >= OLD.resuelto_en)) THEN
        RAISE EXCEPTION 'DOBLE_TURNO_SIN_MARCA: falta la ubicación del propio agente, dentro de la sede y de después de la autorización'
          USING ERRCODE = 'check_violation';
      END IF;
      NEW.llegada_en := now();
    ELSIF NEW.llegada_lectura_id IS DISTINCT FROM OLD.llegada_lectura_id AND NEW.llegada_lectura_id IS NOT NULL THEN
      RAISE EXCEPTION 'LLEGADA_INVALIDA: la lectura de llegada no se cambia' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
  END IF;

  IF NEW.llegada_en IS NOT NULL OR NEW.llegada_distancia_m IS NOT NULL OR NEW.llegada_lectura_id IS NOT NULL
     OR NEW.bitacora_id IS NOT NULL OR NEW.termino_en IS NOT NULL THEN
    RAISE EXCEPTION 'LLEGADA_INVALIDA: primero se autoriza' USING ERRCODE = 'check_violation';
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

-- ---------- 7) Lo que mira quién tiene puesto ----------
-- (V31) Quien terminó su cobertura en doble turno puede cubrir otra vez en el mismo turno.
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
                    AND a.turno = NEW.turno AND a.estado <> 'CANCELADA'
                    AND a.termino_en IS NULL) THEN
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

-- (V40) «Viene de doblar» solo si de verdad marcó ese doble turno, o esa cobertura por horas (D121).
CREATE OR REPLACE FUNCTION ubicaciones_desde(p_asignacion bigint) RETURNS timestamptz
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT CASE
           WHEN EXISTS (SELECT 1 FROM asignacion p
                         WHERE p.agente_id = a.agente_id AND p.estado <> 'CANCELADA'
                           AND p.inicio < a.inicio AND p.fin > a.inicio - interval '1 hour'
                           AND NOT EXISTS (
                                 SELECT 1 FROM cobertura c JOIN relevo r ON r.asignacion_id = c.asignacion_id
                                  WHERE c.asignacion_id = p.id AND c.horas IS NOT NULL
                                    AND r.estado NOT IN ('VALIDADO','VALIDADO_CON_EXCEPCION')))
             OR EXISTS (SELECT 1 FROM solicitud s
                         WHERE s.agente_id = a.agente_id AND s.tipo = 'DOBLE_TURNO'
                           AND s.estado = 'AUTORIZADA' AND s.turno <> a.turno
                           AND EXISTS (SELECT 1 FROM contingencia c WHERE c.solicitud_id = s.id)
                           AND s.fecha_operativa = a.fecha_operativa
                                                   - CASE a.turno WHEN 'DIURNO' THEN 1 ELSE 0 END)
           THEN least(a.inicio - interval '10 minutes',
                      llegada_a_su_turno(a.id) - interval '5 minutes')
           ELSE a.inicio - interval '1 hour'
         END
    FROM asignacion a WHERE a.id = p_asignacion
$$;

-- (V7) Quien cubrió por horas y ya terminó no cuenta como agente que se queda en la sede.
CREATE OR REPLACE FUNCTION agentes_que_quedan(p_sede smallint, p_fecha date, p_turno text, p_excepto bigint)
RETURNS integer LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT count(*)::integer FROM relevo r
   WHERE r.sede_id = p_sede AND r.fecha_operativa = p_fecha AND r.turno = p_turno
     AND r.id <> p_excepto AND r.estado IN ('VALIDADO','VALIDADO_CON_EXCEPCION')
     AND NOT EXISTS (SELECT 1 FROM asignacion a
                      WHERE a.id = r.asignacion_id AND a.termino_en IS NOT NULL)
     AND NOT EXISTS (SELECT 1 FROM solicitud s
                      WHERE s.relevo_origen_id = r.id AND cambio_vigente(s))
$$;

-- ---------- Permisos de la base (D25) ----------
-- cecom_app y cecom_backup ya tienen permisos sobre las tablas completas: las columnas nuevas quedan
-- incluidas. Nadie gana UPDATE ni DELETE sobre contingencia, hora_extra ni bitácora.
REVOKE ALL ON FUNCTION doble_turno_terminado(bigint), asignacion_termino_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION doble_turno_terminado(bigint), asignacion_termino_reglas() TO cecom_app;
