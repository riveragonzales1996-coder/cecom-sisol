-- V38 · Carnet de extranjería para los agentes (D252).
--
-- Pedido del usuario el 17/12: hay personal extranjero que no tiene DNI sino
-- carnet de extranjería. El agente guarda ahora qué documento tiene:
--   DNI: 8 números (como hasta hoy; es el valor de todos los que ya existen).
--   CE:  carnet de extranjería, de 9 a 12 números.
-- El número sigue en la columna «dni» y sigue siendo único entre todos los
-- agentes: con él y su código el agente activa la app.

ALTER TABLE agente DROP CONSTRAINT agente_dni_check;
ALTER TABLE agente ALTER COLUMN dni TYPE varchar(12);
ALTER TABLE agente
  ADD COLUMN documento text NOT NULL DEFAULT 'DNI' CHECK (documento IN ('DNI', 'CE'));
ALTER TABLE agente ADD CONSTRAINT agente_dni_check CHECK (
     (documento = 'DNI' AND dni ~ '^[0-9]{8}$')
  OR (documento = 'CE'  AND dni ~ '^[0-9]{9,12}$'));
