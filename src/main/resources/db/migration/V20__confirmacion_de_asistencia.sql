-- =====================================================================
-- V20 · Fase F1.7 (segunda parte): confirmación de asistencia (D62, D63,
--   D145 a D148).
--   * Dos horas antes de su turno (editable), el agente confirma desde
--     su celular si asistirá. Si avisa que NO irá, escribe el motivo y el
--     centro de control lo ve de inmediato.
--   * Si faltan 50 minutos (editable) y no respondió, el servidor guarda
--     una alerta «sin confirmar».
--   * Esto ocurre FUERA del turno: solo se guarda la respuesta, nunca la
--     ubicación (regla 8).
--   * Las alertas las atienden el supervisor (en su zona), el operador y
--     el administrador: permiso nuevo ASISTENCIA_ATENDER.
-- =====================================================================

CREATE TABLE confirmacion_asistencia (
    id              bigserial PRIMARY KEY,
    uuid            uuid NOT NULL UNIQUE,                    -- evita duplicar reintentos
    asignacion_id   bigint NOT NULL REFERENCES asignacion(id),
    agente_id       bigint NOT NULL REFERENCES agente(id),
    fecha_operativa date NOT NULL,
    turno           text NOT NULL CHECK (turno IN ('DIURNO','NOCTURNO')),
    asistira        boolean NOT NULL,
    motivo          text CHECK (motivo IS NULL OR length(btrim(motivo)) BETWEEN 5 AND 300),
    hora_celular    timestamptz NOT NULL,
    hora_recepcion  timestamptz NOT NULL DEFAULT now(),
    origen          text NOT NULL DEFAULT 'APP' CHECK (origen IN ('APP','SIMULADOR')),
    -- Quien avisa que no irá tiene que decir por qué.
    CONSTRAINT confirmacion_motivo_si_no_ira CHECK (asistira OR motivo IS NOT NULL)
);
CREATE INDEX confirmacion_asignacion_ix ON confirmacion_asistencia (asignacion_id, id DESC);
CREATE INDEX confirmacion_turno_ix ON confirmacion_asistencia (fecha_operativa, turno);

-- Solo agregar: una respuesta no se cambia ni se borra; si el agente cambia de opinión,
-- envía otra y vale la última.
CREATE TRIGGER confirmacion_sin_cambios BEFORE UPDATE OR DELETE ON confirmacion_asistencia
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

GRANT SELECT, INSERT ON confirmacion_asistencia TO cecom_app;
GRANT USAGE ON SEQUENCE confirmacion_asistencia_id_seq TO cecom_app;
GRANT SELECT ON confirmacion_asistencia TO cecom_backup;
GRANT SELECT ON SEQUENCE confirmacion_asistencia_id_seq TO cecom_backup;

-- Dos tipos nuevos de alerta, y la zona (un retén no tiene sede fija).
ALTER TABLE alerta DROP CONSTRAINT alerta_tipo_check;
ALTER TABLE alerta ADD CONSTRAINT alerta_tipo_check CHECK (tipo IN
  ('SEDE_SIN_RELEVO','FUERA_GEOCERCA','PULSO_OMITIDO','EMERGENCIA','SIN_CONFIRMAR','NO_ASISTIRA'));
ALTER TABLE alerta ADD COLUMN zona_id smallint REFERENCES zona(id);
ALTER TABLE alerta ADD COLUMN asignacion_id bigint REFERENCES asignacion(id);
ALTER TABLE alerta ADD COLUMN detalle text CHECK (detalle IS NULL OR length(detalle) <= 300);

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('asistencia.confirmar_antes_min', '120', 'ENTERO', 30, 720, 'Minutos antes del turno en que el agente puede confirmar su asistencia'),
  ('asistencia.alerta_antes_min',    '50',  'ENTERO', 10, 690, 'Minutos antes del turno en que salta la alerta si el agente no confirmó');

INSERT INTO permiso (id, codigo, descripcion) VALUES
  (37, 'ASISTENCIA_ATENDER', 'Atender las alertas de asistencia (no confirmó o avisó que no irá)');
INSERT INTO rol_permiso SELECT 1, id, 'TODO' FROM permiso WHERE codigo = 'ASISTENCIA_ATENDER';
INSERT INTO rol_permiso SELECT 2, id, 'TODO' FROM permiso WHERE codigo = 'ASISTENCIA_ATENDER';
INSERT INTO rol_permiso SELECT 3, id, 'ZONA' FROM permiso WHERE codigo = 'ASISTENCIA_ATENDER';
