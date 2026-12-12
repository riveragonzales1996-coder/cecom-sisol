-- =====================================================================
-- V32: cambio de sede por fuerza mayor con el turno ya empezado (D226).
-- Solo el administrador, con motivo. El turno del agente (asignación y relevo) pasa a la sede
-- nueva; si ya había llegado, vuelve a «pendiente» y debe marcar su llegada otra vez allí. Lo que
-- había antes (quién validó, a qué hora, con qué lectura) NO se pierde: queda en esta tabla, que
-- solo se agrega. El tareo usa la llegada original para contar el turno completo en la sede nueva
-- y para la salida de quien entregó el puesto en la sede de origen.
-- =====================================================================

CREATE TABLE cambio_fuerza_mayor (
    id                          bigserial PRIMARY KEY,
    relevo_id                   bigint NOT NULL REFERENCES relevo(id),
    asignacion_id               bigint NOT NULL REFERENCES asignacion(id),
    agente_id                   bigint NOT NULL REFERENCES agente(id),
    fecha_operativa             date NOT NULL,
    turno                       text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    sede_origen_id              smallint NOT NULL REFERENCES sede(id),
    sede_destino_id             smallint NOT NULL REFERENCES sede(id),
    estado_antes                text NOT NULL CHECK (estado_antes IN ('PENDIENTE','VALIDADO')),
    validado_en_antes           timestamptz,
    validado_por_antes          bigint REFERENCES usuario(id),
    validado_por_sistema_antes  boolean NOT NULL,
    -- Sin referencia: las lecturas de ubicación se borran a los 3 meses y esto se guarda 5 años.
    lectura_antes               bigint,
    distancia_antes             numeric(9,1),
    motivo                      text NOT NULL CHECK (length(btrim(motivo)) BETWEEN 10 AND 500),
    autorizado_por              bigint NOT NULL REFERENCES usuario(id),
    hora                        timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT cambio_fm_otra_sede CHECK (sede_origen_id <> sede_destino_id),
    CONSTRAINT cambio_fm_llegada_coherente CHECK
      ((estado_antes = 'PENDIENTE') = (validado_en_antes IS NULL))
);
CREATE INDEX cambio_fuerza_mayor_relevo_idx ON cambio_fuerza_mayor (relevo_id);
CREATE INDEX cambio_fuerza_mayor_fecha_idx ON cambio_fuerza_mayor (fecha_operativa);
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON cambio_fuerza_mayor
  FOR EACH ROW EXECUTE FUNCTION solo_agregar();

-- Lo que se guarda tiene que coincidir con el relevo tal como estaba y con su asignación.
CREATE FUNCTION cambio_fuerza_mayor_coherente() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  r relevo%ROWTYPE;
  a asignacion%ROWTYPE;
BEGIN
  SELECT * INTO r FROM relevo WHERE id = NEW.relevo_id FOR UPDATE;
  SELECT * INTO a FROM asignacion WHERE id = r.asignacion_id;
  IF r.id IS NULL OR a.id <> NEW.asignacion_id OR a.agente_id <> NEW.agente_id
     OR a.tipo <> 'TITULAR' OR a.estado <> 'PROGRAMADA'
     OR r.sede_id <> NEW.sede_origen_id OR r.fecha_operativa <> NEW.fecha_operativa
     OR r.turno <> NEW.turno OR r.estado <> NEW.estado_antes
     OR r.validado_en IS DISTINCT FROM NEW.validado_en_antes
     OR r.validado_por IS DISTINCT FROM NEW.validado_por_antes
     OR r.validado_por_sistema <> NEW.validado_por_sistema_antes
     OR r.lectura_id IS DISTINCT FROM NEW.lectura_antes
     OR r.distancia_m IS DISTINCT FROM NEW.distancia_antes THEN
    RAISE EXCEPTION 'FUERZA_MAYOR_INCOHERENTE: no coincide con el puesto % tal como está', NEW.relevo_id
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM sede s WHERE s.id = NEW.sede_destino_id AND s.activa) THEN
    RAISE EXCEPTION 'SEDE_DE_BAJA: no se envía a nadie a una sede dada de baja'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM usuario u JOIN rol ro ON ro.id = u.rol_id
                  WHERE u.id = NEW.autorizado_por AND ro.codigo = 'ADMIN' AND u.estado = 'ACTIVO') THEN
    RAISE EXCEPTION 'FUERZA_MAYOR_SIN_PERMISO: solo un administrador activo lo autoriza'
      USING ERRCODE = 'check_violation';
  END IF;
  IF EXISTS (SELECT 1 FROM solicitud s
              WHERE (s.relevo_id = r.id OR s.relevo_origen_id = r.id)
                AND s.estado IN ('PENDIENTE', 'AUTORIZADA'))
     OR EXISTS (SELECT 1 FROM envio_reten e WHERE e.relevo_id = r.id AND e.estado = 'EN_CAMINO')
     OR EXISTS (SELECT 1 FROM contingencia c WHERE c.relevo_id = r.id) THEN
    RAISE EXCEPTION 'FUERZA_MAYOR_CON_ACTIVIDAD: el puesto tiene una solicitud, un retén o un doble turno en curso'
      USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER cambio_fuerza_mayor_coherente_trg BEFORE INSERT ON cambio_fuerza_mayor
  FOR EACH ROW EXECUTE FUNCTION cambio_fuerza_mayor_coherente();

