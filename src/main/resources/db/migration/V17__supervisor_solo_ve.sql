-- =====================================================================
-- V17 · El supervisor mira todo y no edita (D134, pedido por el usuario).
--   * Ve todas las sedes (mapa con agentes, sedes y relevos, solicitudes,
--     tareo). Eso lo decide el servicio; aquí no cambia nada.
--   * Ya NO edita geocercas: se le quita ese permiso. Solo el administrador
--     mueve el pin o cambia el radio de una sede.
--   * Sigue AUTORIZANDO en su zona: dobles turnos, cambios de sede y
--     coberturas de puestos sin asignar (no cambia).
-- =====================================================================

DELETE FROM rol_permiso
 WHERE rol_id = (SELECT id FROM rol WHERE codigo = 'SUPERVISOR')
   AND permiso_id = (SELECT id FROM permiso WHERE codigo = 'GEOCERCA_EDITAR');
