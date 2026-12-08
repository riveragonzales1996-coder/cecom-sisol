-- =====================================================================
-- V25 · Fase F2.1: ingreso del agente a la app (D163, D172, D173).
--   * El agente no tiene contraseña. El administrador genera un CÓDIGO
--     de un solo uso; el agente lo escribe con su DNI y su celular queda
--     registrado a su nombre.
--   * Un agente, un celular: activar otro celular bloquea el anterior.
--   * La base guarda solo HUELLAS: la del código (Argon2id) y la del
--     secreto del celular (SHA-256). Ni el código ni el secreto se pueden
--     leer de la base.
--   * Nada se borra: un código se usa o se anula; un celular se revoca.
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

-- ---------- Códigos de activación ----------
CREATE TABLE app_activacion (
    id             bigserial PRIMARY KEY,
    agente_id      bigint NOT NULL REFERENCES agente(id),
    huella_codigo  text NOT NULL CHECK (huella_codigo LIKE '$argon2id$%'),
    creado_por     bigint NOT NULL REFERENCES usuario(id),
    creado_en      timestamptz NOT NULL DEFAULT now(),
    vence_en       timestamptz NOT NULL,
    intentos       smallint NOT NULL DEFAULT 0 CHECK (intentos BETWEEN 0 AND 5),
    usado_en       timestamptz,
    anulado_en     timestamptz,
    anulado_motivo text CHECK (anulado_motivo IN ('NUEVO_CODIGO', 'INTENTOS', 'BLOQUEO', 'BAJA')),
    CONSTRAINT app_activacion_vigencia CHECK
      (vence_en > creado_en AND vence_en <= creado_en + interval '3 days 1 minute'),
    CONSTRAINT app_activacion_anulacion CHECK ((anulado_en IS NULL) = (anulado_motivo IS NULL)),
    CONSTRAINT app_activacion_un_final CHECK (usado_en IS NULL OR anulado_en IS NULL)
);
-- Un solo código abierto (ni usado ni anulado) por agente.
CREATE UNIQUE INDEX app_activacion_abierta_uq ON app_activacion (agente_id)
  WHERE usado_en IS NULL AND anulado_en IS NULL;
CREATE INDEX app_activacion_agente_ix ON app_activacion (agente_id, id DESC);

CREATE FUNCTION app_activacion_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT tiene_permiso(NEW.creado_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: el código de la app lo genera un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente a WHERE a.id = NEW.agente_id AND a.activo) THEN
      RAISE EXCEPTION 'AGENTE_DE_BAJA: no se genera un código para un agente dado de baja'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.intentos <> 0 OR NEW.usado_en IS NOT NULL OR NEW.anulado_en IS NOT NULL THEN
      RAISE EXCEPTION 'CODIGO_INVALIDO: un código nuevo empieza sin usar' USING ERRCODE = 'check_violation';
    END IF;
    NEW.creado_en := now();
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.agente_id <> OLD.agente_id OR NEW.huella_codigo <> OLD.huella_codigo
     OR NEW.creado_por <> OLD.creado_por OR NEW.creado_en <> OLD.creado_en OR NEW.vence_en <> OLD.vence_en THEN
    RAISE EXCEPTION 'CODIGO_INMUTABLE: un código de la app no se modifica' USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.usado_en IS NOT NULL OR OLD.anulado_en IS NOT NULL THEN
    RAISE EXCEPTION 'CODIGO_CERRADO: ese código ya se usó o se anuló' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.intentos NOT IN (OLD.intentos, OLD.intentos + 1) THEN
    RAISE EXCEPTION 'CODIGO_INVALIDO: los intentos fallidos solo suman de uno en uno'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.usado_en IS NOT NULL THEN
    IF OLD.vence_en <= now() THEN
      RAISE EXCEPTION 'CODIGO_VENCIDO: ese código ya venció' USING ERRCODE = 'check_violation';
    END IF;
    NEW.usado_en := now();
  ELSIF NEW.anulado_en IS NOT NULL THEN
    NEW.anulado_en := now();
  ELSIF NEW.intentos >= 5 THEN
    -- Al quinto intento fallido el código se anula solo (lo decide la base, no el programa).
    NEW.anulado_en := now();
    NEW.anulado_motivo := 'INTENTOS';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER app_activacion_reglas_trg BEFORE INSERT OR UPDATE ON app_activacion
  FOR EACH ROW EXECUTE FUNCTION app_activacion_reglas();