-- ¿Hay un cambio por fuerza mayor de este relevo registrado en ESTA misma transacción? now() es la
-- hora de inicio de la transacción: solo una fila agregada en ella tiene esa hora. Así los
-- candados del relevo se abren únicamente junto con su constancia.
CREATE FUNCTION fuerza_mayor_en_curso(p_relevo bigint, p_sede smallint) RETURNS boolean
LANGUAGE sql STABLE SET search_path = public, pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM cambio_fuerza_mayor c
                  WHERE c.relevo_id = p_relevo AND c.sede_destino_id = p_sede AND c.hora = now())
$$;

-- Candado del relevo (V6, D31): un relevo validado no vuelve a «pendiente»... salvo en un cambio
-- por fuerza mayor de esta transacción, que deja la constancia de quién lo había validado.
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
       AND NOT (OLD.estado = 'VALIDADO' AND fuerza_mayor_en_curso(OLD.id, NEW.sede_id)) THEN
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

-- Candado de la validación del sistema (V26, V27): igual, solo se deshace en ese cambio.
CREATE OR REPLACE FUNCTION relevo_validado_por_sistema() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  quien bigint;
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.validado_por_sistema THEN
    IF NEW.estado = 'PENDIENTE' AND NOT NEW.validado_por_sistema AND NEW.lectura_id IS NULL
       AND NEW.distancia_m IS NULL AND NEW.validado_en IS NULL
       AND fuerza_mayor_en_curso(OLD.id, NEW.sede_id) THEN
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
  -- o del agente del cambio de sede autorizado, siempre con la MISMA lectura que probó la llegada.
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
  ELSE
    RAISE EXCEPTION 'VALIDACION_SISTEMA: el sistema solo registra llegadas (titular, retén o cambio de sede)'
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

-- La asignación de un turno ya empezado tampoco cambia de sede si no es por fuerza mayor.
CREATE FUNCTION asignacion_sede_por_fuerza_mayor() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  rel bigint;
BEGIN
  IF NEW.sede_id IS DISTINCT FROM OLD.sede_id AND OLD.inicio <= now() THEN
    SELECT r.id INTO rel FROM relevo r WHERE r.asignacion_id = NEW.id;
    IF rel IS NULL OR NOT fuerza_mayor_en_curso(rel, NEW.sede_id) THEN
      RAISE EXCEPTION 'TURNO_EMPEZADO: la sede de un turno ya empezado solo cambia por fuerza mayor'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER asignacion_sede_por_fuerza_mayor_trg BEFORE UPDATE OF sede_id ON asignacion
  FOR EACH ROW EXECUTE FUNCTION asignacion_sede_por_fuerza_mayor();

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT ON cambio_fuerza_mayor TO cecom_app;
GRANT USAGE ON SEQUENCE cambio_fuerza_mayor_id_seq TO cecom_app;
GRANT SELECT ON cambio_fuerza_mayor TO cecom_backup;
GRANT SELECT ON SEQUENCE cambio_fuerza_mayor_id_seq TO cecom_backup;
REVOKE ALL ON FUNCTION fuerza_mayor_en_curso(bigint, smallint), cambio_fuerza_mayor_coherente(),
  asignacion_sede_por_fuerza_mayor()
FROM PUBLIC;
GRANT EXECUTE ON FUNCTION fuerza_mayor_en_curso(bigint, smallint), cambio_fuerza_mayor_coherente(),
  asignacion_sede_por_fuerza_mayor()
TO cecom_app;
