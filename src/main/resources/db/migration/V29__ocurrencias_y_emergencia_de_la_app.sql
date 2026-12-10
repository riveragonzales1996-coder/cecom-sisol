-- =====================================================================
-- V29 · Fase F2.4: ocurrencias con foto y emergencia desde la app.
--   * Cada foto de una ocurrencia llega en un envío aparte (hallazgo 47):
--     se guarda ya reescrita en ocurrencia_foto_subida hasta que llega la
--     ocurrencia que las junta, en una sola operación. Lo que nadie junta se
--     borra solo a las 24 horas.
--   * La emergencia puede llevar la ubicación de ese momento (D204): en
--     turno, siempre; fuera de turno, solo si el agente lo elige al enviarla.
--     Va en emergencia_ubicacion, APARTE de las ubicaciones del turno: no
--     valida llegadas ni reportes ni aparece en el mapa de agentes. Solo
--     agregar; se borra con el mismo plazo que las ubicaciones (90 días o
--     más, V24).
--   * Teléfono de la central para el botón «Llamar a la central» (D208).
-- Regla D25: cada migración concede sus permisos explícitamente.
-- =====================================================================

CREATE TABLE ocurrencia_foto_subida (
    id         bigserial PRIMARY KEY,
    agente_id  bigint NOT NULL REFERENCES agente(id),
    uuid       uuid NOT NULL,                  -- el de la ocurrencia que las va a juntar
    orden      smallint NOT NULL CHECK (orden BETWEEN 1 AND 5),
    imagen     bytea NOT NULL,                 -- JPEG ya reescrito por el servidor
    bytes      integer NOT NULL CHECK (bytes BETWEEN 1 AND 1500000),
    ancho      integer NOT NULL CHECK (ancho BETWEEN 1 AND 4096),
    alto       integer NOT NULL CHECK (alto BETWEEN 1 AND 4096),
    subida_en  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ocurrencia_foto_subida_unica UNIQUE (uuid, orden),
    CONSTRAINT ocurrencia_foto_subida_tamano CHECK (bytes = length(imagen))
);
CREATE INDEX ocurrencia_foto_subida_agente_ix ON ocurrencia_foto_subida (agente_id);
CREATE INDEX ocurrencia_foto_subida_hora_ix ON ocurrencia_foto_subida (subida_en);

-- La aplicación las junta (y las borra) o las borra a las 24 horas. Volver a subir la misma foto
-- (un reintento) la reemplaza.
GRANT SELECT, INSERT, UPDATE, DELETE ON ocurrencia_foto_subida TO cecom_app;
GRANT USAGE ON SEQUENCE ocurrencia_foto_subida_id_seq TO cecom_app;
GRANT SELECT ON ocurrencia_foto_subida TO cecom_backup;
GRANT SELECT ON SEQUENCE ocurrencia_foto_subida_id_seq TO cecom_backup;

CREATE TABLE emergencia_ubicacion (
    id             bigserial PRIMARY KEY,
    novedad_id     bigint NOT NULL REFERENCES novedad(id),
    latitud        numeric(9,6) NOT NULL CHECK (latitud BETWEEN -90 AND 90),
    longitud       numeric(9,6) NOT NULL CHECK (longitud BETWEEN -180 AND 180),
    precision_m    numeric(7,1) NOT NULL CHECK (precision_m BETWEEN 0 AND 100000),
    hora_toma      timestamptz NOT NULL,          -- cuándo la tomó el celular (su reloj)
    hora_recepcion timestamptz NOT NULL DEFAULT now(),
    proveedor      text CHECK (length(proveedor) <= 20),
    simulada       boolean NOT NULL DEFAULT false,
    en_turno       boolean NOT NULL               -- false: fuera de turno, la eligió el agente
);
CREATE INDEX emergencia_ubicacion_novedad_ix ON emergencia_ubicacion (novedad_id, hora_toma DESC);
CREATE INDEX emergencia_ubicacion_recepcion_ix ON emergencia_ubicacion (hora_recepcion);

-- Solo agregar (regla 2: ninguna ubicación se corrige). Se borra únicamente lo que ya cumplió el
-- plazo de retención de las ubicaciones, con el mismo piso de 90 días que V24.
CREATE FUNCTION emergencia_ubicacion_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
DECLARE
  dias integer;
BEGIN
  IF TG_OP = 'UPDATE' THEN
    RAISE EXCEPTION 'SOLO_AGREGAR: la ubicación de una emergencia no se cambia'
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  SELECT valor::integer INTO dias FROM configuracion WHERE clave = 'datos.retencion_ubicacion_dias';
  IF dias IS NULL OR dias < 90 THEN
    dias := 90;
  END IF;
  IF OLD.hora_recepcion > now() - make_interval(days => dias) THEN
    RAISE EXCEPTION 'RETENCION_VIGENTE: la ubicación % aún no cumple % días y no se puede borrar', OLD.id, dias
      USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN OLD;
END $$;
CREATE TRIGGER emergencia_ubicacion_reglas_trg BEFORE UPDATE OR DELETE ON emergencia_ubicacion
  FOR EACH ROW EXECUTE FUNCTION emergencia_ubicacion_reglas();

REVOKE ALL ON FUNCTION emergencia_ubicacion_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION emergencia_ubicacion_reglas() TO cecom_app;
GRANT SELECT, INSERT, DELETE ON emergencia_ubicacion TO cecom_app;
GRANT USAGE ON SEQUENCE emergencia_ubicacion_id_seq TO cecom_app;
GRANT SELECT ON emergencia_ubicacion TO cecom_backup;
GRANT SELECT ON SEQUENCE emergencia_ubicacion_id_seq TO cecom_backup;

-- Lo que la app le muestra al agente: sus emergencias y ocurrencias recientes (D205).
CREATE INDEX novedad_agente_hora_ix ON novedad (agente_id, tipo, hora_recepcion DESC);

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('app.telefono_central', '', 'TEXTO', NULL, NULL,
   'Teléfono de la central para el botón «Llamar a la central» de la app (vacío: no se muestra)');
