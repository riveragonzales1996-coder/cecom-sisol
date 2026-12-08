-- =====================================================================
-- V23 · Fase F1.8 (segunda parte): ocurrencias con foto (D58, D155 a D157).
--   * El agente reporta una ocurrencia con un texto y hasta 3 fotos. El
--     texto va en novedad (tipo NOVEDAD, solo agregar).
--   * Las fotos se guardan en la base, ya reescritas por el servidor (sin
--     los datos ocultos de la cámara, como la ubicación). No se borran
--     filas: a los 90 días (editable) la IMAGEN se vacía y queda la
--     constancia de que existió.
--   * Atender una ocurrencia es escribir una respuesta (solo agregar).
--     Atienden y ven las fotos: administrador, operador y supervisor.
-- =====================================================================

CREATE TABLE ocurrencia_foto (
    id          bigserial PRIMARY KEY,
    novedad_id  bigint NOT NULL REFERENCES novedad(id),
    orden       smallint NOT NULL CHECK (orden BETWEEN 1 AND 5),
    imagen      bytea,                                   -- JPEG reescrito por el servidor
    bytes       integer NOT NULL CHECK (bytes BETWEEN 1 AND 1500000),
    ancho       integer NOT NULL CHECK (ancho BETWEEN 1 AND 4096),
    alto        integer NOT NULL CHECK (alto BETWEEN 1 AND 4096),
    creado_en   timestamptz NOT NULL DEFAULT now(),
    borrada_en  timestamptz,                             -- cuándo se vació por antigüedad
    CONSTRAINT ocurrencia_foto_unica UNIQUE (novedad_id, orden),
    CONSTRAINT ocurrencia_foto_borrada CHECK ((imagen IS NULL) = (borrada_en IS NOT NULL))
);

-- Lo único que cambia en una foto: vaciar la imagen cuando ya cumplió su tiempo de retención.
CREATE FUNCTION ocurrencia_foto_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  dias integer;
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'FOTO_NO_SE_BORRA: la foto % no se elimina; su imagen se vacía al cumplir la retención', OLD.id
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  IF NEW.id <> OLD.id OR NEW.novedad_id <> OLD.novedad_id OR NEW.orden <> OLD.orden
     OR NEW.bytes <> OLD.bytes OR NEW.ancho <> OLD.ancho OR NEW.alto <> OLD.alto
     OR NEW.creado_en <> OLD.creado_en OR OLD.imagen IS NULL OR NEW.imagen IS NOT NULL THEN
    RAISE EXCEPTION 'FOTO_INMUTABLE: de la foto % solo se puede vaciar la imagen', OLD.id
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT valor::integer INTO dias FROM configuracion WHERE clave = 'ocurrencia.retencion_fotos_dias';
  IF dias IS NULL OR dias < 1 THEN
    dias := 90;
  END IF;
  IF OLD.creado_en > now() - make_interval(days => dias) THEN
    RAISE EXCEPTION 'RETENCION_VIGENTE: la foto % aún no cumple % días', OLD.id, dias
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER ocurrencia_foto_reglas_trg BEFORE UPDATE OR DELETE ON ocurrencia_foto
  FOR EACH ROW EXECUTE FUNCTION ocurrencia_foto_reglas();

CREATE TABLE ocurrencia_atencion (
    novedad_id   bigint PRIMARY KEY REFERENCES novedad(id),
    atendida_por bigint NOT NULL REFERENCES usuario(id),
    atendida_en  timestamptz NOT NULL DEFAULT now(),
    respuesta    text NOT NULL CHECK (length(btrim(respuesta)) BETWEEN 5 AND 500)
);
CREATE TRIGGER ocurrencia_atencion_sin_cambios BEFORE UPDATE OR DELETE ON ocurrencia_atencion
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

GRANT SELECT, INSERT ON ocurrencia_foto, ocurrencia_atencion TO cecom_app;
GRANT UPDATE (imagen, borrada_en) ON ocurrencia_foto TO cecom_app;
GRANT USAGE ON SEQUENCE ocurrencia_foto_id_seq TO cecom_app;
GRANT EXECUTE ON FUNCTION ocurrencia_foto_reglas() TO cecom_app;
GRANT SELECT ON ocurrencia_foto, ocurrencia_atencion TO cecom_backup;
GRANT SELECT ON SEQUENCE ocurrencia_foto_id_seq TO cecom_backup;

CREATE INDEX novedad_tipo_hora_ix ON novedad (tipo, hora_recepcion DESC);

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('ocurrencia.fotos_max',            '3',  'ENTERO', 0, 5,    'Fotos que puede llevar una ocurrencia'),
  ('ocurrencia.retencion_fotos_dias', '90', 'ENTERO', 1, 3650, 'Días que se guardan las fotos de las ocurrencias');

INSERT INTO permiso (id, codigo, descripcion) VALUES
  (39, 'OCURRENCIA_ATENDER', 'Ver las fotos de una ocurrencia y atenderla');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo = 'OCURRENCIA_ATENDER';
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo = 'OCURRENCIA_ATENDER';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'OCURRENCIA_ATENDER';