CREATE TRIGGER app_activacion_sin_borrar BEFORE DELETE ON app_activacion
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- ---------- Celulares registrados ----------
CREATE TABLE app_dispositivo (
    id              bigserial PRIMARY KEY,
    agente_id       bigint NOT NULL REFERENCES agente(id),
    activacion_id   bigint NOT NULL UNIQUE REFERENCES app_activacion(id),  -- un código, un celular
    huella          bytea NOT NULL UNIQUE CHECK (octet_length(huella) = 32),
    modelo          text NOT NULL CHECK (length(modelo) BETWEEN 1 AND 80),
    android         text NOT NULL CHECK (length(android) BETWEEN 1 AND 20),
    app_version     text NOT NULL CHECK (length(app_version) BETWEEN 1 AND 20),
    registrado_en   timestamptz NOT NULL DEFAULT now(),
    ultimo_contacto timestamptz NOT NULL DEFAULT now(),
    revocado_en     timestamptz,
    revocado_por    bigint REFERENCES usuario(id),
    revocado_motivo text CHECK (revocado_motivo IN
                      ('NUEVO_CELULAR', 'BLOQUEO', 'BAJA', 'SALIDA', 'INACTIVIDAD')),
    CONSTRAINT app_dispositivo_revocacion CHECK ((revocado_en IS NULL) = (revocado_motivo IS NULL)),
    CONSTRAINT app_dispositivo_bloqueo_con_autor CHECK
      (revocado_motivo IS DISTINCT FROM 'BLOQUEO' OR revocado_por IS NOT NULL)
);
-- Un agente, un celular vigente.
CREATE UNIQUE INDEX app_dispositivo_vigente_uq ON app_dispositivo (agente_id) WHERE revocado_en IS NULL;
CREATE INDEX app_dispositivo_agente_ix ON app_dispositivo (agente_id, id DESC);

CREATE FUNCTION app_dispositivo_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    -- Un celular se registra solo con un código de ESE agente, usado y sin anular.
    IF NOT EXISTS (SELECT 1 FROM app_activacion c
                    WHERE c.id = NEW.activacion_id AND c.agente_id = NEW.agente_id
                      AND c.usado_en IS NOT NULL AND c.anulado_en IS NULL) THEN
      RAISE EXCEPTION 'ACTIVACION_REQUERIDA: el celular se registra con un código válido de ese agente'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM agente a WHERE a.id = NEW.agente_id AND a.activo) THEN
      RAISE EXCEPTION 'AGENTE_DE_BAJA: no se registra el celular de un agente dado de baja'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.revocado_en IS NOT NULL OR NEW.revocado_por IS NOT NULL THEN
      RAISE EXCEPTION 'CELULAR_INVALIDO: un celular nuevo empieza vigente' USING ERRCODE = 'check_violation';
    END IF;
    NEW.registrado_en := now();
    NEW.ultimo_contacto := now();
    RETURN NEW;
  END IF;

  IF NEW.id <> OLD.id OR NEW.agente_id <> OLD.agente_id OR NEW.activacion_id <> OLD.activacion_id
     OR NEW.huella <> OLD.huella OR NEW.modelo <> OLD.modelo OR NEW.registrado_en <> OLD.registrado_en THEN
    RAISE EXCEPTION 'CELULAR_INMUTABLE: de quién es un celular registrado no se modifica'
      USING ERRCODE = 'check_violation';
  END IF;
  IF OLD.revocado_en IS NOT NULL THEN
    RAISE EXCEPTION 'CELULAR_REVOCADO: ese celular ya no está registrado; hace falta un código nuevo'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.ultimo_contacto < OLD.ultimo_contacto THEN
    RAISE EXCEPTION 'CELULAR_INVALIDO: el último contacto no retrocede' USING ERRCODE = 'check_violation';
  END IF;
  IF NEW.revocado_en IS NOT NULL THEN
    IF NEW.revocado_motivo = 'BLOQUEO' AND NOT tiene_permiso(NEW.revocado_por, 'PERSONAL_GESTIONAR') THEN
      RAISE EXCEPTION 'PERSONAL_SIN_PERMISO: la app la bloquea un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.revocado_en := now();
  ELSIF NEW.revocado_por IS NOT NULL THEN
    RAISE EXCEPTION 'CELULAR_INVALIDO: falta la fecha del bloqueo' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER app_dispositivo_reglas_trg BEFORE INSERT OR UPDATE ON app_dispositivo
  FOR EACH ROW EXECUTE FUNCTION app_dispositivo_reglas();
