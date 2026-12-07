-- SOLO PERFILES dev/test. Personas FICTICIAS para probar relevos en la PC (fase F1.3).
-- Se aplica después de R__sedes_demo.sql (Flyway ordena las repetibles por nombre).
--
-- El DNI ficticio dice dónde trabaja cada agente de prueba (no hay DNI reales que empiecen así):
--   titular: 7 · sede (2 dígitos) · turno (1 diurno, 2 nocturno) · puesto (2 dígitos) · 00
--   retén:   79 · zona (1 dígito) · turno (1 o 2) · 0000
-- La pantalla «Simulador» usa esta regla para crear los puestos del turno.
WITH nombres(n, i) AS (
  SELECT x, row_number() OVER () - 1 FROM unnest(ARRAY[
    'Ana','Luis','Rosa','Jorge','María','Carlos','Elena','Pedro','Julia','Miguel','Carmen','José',
    'Lucía','Raúl','Teresa','Víctor','Gloria','Hugo','Silvia','Óscar','Patricia','Andrés','Norma',
    'Félix','Diana','Iván','Nora','César','Liliana','Edwin']) AS x),
apellidos(a, i) AS (
  SELECT x, row_number() OVER () - 1 FROM unnest(ARRAY[
    'Quispe','Flores','Sánchez','Rojas','Huamán','García','Mamani','Díaz','Torres','Ramírez',
    'Vargas','Castillo','Chávez','Mendoza','Ríos','Salas','Vidal','Paredes','Cárdenas','Gutiérrez',
    'Espinoza','Ccori','Palomino','Ayala','Medina','Soto','Reyes','Aguilar','Campos','Velásquez']) AS x),
puestos AS (
  SELECT s.zona_id,
         '7' || lpad(substr(s.codigo, 2), 2, '0') || t.digito || lpad(p.n::text, 2, '0') || '00' AS dni,
         p.n <= t.con_arma AS con_arma
    FROM sede s
   CROSS JOIN LATERAL (VALUES ('1', s.dot_diurno_con_arma, s.dot_diurno_con_arma + s.dot_diurno_sin_arma),
                              ('2', s.dot_nocturno_con_arma, s.dot_nocturno_con_arma + s.dot_nocturno_sin_arma))
         AS t(digito, con_arma, total)
   CROSS JOIN LATERAL generate_series(1, t.total) AS p(n)
   WHERE s.codigo ~ '^S[0-9]{2}$'
  UNION ALL
  SELECT z.id, '79' || z.id || t.digito || '0000', false
    FROM zona z CROSS JOIN (VALUES ('1'), ('2')) AS t(digito)),
numerados AS (
  SELECT p.*, row_number() OVER (ORDER BY p.dni) AS k FROM puestos p)
-- El número de vuelta (k / 30) entra en los apellidos: así no hay dos agentes con el mismo nombre.
-- Si el agente ficticio ya existía (instalación anterior), solo se le corrige el nombre.
INSERT INTO agente (dni, nombres, apellidos, zona_id, con_arma)
SELECT q.dni,
       (SELECT n FROM nombres WHERE i = q.k % 30),
       (SELECT a FROM apellidos WHERE i = (q.k * 7 + q.k / 30) % 30) || ' '
         || (SELECT a FROM apellidos WHERE i = (q.k * 11 + 3 + (q.k / 30) * 13) % 30),
       q.zona_id, q.con_arma
  FROM numerados q
ON CONFLICT (dni) DO UPDATE SET nombres = EXCLUDED.nombres, apellidos = EXCLUDED.apellidos;

-- F1.5: cada titular ficticio queda con su sede y su turno habituales (los dice su DNI ficticio).
UPDATE agente ag
   SET sede_id = s.id,
       turno = CASE substr(ag.dni, 4, 1) WHEN '1' THEN 'DIURNO' ELSE 'NOCTURNO' END
  FROM sede s
 WHERE ag.dni ~ '^7[0-3][0-9][12][0-9]{2}00$' AND s.codigo = 'S' || substr(ag.dni, 2, 2)
   AND s.activa AND ag.sede_id IS NULL AND ag.tipo = 'TITULAR';

-- Los retenes ficticios no tienen sede fija: quedan como descanseros de su zona.
UPDATE agente SET tipo = 'DESCANSERO'
 WHERE dni ~ '^79[1-4][12]0000$' AND tipo = 'TITULAR' AND sede_id IS NULL;
