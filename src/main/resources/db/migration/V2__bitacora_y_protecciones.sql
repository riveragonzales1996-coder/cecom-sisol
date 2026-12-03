-- =====================================================================
-- V2 · Bitácora de solo agregar con cadena de hashes, y protecciones
-- de "solo agregar" para las tablas de auditoría.
-- =====================================================================

-- El id NO tiene valor por defecto: lo asigna el disparador, en orden de cadena.
CREATE SEQUENCE bitacora_id_seq;
CREATE TABLE bitacora (
    id               bigint PRIMARY KEY,
    hora_servidor    timestamptz NOT NULL DEFAULT clock_timestamp(),
    usuario_id       bigint REFERENCES usuario(id),
    usuario_nombre   text NOT NULL CHECK (length(usuario_nombre) BETWEEN 1 AND 120),
    rol              text NOT NULL CHECK (rol IN ('ADMIN','OPERADOR','SUPERVISOR','PANTALLA','AGENTE','SISTEMA')),
    sede_id          smallint REFERENCES sede(id),
    accion           text NOT NULL CHECK (accion ~ '^[A-Z0-9_]{3,60}$'),
    detalle          jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (length(detalle::text) <= 8000),
    origen           text NOT NULL CHECK (origen IN ('USUARIO','SISTEMA')),
    anula_a          bigint UNIQUE REFERENCES bitacora(id),
    motivo_anulacion text CHECK (length(motivo_anulacion) <= 500),
    hash_anterior    bytea NOT NULL,
    hash             bytea NOT NULL UNIQUE,
    CONSTRAINT bitacora_anulacion_con_motivo CHECK
      ((anula_a IS NULL AND motivo_anulacion IS NULL) OR
       (anula_a IS NOT NULL AND motivo_anulacion IS NOT NULL AND length(btrim(motivo_anulacion)) >= 10))
);
CREATE INDEX bitacora_hora_ix ON bitacora (hora_servidor);
CREATE INDEX bitacora_sede_ix ON bitacora (sede_id, hora_servidor);

-- Cabeza de la cadena: una sola fila con el último hash. Solo la toca el
-- disparador (SECURITY DEFINER); la aplicación no tiene permisos sobre ella.
CREATE TABLE bitacora_cabeza (
    id          smallint PRIMARY KEY CHECK (id = 1),
    ultimo_id   bigint NOT NULL,
    ultimo_hash bytea NOT NULL
);
INSERT INTO bitacora_cabeza VALUES (1, 0, decode(repeat('00', 32), 'hex'));