CREATE TRIGGER app_dispositivo_sin_borrar BEFORE DELETE ON app_dispositivo
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- ---------- Intentos de activación (para los límites por conexión) ----------
CREATE TABLE app_intento (
    id         bigserial PRIMARY KEY,
    ip         inet,
    agente_id  bigint REFERENCES agente(id),
    resultado  text NOT NULL CHECK (resultado IN ('EXITO', 'FALLO', 'LIMITE')),
    hora       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX app_intento_ip_ix ON app_intento (ip, hora DESC);
CREATE TRIGGER app_intento_sin_cambios BEFORE UPDATE OR DELETE ON app_intento
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

-- ---------- Dar de baja a un agente cierra su app ----------
-- Lo hace la base, en la misma operación de la baja: no depende de que el programa se acuerde.
CREATE FUNCTION agente_baja_cierra_app() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  UPDATE app_dispositivo SET revocado_en = now(), revocado_motivo = 'BAJA'
   WHERE agente_id = NEW.id AND revocado_en IS NULL;
  UPDATE app_activacion SET anulado_en = now(), anulado_motivo = 'BAJA'
   WHERE agente_id = NEW.id AND usado_en IS NULL AND anulado_en IS NULL;
  RETURN NULL;
END $$;
CREATE TRIGGER agente_baja_cierra_app_trg AFTER UPDATE OF activo ON agente
  FOR EACH ROW WHEN (OLD.activo AND NOT NEW.activo)
  EXECUTE FUNCTION agente_baja_cierra_app();

-- ---------- Aviso de uso de la ubicación ----------
-- El texto 0.1 (borrador legal) pasa a ser el vigente hasta que el abogado entregue el definitivo.
UPDATE texto_consentimiento SET vigente_desde = now() WHERE version = '0.1' AND vigente_desde IS NULL;
CREATE INDEX consentimiento_agente_version_ix ON consentimiento (agente_id, version, id DESC);

-- ---------- Configuración ----------
INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('app.codigo_vigencia_min',     '1440', 'ENTERO', 10, 4320, 'Minutos que vale un código de activación de la app'),
  ('app.sesion_inactividad_dias', '60',   'ENTERO', 7,  365,  'Días sin conexión tras los que un celular deja de estar registrado');

-- ---------- Permisos de la base ----------
GRANT SELECT, INSERT ON app_activacion, app_dispositivo, app_intento TO cecom_app;
GRANT UPDATE (intentos, usado_en, anulado_en, anulado_motivo) ON app_activacion TO cecom_app;
GRANT UPDATE (android, app_version, ultimo_contacto, revocado_en, revocado_por, revocado_motivo)
  ON app_dispositivo TO cecom_app;
GRANT USAGE ON SEQUENCE app_activacion_id_seq, app_dispositivo_id_seq, app_intento_id_seq TO cecom_app;
-- El respaldo lee todo (las huellas no permiten recuperar el código ni el secreto).
GRANT SELECT ON app_activacion, app_dispositivo, app_intento TO cecom_backup;
GRANT SELECT ON SEQUENCE app_activacion_id_seq, app_dispositivo_id_seq, app_intento_id_seq TO cecom_backup;

REVOKE ALL ON FUNCTION app_activacion_reglas(), app_dispositivo_reglas(), agente_baja_cierra_app() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_activacion_reglas(), app_dispositivo_reglas(), agente_baja_cierra_app() TO cecom_app;
