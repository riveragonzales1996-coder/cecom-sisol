-- =====================================================================
-- V12 · Fase F1.5 (tercera parte): la semana de los supervisores y los
-- servicios del día.
--   * Supervisores requeridos por turno (D57, D88): hoy 2 de día y 1 de
--     noche; se editan en la consola.
--   * Semana de los supervisores (D59): cada día, trabaja o descansa. Si no
--     hay nada anotado, vale su descanso habitual. Lo que se anota aquí es
--     solo el cambio respecto de lo habitual.
-- La edita quien tiene ASIGNACIONES_EDITAR (hoy, solo el ADMIN).
-- =====================================================================

INSERT INTO configuracion (clave, valor, tipo, minimo, maximo, descripcion) VALUES
  ('servicios.supervisores_dia',   '2', 'ENTERO', 0, 20, 'Supervisores que deben estar en servicio en el turno de día'),
  ('servicios.supervisores_noche', '1', 'ENTERO', 0, 20, 'Supervisores que deben estar en servicio en el turno de noche');

CREATE TABLE supervisor_dia (
    id              bigserial PRIMARY KEY,
    supervisor_id   bigint NOT NULL REFERENCES supervisor(id),
    fecha           date NOT NULL CHECK (fecha BETWEEN DATE '2020-01-01' AND DATE '2100-12-31'),
    trabaja         boolean NOT NULL,
    creado_por      bigint NOT NULL REFERENCES usuario(id),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    actualizado_por bigint REFERENCES usuario(id),
    actualizado_en  timestamptz,
    version         integer NOT NULL DEFAULT 0,
    CONSTRAINT supervisor_dia_unico UNIQUE (supervisor_id, fecha)
);
CREATE INDEX supervisor_dia_fecha_ix ON supervisor_dia (fecha);

CREATE FUNCTION supervisor_dia_reglas() RETURNS trigger
LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    IF NOT tiene_permiso(NEW.creado_por, 'ASIGNACIONES_EDITAR') THEN
      RAISE EXCEPTION 'PROGRAMACION_SIN_PERMISO: quien programa debe ser un usuario activo con permiso'
        USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM supervisor s WHERE s.id = NEW.supervisor_id AND s.activo) THEN
      RAISE EXCEPTION 'SUPERVISOR_DE_BAJA: no se programa a un supervisor que ya no está en la lista'
        USING ERRCODE = 'check_violation';
    END IF;
    NEW.creado_en := now();
    RETURN NEW;
  END IF;
  IF NEW.supervisor_id <> OLD.supervisor_id OR NEW.fecha <> OLD.fecha OR NEW.creado_por <> OLD.creado_por
     OR NEW.creado_en <> OLD.creado_en THEN
    RAISE EXCEPTION 'SUPERVISOR_DIA_INVALIDO: de un día solo cambia si trabaja o descansa'
      USING ERRCODE = 'check_violation';
  END IF;
  IF NOT tiene_permiso(NEW.actualizado_por, 'ASIGNACIONES_EDITAR') THEN
    RAISE EXCEPTION 'PROGRAMACION_SIN_PERMISO: quien programa debe ser un usuario activo con permiso'
      USING ERRCODE = 'check_violation';
  END IF;
  NEW.actualizado_en := now();
  RETURN NEW;
END $$;
CREATE TRIGGER supervisor_dia_reglas_trg BEFORE INSERT OR UPDATE ON supervisor_dia
  FOR EACH ROW EXECUTE FUNCTION supervisor_dia_reglas();
CREATE TRIGGER supervisor_dia_sin_borrar BEFORE DELETE ON supervisor_dia
  FOR EACH ROW EXECUTE FUNCTION prohibir_cambios();

GRANT SELECT, INSERT, UPDATE ON supervisor_dia TO cecom_app;
GRANT USAGE ON SEQUENCE supervisor_dia_id_seq TO cecom_app;
GRANT SELECT ON supervisor_dia TO cecom_backup;
GRANT SELECT ON SEQUENCE supervisor_dia_id_seq TO cecom_backup;
REVOKE ALL ON FUNCTION supervisor_dia_reglas() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION supervisor_dia_reglas() TO cecom_app;