-- Texto canónico de un registro (JSON escapado: no hay ambigüedad de separadores).
CREATE FUNCTION bitacora_texto_canonico(b bitacora) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
  SELECT jsonb_build_array(
           encode(b.hash_anterior, 'hex'),
           b.id,
           to_char(b.hora_servidor AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
           b.usuario_id, b.usuario_nombre, b.rol, b.sede_id, b.accion,
           b.detalle, b.origen, b.anula_a, b.motivo_anulacion)::text
$$;

CREATE FUNCTION bitacora_encadenar() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
  cab bitacora_cabeza%ROWTYPE;
  objetivo bitacora%ROWTYPE;
BEGIN
  -- Serializa las inserciones: la fila cabeza se bloquea hasta el COMMIT.
  SELECT * INTO cab FROM bitacora_cabeza WHERE id = 1 FOR UPDATE;

  IF NEW.anula_a IS NOT NULL THEN
    SELECT * INTO objetivo FROM bitacora WHERE id = NEW.anula_a;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'BITACORA: el registro a anular (%) no existe', NEW.anula_a;
    END IF;
    IF objetivo.anula_a IS NOT NULL THEN
      RAISE EXCEPTION 'BITACORA: no se puede anular una anulación';
    END IF;
  END IF;

  -- El servidor fija id, hora y hashes; lo que envíe el cliente se ignora.
  NEW.id            := nextval('bitacora_id_seq');
  NEW.hora_servidor := clock_timestamp();
  NEW.hash_anterior := cab.ultimo_hash;
  NEW.hash          := digest(bitacora_texto_canonico(NEW), 'sha256');

  UPDATE bitacora_cabeza SET ultimo_id = NEW.id, ultimo_hash = NEW.hash WHERE id = 1;
  RETURN NEW;
END $$;

CREATE TRIGGER bitacora_encadenar_trg BEFORE INSERT ON bitacora
  FOR EACH ROW EXECUTE FUNCTION bitacora_encadenar();

-- Prohibido modificar o borrar (además de no tener permisos).
CREATE FUNCTION prohibir_cambios() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'SOLO_AGREGAR: % en % no está permitido', TG_OP, TG_TABLE_NAME
    USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER bitacora_sin_update_delete BEFORE UPDATE OR DELETE ON bitacora
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();
CREATE TRIGGER bitacora_sin_truncate BEFORE TRUNCATE ON bitacora
  FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios();
CREATE TRIGGER bitacora_cabeza_sin_delete BEFORE DELETE OR TRUNCATE ON bitacora_cabeza
  FOR EACH STATEMENT EXECUTE FUNCTION prohibir_cambios();

-- Verifica toda la cadena. Devuelve el primer id roto, o NULL si está íntegra.
CREATE FUNCTION bitacora_verificar_cadena() RETURNS bigint
LANGUAGE plpgsql STABLE AS $$
DECLARE
  r bitacora%ROWTYPE;
  previo bytea := decode(repeat('00', 32), 'hex');
BEGIN
  FOR r IN SELECT * FROM bitacora ORDER BY id LOOP
    IF r.hash_anterior <> previo OR r.hash <> digest(bitacora_texto_canonico(r), 'sha256') THEN
      RETURN r.id;
    END IF;
    previo := r.hash;
  END LOOP;
  -- Detecta borrado del final: la cabeza debe coincidir con el último registro.
  IF previo <> (SELECT ultimo_hash FROM bitacora_cabeza WHERE id = 1) THEN
    RETURN -1;
  END IF;
  RETURN NULL;
END $$;

-- ---------- "Solo agregar" para otras tablas de auditoría ----------
-- Permite un único tipo de UPDATE: que la base ponga en NULL la columna
-- indicada (TG_ARGV[0]) por el borrado automático de ubicaciones a los 90 días.
CREATE FUNCTION solo_agregar() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  col text := TG_ARGV[0];
BEGIN
  IF TG_OP = 'UPDATE' AND col IS NOT NULL
     AND (to_jsonb(NEW) ->> col) IS NULL
     AND (to_jsonb(NEW) - col) = (to_jsonb(OLD) - col) THEN
    RETURN NEW;
  END IF;
  RAISE EXCEPTION 'SOLO_AGREGAR: % en % no está permitido', TG_OP, TG_TABLE_NAME
    USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON sede_geocerca_historial FOR EACH ROW EXECUTE FUNCTION solo_agregar();
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON ingreso_historial       FOR EACH ROW EXECUTE FUNCTION solo_agregar();
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON consentimiento          FOR EACH ROW EXECUTE FUNCTION solo_agregar();
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON acceso_ubicacion_log    FOR EACH ROW EXECUTE FUNCTION solo_agregar();
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON contingencia            FOR EACH ROW EXECUTE FUNCTION solo_agregar();
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON hora_extra              FOR EACH ROW EXECUTE FUNCTION solo_agregar();
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON excepcion_relevo        FOR EACH ROW EXECUTE FUNCTION solo_agregar('lectura_id');
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON pulso                   FOR EACH ROW EXECUTE FUNCTION solo_agregar('lectura_id');
CREATE TRIGGER solo_agregar_trg BEFORE UPDATE OR DELETE ON novedad                 FOR EACH ROW EXECUTE FUNCTION solo_agregar('lectura_id');

-- Una lectura de ubicación nunca se modifica (solo se borra al vencer la retención).
CREATE FUNCTION lectura_inmutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'UBICACION_INMUTABLE: las lecturas de ubicación no se modifican'
    USING ERRCODE = 'insufficient_privilege';
END $$;
CREATE TRIGGER lectura_inmutable_trg BEFORE UPDATE ON lectura_ubicacion
  FOR EACH ROW EXECUTE FUNCTION lectura_inmutable();

-- ---------- Turno y fecha operativa (hora de Lima) ----------
CREATE FUNCTION turno_de(ts timestamptz, OUT fecha_operativa date, OUT turno text)
LANGUAGE plpgsql STABLE AS $$
DECLARE
  l timestamp := ts AT TIME ZONE 'America/Lima';
BEGIN
  IF l::time >= time '07:00' AND l::time < time '19:00' THEN
    fecha_operativa := l::date; turno := 'DIURNO';
  ELSIF l::time >= time '19:00' THEN
    fecha_operativa := l::date; turno := 'NOCTURNO';
  ELSE
    fecha_operativa := l::date - 1; turno := 'NOCTURNO';
  END IF;
END $$;
