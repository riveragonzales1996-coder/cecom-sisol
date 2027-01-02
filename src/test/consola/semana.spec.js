// @ts-check
'use strict';
/* Pruebas de la pantalla «Semana» de Programación (D278) con la consola real en Chromium (D282).
   El servidor es el simulador (pagina/simulador.js), con datos inventados: la semana del lunes
   01/03/2027 y «hoy» es el miércoles 03/03/2027 a las 10:00; el viernes 05/03 es feriado.
   Sede S01 (pide 1 de día y 1 de noche): Ana (día) y Bruno (noche). Sede S02 (pide 2 de día y 1 de
   noche): Carla, Darío (día) y Elena (noche). Descanseros: Gabriel (Norte) e Hilda (Sur).

   Casi todos los errores de D278 fueron carreras de la consola: tocar mientras carga, cambiar de
   sede o de semana a mitad de un guardado, perder la red, mantener Enter. Estas pruebas las repiten.
   La tabla no cuenta un toque en sus primeros 400 ms (semana.js): antes de tocarla, las pruebas
   esperan a que la pantalla esté quieta, como una persona («tocar»). */
const { test, expect } = require('@playwright/test');

const JUEVES = '2027-03-04';
const VIERNES = '2027-03-05';
const ANA = 1;
const BRUNO = 2;
const GABRIEL = 6;
const HILDA = 7;
const NO_SE_GUARDO = 'No se guardó nada: la pantalla estaba cambiando. Vuelve a hacerlo en la que aparece ahora.';
const SIN_CONEXION = 'Sin conexión con el servidor desde las';

// ---------------------------------------------------------------- ayudas
/* El día «i» (0 = lunes … 6 = domingo) de una persona en la tabla. */
function celda(page, agenteId, i) { return page.locator('#sem-c-' + agenteId + '-' + i); }
function menu(page) { return page.locator('#sem-menu'); }
/* Una opción del menú por su texto exacto («X · Descanso»; su «title» dice otra cosa). */
function opcion(page, texto) {
  return menu(page).locator('button').filter({ hasText: new RegExp('^' + texto.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '$') });
}
function hechoBajo(page, idEnLaFila) { return page.locator('tr:has(#' + idEnLaFila + ') + tr #sem-hecho'); }
function verSede(page) { return page.locator('select[aria-label="Ver"]'); }
function seccion(page, nombre) { return page.locator('#prog-menu').getByRole('button', { name: nombre, exact: true }); }

async function abrir(page) {
  await page.goto('/pruebas/semana.html');
  await page.waitForFunction(function () { return window.PRUEBA && window.PRUEBA.lista; });
  await expect(page.locator('#sem-rollo')).toBeVisible();
}
/* Espera a que la pantalla lleve 450 ms sin cambiar. */
async function quieta(page) { await page.waitForFunction(function () { return window.PRUEBA.quieta(450); }); }
async function tocar(page, lugar) { await quieta(page); await lugar.click(); }
async function pedidos(page, filtro) { return page.evaluate(function (f) { return SIMULADOR.pedidos(f); }, filtro); }
async function guardados(page) { return (await pedidos(page, 'POST /api/v1/programacion/')).length; }
async function tiene(page, agenteId, fecha) { return page.evaluate(function (x) { return SIMULADOR.tiene(x[0], x[1]); }, [agenteId, fecha]); }
/* Red lenta: la semana que se pide no llega hasta «soltar». */
async function retenerSemana(page) { await page.evaluate(function () { SIMULADOR.retener('GET /api/v1/programacion/semana'); }); }
async function esperarRetenidos(page, n) { await page.waitForFunction(function (k) { return SIMULADOR.retenidos() >= k; }, n); }
async function soltar(page) { await page.evaluate(function () { SIMULADOR.soltar(); }); }
/* Lo que cambia otro administrador desde otra computadora: esta pantalla no se entera. */
async function otroAdmin(page, agenteId, fecha, tipo) {
  await page.evaluate(async function (c) {
    const r = await fetch('/api/v1/programacion/dia', { method: 'POST', headers: { 'X-XSRF-TOKEN': 'ficha-de-prueba', 'Content-Type': 'application/json' }, body: JSON.stringify(c) });
    if (!r.ok) { throw new Error(await r.text()); }
  }, { agenteId: agenteId, fecha: fecha, tipo: tipo, sedeId: null, motivo: null });
}
async function sinRed(page, si) { await page.evaluate(function (x) { SIMULADOR.sinRed(x); }, si); }

/* Cada prueba revisa al final que no hubo errores en la página ni en el simulador, y que no salió
   ningún aviso del navegador (confirm) que la prueba no esperaba. */
let errores = [];
let dialogos = [];
let permitido = null;     // error que la prueba espera (sin red, «Failed to fetch»)
let aceptar = false;      // qué se contesta a un confirm
test.beforeEach(async function ({ page }) {
  errores = []; dialogos = []; permitido = null; aceptar = false;
  page.on('pageerror', function (e) { errores.push(e.message); });
  page.on('dialog', function (d) { dialogos.push(d.message()); return aceptar ? d.accept() : d.dismiss(); });
});
test.afterEach(async function ({ page }) {
  const enLaPagina = await page.evaluate(function () { return { errores: PRUEBA.errores, fallas: SIMULADOR.fallas() }; });
  const sinPermiso = function (m) { return !(permitido && permitido.test(m)); };
  expect(enLaPagina.fallas, 'errores del simulador').toEqual([]);
  expect(enLaPagina.errores.filter(sinPermiso), 'errores en la página').toEqual([]);
  expect(errores.filter(sinPermiso), 'errores en la página').toEqual([]);
  expect(dialogos, 'avisos del navegador que la prueba no esperaba').toEqual([]);
});

// ---------------------------------------------------------------- un toque
test('un toque guarda ese día y el resultado sale debajo de su fila', async function ({ page }) {
  await abrir(page);
  const pieDeDia = page.locator('#sem-rollo tfoot tr').nth(0).locator('td');
  await expect(pieDeDia.nth(4)).toHaveText('1 de 1');
  await tocar(page, celda(page, ANA, 3));
  await expect(page.locator('#sem-menu-cabeza')).toHaveText('ALFA INVENTADA, Ana · Jueves 04/03/2027 · Tiene ahora: Turno de día en S01 · SEDE NORTE DE PRUEBA.');
  await expect(page.locator('#sem-menu-cabeza')).toBeFocused();
  await expect(celda(page, ANA, 3)).toHaveAttribute('aria-expanded', 'true');
  await expect(opcion(page, '✓ D · Día')).toBeDisabled();
  await tocar(page, opcion(page, 'X · Descanso'));
  await expect(hechoBajo(page, 'sem-c-1-3')).toHaveText(/^ALFA INVENTADA, Ana · 04\/03\/2027: Descanso\. Su puesto queda libre ese día: puedes cubrirlo en «Descanseros»\./);
  await expect(menu(page)).toHaveCount(0);
  await expect(celda(page, ANA, 3)).toHaveText('X');
  await expect(celda(page, ANA, 3)).toBeFocused();
  await expect(pieDeDia.nth(4)).toHaveText('0 de 1');
  const p = await pedidos(page, 'POST');
  expect(p.map(function (x) { return x.ruta; })).toEqual(['/api/v1/programacion/dia']);
  expect(p[0].cuerpo).toEqual({ agenteId: ANA, fecha: JUEVES, tipo: 'DESCANSO', sedeId: null, motivo: null });
  expect(await tiene(page, ANA, JUEVES)).toBe('X');
});

test('si el servidor no lo acepta, el motivo sale debajo de la fila y no cambia nada', async function ({ page }) {
  await abrir(page);
  // Bruno (noche) quiere pasar al día del jueves, pero S01 ya tiene a Ana: el tope de la sede.
  await tocar(page, celda(page, BRUNO, 3));
  await tocar(page, opcion(page, 'D · Día'));
  const motivo = page.locator('tr:has(#sem-c-2-3) + tr #sem-menu [role="alert"]');
  await expect(motivo).toHaveText('S01 · SEDE NORTE DE PRUEBA pide 1 agente en el turno de día y ya lo tiene programado el 04/03/2027. Libera un puesto ese día o cambia el número en «Agentes por sede».');
  await expect(page.locator('#prog-aviso')).toBeHidden();   // arriba no se repite: empujaría la tabla (D288)
  await expect(menu(page)).toBeVisible();
  await expect(page.locator('#sem-guardando')).toHaveCount(0);
  await expect(page.locator('#sem-rollo')).not.toHaveClass(/guardando/);
  expect(await tiene(page, BRUNO, JUEVES)).toBe('N1');
  // Una falla sin detalle (500 sin mensaje): sale el texto de siempre, también debajo de la fila.
  await page.evaluate(function () { SIMULADOR.responder('POST /api/v1/programacion/dia', 500); });
  await tocar(page, opcion(page, 'X · Descanso'));
  await expect(motivo).toHaveText('No se pudo guardar ese día.');
  expect(await tiene(page, BRUNO, JUEVES)).toBe('N1');
  expect(await guardados(page)).toBe(2);
});

test('Escape y «Cerrar» devuelven el foco a donde estaba', async function ({ page }) {
  await abrir(page);
  // El menú de un día: Escape
  await tocar(page, celda(page, ANA, 3));
  await expect(page.locator('#sem-menu-cabeza')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(menu(page)).toHaveCount(0);
  await expect(celda(page, ANA, 3)).toBeFocused();
  await expect(celda(page, ANA, 3)).toHaveAttribute('aria-expanded', 'false');
  // El menú de un día: «Cerrar»
  await tocar(page, celda(page, ANA, 3));
  await tocar(page, menu(page).getByRole('button', { name: 'Cerrar', exact: true }));
  await expect(menu(page)).toHaveCount(0);
  await expect(celda(page, ANA, 3)).toBeFocused();
  // Lo que acaba de cambiar: «Cerrar»
  await tocar(page, celda(page, ANA, 3));
  await tocar(page, opcion(page, 'X · Descanso'));
  await expect(page.locator('#sem-hecho')).toBeVisible();
  await tocar(page, page.locator('#sem-hecho').getByRole('button', { name: 'Cerrar', exact: true }));
  await expect(page.locator('#sem-hecho')).toHaveCount(0);
  await expect(celda(page, ANA, 3)).toBeFocused();
  // «Editar su semana»: Escape y «Cancelar»
  await tocar(page, page.locator('#sem-semana-1'));
  await expect(page.locator('#sem-semana-primero')).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.locator('#sem-semana-caja')).toHaveCount(0);
  await expect(page.locator('#sem-semana-1')).toBeFocused();
  await tocar(page, page.locator('#sem-semana-1'));
  await tocar(page, page.locator('#sem-semana-caja').getByRole('button', { name: 'Cancelar', exact: true }));
  await expect(page.locator('#sem-semana-caja')).toHaveCount(0);
  await expect(page.locator('#sem-semana-1')).toBeFocused();
});

// ---------------------------------------------------------------- «Editar su semana»
test('«Editar su semana» guarda todos los días juntos o ninguno', async function ({ page }) {
  await abrir(page);
  await tocar(page, page.locator('#sem-semana-1'));
  const caja = page.locator('#sem-semana-caja');
  const jueves = page.getByLabel('ALFA INVENTADA, Ana, Jueves 04/03/2027', { exact: true });
  const viernes = page.getByLabel('ALFA INVENTADA, Ana, Viernes 05/03/2027', { exact: true });
  const guardar = caja.getByRole('button', { name: /^Guardar la semana/ });
  await expect(guardar).toBeDisabled();
  // El jueves se puede; el viernes de noche no (S01 ya tiene a Bruno): no se guarda ninguno.
  await jueves.selectOption('DESCANSO');
  await viernes.selectOption('NOCTURNO');
  await expect(guardar).toHaveText('Guardar la semana (2 días cambiados)');
  await tocar(page, guardar);
  await expect(caja.locator('[role="alert"]')).toHaveText('Viernes 05/03/2027: S01 · SEDE NORTE DE PRUEBA pide 1 agente en el turno de noche y ya lo tiene programado el 05/03/2027. Libera un puesto ese día o cambia el número en «Agentes por sede». No se guardó ningún día.');
  expect(await tiene(page, ANA, JUEVES)).toBe('D1');
  expect(await tiene(page, ANA, VIERNES)).toBe('D1');
  await expect(jueves).toHaveValue('DESCANSO');   // lo elegido sigue ahí
  await expect(celda(page, ANA, 3)).toHaveText('D');
  // Sin el viernes, sí: se guarda el jueves y el resultado sale debajo de su fila.
  await viernes.selectOption('DIURNO');
  await expect(guardar).toHaveText('Guardar la semana (1 día cambiado)');
  await tocar(page, guardar);
  const hecho = hechoBajo(page, 'sem-semana-1');
  await expect(hecho.locator('strong')).toHaveText('ALFA INVENTADA, Ana: se cambió 1 día.');
  await expect(hecho.locator('li')).toHaveText(['04/03/2027: Descanso. Su puesto queda libre ese día: puedes cubrirlo en «Descanseros».']);
  await expect(caja).toHaveCount(0);
  await expect(page.locator('#sem-semana-1')).toBeFocused();
  expect(await tiene(page, ANA, JUEVES)).toBe('X');
  expect(await tiene(page, ANA, VIERNES)).toBe('D1');
  const p = await pedidos(page, 'POST');
  expect(p).toHaveLength(2);
  const huella = expect.any(String);   // lo que tenía ese día en la pantalla (D287)
  expect(p[0].cuerpo).toEqual({ agenteId: ANA, dias: [{ fecha: JUEVES, tipo: 'DESCANSO', sedeId: null, motivo: null, huella: huella }, { fecha: VIERNES, tipo: 'NOCTURNO', sedeId: 1, motivo: null, huella: huella }] });
  expect(p[1].cuerpo).toEqual({ agenteId: ANA, dias: [{ fecha: JUEVES, tipo: 'DESCANSO', sedeId: null, motivo: null, huella: huella }] });
});

// ---------------------------------------------------------------- doble clic y teclado
test('doble clic: el día queda abierto y se guarda una sola vez', async function ({ page }) {
  await abrir(page);
  await quieta(page);
  await celda(page, ANA, 3).dblclick();
  await expect(menu(page)).toBeVisible();
  await expect(celda(page, ANA, 3)).toHaveAttribute('aria-expanded', 'true');
  // La respuesta se retiene: el segundo clic llega mientras se guarda.
  await page.evaluate(function () { SIMULADOR.retener('POST /api/v1/programacion/dia'); });
  await quieta(page);
  await opcion(page, 'X · Descanso').dblclick();
  await expect(page.locator('#sem-guardando')).toHaveText('Guardando…');
  await expect(page.locator('#sem-rollo')).toHaveClass(/guardando/);
  await expect(menu(page).locator('[role="alert"]')).toBeHidden();
  await soltar(page);
  await expect(hechoBajo(page, 'sem-c-1-3')).toBeVisible();
  expect(await guardados(page)).toBe(1);
  expect(await tiene(page, ANA, JUEVES)).toBe('X');
  // «Editar su semana» con doble clic también queda abierta.
  await quieta(page);
  await page.locator('#sem-semana-2').dblclick();
  await expect(page.locator('#sem-semana-caja')).toBeVisible();
  await expect(page.locator('#sem-semana-2')).toHaveAttribute('aria-expanded', 'true');
});

test('teclado: Enter abre el menú, un segundo Enter no guarda, Espacio guarda y Escape cierra', async function ({ page }) {
  await abrir(page);
  await quieta(page);
  await celda(page, ANA, 3).focus();
  await page.keyboard.press('Enter');
  await expect(menu(page)).toBeVisible();
  await expect(page.locator('#sem-menu-cabeza')).toBeFocused();
  await quieta(page);
  await page.keyboard.press('Enter');
  await quieta(page);
  await expect(menu(page)).toBeVisible();
  expect(await guardados(page)).toBe(0);
  await page.keyboard.press('Escape');
  await expect(menu(page)).toHaveCount(0);
  await expect(celda(page, ANA, 3)).toBeFocused();
  await quieta(page);
  await page.keyboard.press('Enter');
  await expect(menu(page)).toBeVisible();
  await opcion(page, 'X · Descanso').focus();
  await quieta(page);
  await page.keyboard.press('Space');
  await expect(hechoBajo(page, 'sem-c-1-3')).toBeVisible();
  await expect(celda(page, ANA, 3)).toBeFocused();
  expect(await guardados(page)).toBe(1);
  expect(await tiene(page, ANA, JUEVES)).toBe('X');
});

test('Enter mantenido no se repite', async function ({ page }) {
  await abrir(page);
  await quieta(page);
  await celda(page, ANA, 4).focus();
  await page.keyboard.press('Enter');
  await expect(menu(page)).toBeVisible();
  await opcion(page, 'X · Descanso').focus();
  await quieta(page);
  await page.keyboard.down('Enter');   // guarda con la primera pulsación; la tecla sigue abajo
  await expect(hechoBajo(page, 'sem-c-1-4')).toBeVisible();
  await expect(celda(page, ANA, 4)).toBeFocused();
  await quieta(page);
  for (let k = 0; k < 3; k++) { await page.keyboard.down('Enter'); }   // la repetición de la tecla
  await page.keyboard.up('Enter');
  await quieta(page);
  await expect(menu(page)).toHaveCount(0);
  await expect(hechoBajo(page, 'sem-c-1-4')).toBeVisible();
  expect(await guardados(page)).toBe(1);
  expect(await tiene(page, ANA, VIERNES)).toBe('X');
});

// ---------------------------------------------------------------- red lenta
test.describe('red lenta: mientras llega la pantalla nueva, la vieja no hace nada', function () {
  test('otra sede', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await expect(menu(page)).toBeVisible();
    await quieta(page);
    await retenerSemana(page);
    await verSede(page).selectOption('2');
    await esperarRetenidos(page, 1);
    // Sigue a la vista la tabla de S01 con el menú de Ana: su opción no guarda y lo dice arriba.
    await opcion(page, 'X · Descanso').click();
    await expect(page.locator('#prog-aviso')).toHaveText(NO_SE_GUARDO);
    // Un día de la tabla vieja tampoco abre su menú.
    await celda(page, BRUNO, 3).click();
    await page.waitForTimeout(100);
    expect(await page.evaluate(function () { return SIMULADOR.retenidos(); })).toBe(1);   // no se pide otra vez (D288)
    await expect(page.locator('#sem-menu-cabeza')).toContainText('ALFA INVENTADA, Ana');
    await expect(celda(page, BRUNO, 3)).toHaveAttribute('aria-expanded', 'false');
    await soltar(page);
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
    await expect(page.locator('#sem-rollo')).not.toContainText('ALFA INVENTADA, Ana');
    await expect(menu(page)).toHaveCount(0);
    expect(await guardados(page)).toBe(0);
    expect(await tiene(page, ANA, JUEVES)).toBe('D1');
  });

  test('otra semana', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await retenerSemana(page);
    await page.getByRole('button', { name: 'Semana siguiente ▶', exact: true }).click();
    await esperarRetenidos(page, 1);
    await opcion(page, 'X · Descanso').click();
    await expect(page.locator('#prog-aviso')).toHaveText(NO_SE_GUARDO);
    await soltar(page);
    await expect(page.locator('strong.semana-titulo')).toHaveText('Semana del 08/03 al 14/03/2027');
    await expect(menu(page)).toHaveCount(0);
    expect(await guardados(page)).toBe(0);
    expect(await tiene(page, ANA, JUEVES)).toBe('D1');
  });

  test('otra sección', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await retenerSemana(page);
    await seccion(page, 'Descanseros').click();
    await esperarRetenidos(page, 1);
    await opcion(page, 'X · Descanso').click();
    await expect(page.locator('#prog-aviso')).toHaveText(NO_SE_GUARDO);
    await soltar(page);
    await expect(page.getByRole('heading', { name: 'La semana de cada descansero' })).toBeVisible();
    await expect(menu(page)).toHaveCount(0);
    expect(await guardados(page)).toBe(0);
    expect(await tiene(page, ANA, JUEVES)).toBe('D1');
  });

  test('«Editar su semana» con un día sin guardar: se pregunta, y la tabla vieja no guarda', async function ({ page }) {
    await abrir(page);
    await tocar(page, page.locator('#sem-semana-1'));
    await page.getByLabel('ALFA INVENTADA, Ana, Jueves 04/03/2027', { exact: true }).selectOption('DESCANSO');
    await quieta(page);
    await retenerSemana(page);
    aceptar = true;
    await verSede(page).selectOption('2');
    expect(dialogos.splice(0)).toEqual(['Hay 1 día cambiado sin guardar en la semana de ALFA INVENTADA, Ana. ¿Salir sin guardarlo?']);
    await esperarRetenidos(page, 1);
    await page.locator('#sem-semana-caja').getByRole('button', { name: 'Guardar la semana (1 día cambiado)', exact: true }).click();
    await expect(page.locator('#prog-aviso')).toHaveText(NO_SE_GUARDO);
    await soltar(page);
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
    await expect(page.locator('#sem-semana-caja')).toHaveCount(0);
    expect(await guardados(page)).toBe(0);
    expect(await tiene(page, ANA, JUEVES)).toBe('D1');
  });
});

// ---------------------------------------------------------------- sin red
test.describe('sin red', function () {
  test('al cambiar de sede sale la franja; con la red de vuelta, tocar la tabla vieja trae la nueva', async function ({ page }) {
    permitido = /Failed to fetch/;   // sin red, el navegador avisa que no pudo pedir la semana
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await sinRed(page, true);
    await verSede(page).selectOption('2');
    await expect(page.locator('#aviso-conexion')).toContainText(SIN_CONEXION);
    await expect(page.locator('#sem-rollo')).toContainText('ALFA INVENTADA, Ana');   // la vieja sigue a la vista
    await sinRed(page, false);
    await celda(page, BRUNO, 3).click();
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
    await expect(page.locator('#aviso-conexion')).toBeHidden();
    await expect(menu(page)).toHaveCount(0);
    expect(await guardados(page)).toBe(0);
  });

  test('tocar una opción sin red no guarda y sale la franja; con la red de vuelta, sí', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await sinRed(page, true);
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(page.locator('#aviso-conexion')).toContainText(SIN_CONEXION);
    await expect(page.locator('#sem-rollo')).not.toHaveClass(/guardando/);
    await expect(page.locator('#sem-guardando')).toHaveCount(0);
    await expect(menu(page)).toBeVisible();
    expect(await tiene(page, ANA, JUEVES)).toBe('D1');
    await sinRed(page, false);
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(hechoBajo(page, 'sem-c-1-3')).toContainText('04/03/2027: Descanso.');
    await expect(page.locator('#aviso-conexion')).toBeHidden();
    expect(await tiene(page, ANA, JUEVES)).toBe('X');
  });
});

// ---------------------------------------------------------------- descanseros
test('en «Descanseros», la lista de puestos libres está al día', async function ({ page }) {
  await abrir(page);
  // En «Semana», Ana descansa el jueves: su puesto queda libre.
  await tocar(page, celda(page, ANA, 3));
  await tocar(page, opcion(page, 'X · Descanso'));
  await expect(page.locator('#sem-hecho')).toBeVisible();
  await seccion(page, 'Descanseros').click();
  await page.getByRole('button', { name: 'Jue 04/03', exact: true }).click();
  const resumen = page.locator('strong.semana-titulo', { hasText: 'Jueves 04/03/2027' });
  await expect(resumen).toHaveText('Jueves 04/03/2027: 1 sin cubrir · 0 cubiertos · 2 descanseros disponibles');
  const cubre = page.getByLabel('Descansero que cubre S01 · SEDE NORTE DE PRUEBA de Día', { exact: true });
  await expect(cubre.locator('option')).toHaveText(['Elegir descansero…', 'GOLF INVENTADO, Gabriel (zona Norte)', 'HOTEL INVENTADA, Hilda (zona Sur)']);
  // Abajo, en la semana de los descanseros, Hilda descansa ese jueves (un toque): ya no está disponible.
  await tocar(page, celda(page, HILDA, 3));
  await tocar(page, opcion(page, 'X · Descanso'));
  await expect(hechoBajo(page, 'sem-c-7-3')).toContainText('HOTEL INVENTADA, Hilda · 04/03/2027: Descanso.');
  await expect(resumen).toHaveText('Jueves 04/03/2027: 1 sin cubrir · 0 cubiertos · 1 descanseros disponibles');
  await expect(cubre.locator('option')).toHaveText(['Elegir descansero…', 'GOLF INVENTADO, Gabriel (zona Norte)']);
  // Gabriel cubre el puesto: la lista, los números y su semana se ponen al día.
  await cubre.selectOption(String(GABRIEL));
  await expect(page.locator('#prog-aviso')).toHaveText('GOLF INVENTADO, Gabriel · 04/03/2027: Turno de día en S01 · SEDE NORTE DE PRUEBA. Cubre a ALFA INVENTADA, Ana.');
  await expect(resumen).toHaveText('Jueves 04/03/2027: 0 sin cubrir · 1 cubiertos · 0 descanseros disponibles');
  await expect(cubre).toHaveCount(0);
  await expect(celda(page, GABRIEL, 3)).toHaveText('D · S01');
  expect(await tiene(page, GABRIEL, JUEVES)).toBe('D1>1');
  // Abrir y cerrar un menú abajo no deja la lista atrasada.
  await tocar(page, celda(page, HILDA, 4));
  await expect(menu(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(menu(page)).toHaveCount(0);
  await expect(resumen).toHaveText('Jueves 04/03/2027: 0 sin cubrir · 1 cubiertos · 0 descanseros disponibles');
});

// ---------------------------------------------------------------- las cinco fallas de la séptima revisión (D287)
test.describe('las cinco fallas de la séptima revisión (D287)', function () {
  const CARLA = 3;
  const DOMINGO = '2027-03-07';
  const caja = function (page) { return page.locator('#sem-semana-caja'); };
  const guardarSemana = function (page) { return caja(page).getByRole('button', { name: /^Guardar la semana/ }); };
  const lista = function (page, etiqueta) { return page.getByLabel(etiqueta, { exact: true }); };
  /* ¿Se ve entero en la ventana? Con menos de 1 píxel de margen: la pantalla se desplaza en píxeles
     enteros y, según el tipo de letra de cada máquina, el borde puede quedar una fracción afuera. */
  async function seVe(lugar) {
    return lugar.evaluate(function (e) { const b = e.getBoundingClientRect(); return b.height > 0 && b.top > -1 && b.bottom < window.innerHeight + 1; });
  }

  test('«Guardar la semana» no borra lo que puso otra persona: avisa, conserva lo demás y deja repetirlo', async function ({ page }) {
    await abrir(page);
    await tocar(page, page.locator('#sem-semana-1'));
    const jueves = lista(page, 'ALFA INVENTADA, Ana, Jueves 04/03/2027');
    const viernes = lista(page, 'ALFA INVENTADA, Ana, Viernes 05/03/2027');
    await jueves.selectOption('VACACIONES');
    await viernes.selectOption('DESCANSO');
    await otroAdmin(page, ANA, JUEVES, 'DESCANSO_MEDICO');
    await tocar(page, guardarSemana(page));
    await expect(caja(page).locator('[role="alert"]')).toHaveText('No se guardó ningún día. Mientras lo editabas cambió el jueves 04/03/2027 (ahora tiene: Descanso médico). Lo que habías elegido ahí se quitó para no borrar lo nuevo: si todavía hace falta, elígelo otra vez.');
    expect(await tiene(page, ANA, JUEVES)).toBe('M');
    expect(await tiene(page, ANA, VIERNES)).toBe('D1');
    // La tabla ya muestra lo nuevo; el viernes sigue elegido y el jueves, no.
    await expect(celda(page, ANA, 3)).toHaveText('M');
    await expect(jueves).toHaveValue('DESCANSO_MEDICO');
    await expect(viernes).toHaveValue('DESCANSO');
    await expect(guardarSemana(page)).toHaveText('Guardar la semana (1 día cambiado)');
    await expect(guardarSemana(page)).toBeFocused();
    await expect(page.locator('#sem-rollo')).not.toHaveClass(/guardando/);
    // Si se elige otra vez, sabiendo lo que hay, sí se guarda.
    await jueves.selectOption('VACACIONES');
    await tocar(page, guardarSemana(page));
    await expect(hechoBajo(page, 'sem-semana-1').locator('strong')).toHaveText('ALFA INVENTADA, Ana: se cambiaron 2 días.');
    expect(await tiene(page, ANA, JUEVES)).toBe('V');
    expect(await tiene(page, ANA, VIERNES)).toBe('X');
  });

  test('si la tabla se vuelve a dibujar con el cambio de otra persona, se avisa antes de guardar', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await tocar(page, page.locator('#sem-semana-7'));
    await lista(page, 'HOTEL INVENTADA, Hilda, Jueves 04/03/2027').selectOption('VACACIONES');
    await lista(page, 'HOTEL INVENTADA, Hilda, Domingo 07/03/2027').selectOption('DESCANSO');
    await otroAdmin(page, HILDA, JUEVES, 'PERMISO');
    await quieta(page);
    await page.getByRole('button', { name: 'Vie 05/03 ★', exact: true }).click();
    await expect(caja(page).locator('[role="alert"]')).toHaveText('Mientras lo editabas cambió el jueves 04/03/2027 (ahora tiene: Permiso). Lo que habías elegido ahí se quitó para no borrar lo nuevo: si todavía hace falta, elígelo otra vez.');
    await tocar(page, guardarSemana(page));
    await expect(page.locator('#sem-hecho')).toBeVisible();
    expect(await tiene(page, HILDA, JUEVES)).toBe('P');
    expect(await tiene(page, HILDA, DOMINGO)).toBe('X');
  });

  test('la sede de un descansero no cambia sola al asignarle un puesto en otra', async function ({ page }) {
    await abrir(page);
    await otroAdmin(page, CARLA, JUEVES, 'DESCANSO');   // deja libre un puesto de día en S02
    await seccion(page, 'Descanseros').click();
    await page.getByRole('button', { name: 'Jue 04/03', exact: true }).click();
    await tocar(page, page.locator('#sem-semana-7'));
    await lista(page, 'HOTEL INVENTADA, Hilda, Domingo 07/03/2027').selectOption('NOCTURNO');
    const sede = caja(page).locator('select');
    const antes = await sede.inputValue();
    expect(antes).toBe('1');
    await quieta(page);
    await page.getByLabel(/^Descansero que cubre S02/).first().selectOption(String(HILDA));
    await expect(page.locator('#prog-aviso')).toHaveClass(/aviso-bien/);
    expect(await tiene(page, HILDA, JUEVES)).toBe('D2>3');
    await expect(sede).toHaveValue(antes);
    await expect(lista(page, 'HOTEL INVENTADA, Hilda, Domingo 07/03/2027')).toHaveValue('NOCTURNO');
    await tocar(page, guardarSemana(page));
    await expect.poll(async function () { return (await pedidos(page, 'POST /api/v1/programacion/semana/persona')).length; }).toBe(1);
    const p = await pedidos(page, 'POST /api/v1/programacion/semana/persona');
    expect(p[0].cuerpo.dias.map(function (d) { return [d.fecha, d.tipo, d.sedeId]; })).toEqual([[DOMINGO, 'NOCTURNO', 1]]);
  });

  for (const falla of [['de la semana', 'GET /api/v1/programacion/semana'], ['del día', 'GET /api/v1/programacion/descanseros']]) {
    test('si falla la carga ' + falla[0] + ', lo elegido en «Editar su semana» no se pierde', async function ({ page }) {
      await abrir(page);
      await seccion(page, 'Descanseros').click();
      await tocar(page, page.locator('#sem-semana-7'));
      const domingo = lista(page, 'HOTEL INVENTADA, Hilda, Domingo 07/03/2027');
      await domingo.selectOption('DESCANSO');
      await quieta(page);
      await page.evaluate(function (f) { SIMULADOR.responder(f, 503); }, falla[1]);
      await page.getByRole('button', { name: 'Jue 04/03', exact: true }).click();
      await expect(page.locator('#prog-aviso')).toHaveText(/Lo que elegiste en «Editar su semana» no se perdió: pulsa «Descanseros», arriba, para volver a intentar\.$/);
      await expect(caja(page)).toHaveCount(0);
      // Irse a otra sección sí lo perdería: se pregunta, y si se dice que no, sigue ahí.
      await seccion(page, 'Semana').click();
      expect(dialogos.splice(0)).toHaveLength(1);
      // Reintentar: no pregunta y vuelve con lo elegido.
      await seccion(page, 'Descanseros').click();
      await expect(caja(page)).toBeVisible();
      await expect(domingo).toHaveValue('DESCANSO');
      await tocar(page, guardarSemana(page));
      await expect(page.locator('#sem-hecho')).toBeVisible();
      expect(await tiene(page, HILDA, DOMINGO)).toBe('X');
    });
  }

  test('doble clic en un formulario: se guarda una vez y no dice «no se guardó»', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await tocar(page, menu(page).getByRole('button', { name: 'Otra sede u otras opciones…', exact: true }));
    const formulario = page.locator('#sem-form');
    await formulario.locator('select').first().selectOption('DESCANSO');
    await page.evaluate(function () { SIMULADOR.retener('POST'); });
    await quieta(page);
    await formulario.locator('button[type="submit"]').dblclick();
    await esperarRetenidos(page, 1);
    await expect(formulario.locator('[role="alert"]')).toBeHidden();
    await expect(page.locator('#prog-aviso')).toBeHidden();
    await soltar(page);
    await expect(page.locator('#prog-aviso')).toHaveClass(/aviso-bien/);
    expect(await guardados(page)).toBe(1);
    expect(await tiene(page, ANA, JUEVES)).toBe('X');
  });

  for (const guardado of ['lento', 'rápido']) {
    test('doble clic en un día de un supervisor, con el guardado ' + guardado + ': cambia una vez y no se deshace', async function ({ page }) {
      await abrir(page);
      // El simulador no tiene supervisores: la tabla se dibuja sola, con un servidor mínimo.
      await page.evaluate(function (lenta) {
        const dias = ['01', '02', '03', '04', '05', '06', '07'].map(function (d) { return { fecha: '2027-03-' + d, feriado: null, pasado: false }; });
        const S = window.SUPERVISORES = { enviados: [], avisos: [], trabaja: true, seguir: null };
        const zona = document.getElementById('prog-cuerpo');
        const ctx = {
          yo: function () { return { permisos: ['ASIGNACIONES_EDITAR'] }; },
          pedir: async function (metodo, ruta, cuerpo) {
            if (metodo === 'POST') {
              S.enviados.push(cuerpo.trabaja);
              if (lenta) { await new Promise(function (seguir) { S.seguir = seguir; }); }
              S.trabaja = cuerpo.trabaja;
              return { bien: true, estado: 200, datos: { mensaje: 'Hecho.' } };
            }
            return { bien: true, estado: 200, datos: { lunes: '2027-03-01', domingo: '2027-03-07', hoy: '2027-03-03', dias: dias, requeridosDia: 1, requeridosNoche: 0, puedoCambiarRequeridos: false,
              enServicioDia: [1, 1, 1, 1, 1, 1, 1], enServicioNoche: [0, 0, 0, 0, 0, 0, 0],
              filas: [{ id: 1, nombre: 'SUPERVISOR INVENTADO', turno: 'DIURNO', zonas: ['NORTE'], dias: dias.map(function (d, i) { return { trabaja: i === 3 ? S.trabaja : true, cambiado: false, editable: true }; }) }] } };
          }
        };
        async function pintar() { const c = document.createElement('div'); await SEMANA.pintarSupervisores(c); zona.replaceChildren(c); }
        SEMANA.iniciar(ctx, function (texto) { if (texto) { S.avisos.push(texto); } }, pintar);
        return pintar();
      }, guardado === 'lento');
      const dia = page.getByRole('button', { name: /^SUPERVISOR INVENTADO, Jueves: / });
      await expect(dia).toHaveText('Trabaja');
      await dia.dblclick({ delay: 30 });
      if (guardado === 'lento') { await page.evaluate(function () { SUPERVISORES.seguir(); }); }
      await expect(dia).toHaveText('Descansa');
      await quieta(page);
      expect(await page.evaluate(function () { return { enviados: SUPERVISORES.enviados, avisos: SUPERVISORES.avisos }; })).toEqual({ enviados: [false], avisos: ['Hecho.'] });
    });
  }

  test('lo que se tocó durante un guardado y no se guardó se sigue avisando al terminar', async function ({ page }) {
    await abrir(page);
    for (const quien of [ANA, CARLA]) { await otroAdmin(page, quien, JUEVES, 'DESCANSO'); }
    await seccion(page, 'Descanseros').click();
    await page.getByRole('button', { name: 'Jue 04/03', exact: true }).click();
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('POST'); });
    await page.getByLabel(/^Descansero que cubre S01/).first().selectOption(String(GABRIEL));
    await esperarRetenidos(page, 1);
    await page.getByLabel(/^Descansero que cubre S02/).first().selectOption(String(HILDA));
    await expect(page.locator('#prog-aviso')).toHaveText(/^Espera: todavía se está guardando lo anterior\./);
    await soltar(page);
    await expect(page.locator('#prog-aviso')).toHaveText(/^Lo último que tocaste no se guardó, porque se estaba guardando lo anterior: hazlo de nuevo\. Lo anterior sí se guardó: GOLF INVENTADO, Gabriel/);
    await expect(page.locator('#prog-aviso')).toHaveClass(/aviso-error/);
    expect(await tiene(page, GABRIEL, JUEVES)).toBe('D1>1');
    expect(await tiene(page, HILDA, JUEVES)).toBe('');
    // Y si lo primero tampoco se pudo guardar, el aviso dice las dos cosas.
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.responder('POST', 500); SIMULADOR.retener('POST'); });
    await page.getByLabel(/^Descansero que cubre S02/).first().selectOption(String(HILDA));
    await esperarRetenidos(page, 1);
    await page.getByRole('button', { name: 'Repartir a los disponibles automáticamente', exact: true }).click();
    await soltar(page);
    await expect(page.locator('#prog-aviso')).toHaveText('No se pudo asignar. Lo otro que tocaste mientras tanto tampoco se guardó.');
    expect(await tiene(page, HILDA, JUEVES)).toBe('');
  });

  for (const ventana of [[1366, 650], [1366, 800], [1920, 950], [390, 750]]) {
    test('el «Guardando…» y el motivo del rechazo se ven en una ventana de ' + ventana.join(' x '), async function ({ page }) {
      await page.setViewportSize({ width: ventana[0], height: ventana[1] });
      await abrir(page);
      await tocar(page, page.locator('#sem-semana-2'));
      await lista(page, 'BRAVO INVENTADO, Bruno, Jueves 04/03/2027').selectOption('DIURNO');
      await page.evaluate(function () { SIMULADOR.retener('POST'); });
      await tocar(page, guardarSemana(page));
      await expect.poll(function () { return seVe(page.locator('#sem-guardando')); }).toBe(true);
      await soltar(page);
      const motivo = caja(page).locator('[role="alert"]');
      await expect(motivo).toHaveText(/pide 1 agente en el turno de día .* No se guardó ningún día\.$/);
      await expect.poll(function () { return seVe(motivo); }).toBe(true);
      expect(await tiene(page, BRUNO, JUEVES)).toBe('N1');
    });
  }
});

// ---------------------------------------------------------------- las siete fallas menores de la séptima revisión (D288)
test.describe('las siete fallas menores de la séptima revisión (D288)', function () {
  const caja = function (page) { return page.locator('#sem-semana-caja'); };
  const jueves = function (page) { return page.getByLabel('ALFA INVENTADA, Ana, Jueves 04/03/2027', { exact: true }); };
  const PREGUNTA = 'Hay 1 día cambiado sin guardar en la semana de ALFA INVENTADA, Ana. ¿Salir sin guardarlo?';
  async function elegirJueves(page) {
    await tocar(page, page.locator('#sem-semana-1'));
    await jueves(page).selectOption('DESCANSO');
  }
  async function semanaSiguiente(page, veces) {
    for (let n = 0; n < veces; n++) {
      const titulo = page.locator('.semana-titulo').first();
      const antes = await titulo.textContent();
      await page.getByRole('button', { name: 'Semana siguiente ▶', exact: true }).click();
      await expect(titulo).not.toHaveText(antes);
      await expect(titulo).toHaveText(/^Semana del /);
    }
  }

  test('recargar con días sin guardar: pregunta el navegador; sin cambios, no', async function ({ page }) {
    const recargar = function () { return page.evaluate(function () { window.setTimeout(function () { location.reload(); }, 0); }); };
    await abrir(page);
    await elegirJueves(page);
    await recargar();
    await expect.poll(function () { return dialogos.length; }).toBe(1);
    dialogos = [];
    await expect(jueves(page)).toHaveValue('DESCANSO');   // se contestó que no: sigue ahí
    await tocar(page, caja(page).getByRole('button', { name: 'Cancelar', exact: true }));
    await page.evaluate(function () { window.ANTES_DE_RECARGAR = true; });
    await recargar();
    await page.waitForFunction(function () { return !window.ANTES_DE_RECARGAR && window.PRUEBA && window.PRUEBA.lista; });
  });

  test('«Salir» con días sin guardar: se pregunta, y si se dice que no, la sesión sigue', async function ({ page }) {
    // La consola entera (index.html y consola.js), con el simulador delante.
    await page.route('**/index.html', async function (ruta) {
      const r = await ruta.fetch();
      const antes = '<script src="/js/comun.js"></script>';
      const html = await r.text();
      expect(html).toContain(antes);
      await ruta.fulfill({ response: r, body: html.replace(antes, '<script src="/pruebas/simulador.js"></script><script>window.PRUEBA = { errores: [] };'
        + "SIMULADOR.responder('GET /api/v1/sesion/yo', 200, { usuario: 'admin.prueba', nombre: 'Administrador de prueba', rol: 'ADMIN', zonas: [], permisos: ['ASIGNACIONES_EDITAR', 'PROGRAMACION_VER'] });</script>" + antes) });
    });
    await page.goto('/index.html');
    await page.locator('#menu').getByRole('button', { name: 'Programación', exact: true }).click();
    await expect(page.locator('#sem-rollo')).toBeVisible();
    await page.waitForTimeout(500);
    await page.locator('#sem-semana-1').click();
    await jueves(page).selectOption('DESCANSO');
    const salidas = async function () { return (await pedidos(page, 'POST /api/v1/sesion/salir')).length; };
    await page.locator('#salir').click();
    expect(dialogos.splice(0)).toEqual([PREGUNTA]);
    expect(await salidas()).toBe(0);
    await expect(jueves(page)).toHaveValue('DESCANSO');
    // Se acepta, pero el servidor no pudo cerrar la sesión: lo elegido sigue ahí y se vuelve a preguntar.
    aceptar = true;
    await page.evaluate(function () { SIMULADOR.responder('POST /api/v1/sesion/salir', 500); });
    await page.locator('#salir').click();
    await expect(page.locator('#aviso-general')).toHaveText(/^No se pudo cerrar la sesión/);
    expect(dialogos.splice(0)).toEqual([PREGUNTA]);
    await expect(jueves(page)).toHaveValue('DESCANSO');
    // Se cierra: una sola pregunta (el navegador no pregunta otra vez) y se va al ingreso.
    await page.route('**/ingreso.html', function (ruta) { return ruta.fulfill({ contentType: 'text/html', body: '<p id="ingreso">Ingreso</p><script>window.PRUEBA = { errores: [] }; window.SIMULADOR = { fallas: function () { return []; } };</script>' }); });
    await page.evaluate(function () { SIMULADOR.responder('POST /api/v1/sesion/salir', 200, {}); });
    await page.locator('#salir').click();
    await expect(page.locator('#ingreso')).toBeVisible();
    expect(dialogos.splice(0)).toEqual([PREGUNTA]);
  });

  test('con la carga en camino, tocar la tabla vieja no la empieza otra vez, y se ve «Cargando…»', async function ({ page }) {
    await abrir(page);
    await quieta(page);
    const cargas = async function () { return (await pedidos(page, 'GET /api/v1/programacion/semana')).length; };
    const antes = await cargas();
    await retenerSemana(page);
    const siguiente = page.getByRole('button', { name: 'Semana siguiente ▶', exact: true });
    const lugar = await siguiente.boundingBox();
    await verSede(page).selectOption('2');
    await esperarRetenidos(page, 1);
    await expect(page.locator('#sem-titulo')).toHaveText('Cargando…');
    await expect(page.locator('#sem-rollo')).toHaveClass(/cargando/);
    expect(await siguiente.boundingBox()).toEqual(lugar);   // el botón no se corre
    for (let n = 0; n < 3; n++) { await celda(page, BRUNO, 3).click(); await page.waitForTimeout(60); }
    await page.locator('#sem-semana-2').click();
    expect(await cargas()).toBe(antes + 1);
    await page.evaluate(function () { SIMULADOR.soltar(1); });   // solo la primera: si se pidió otra, no alcanza
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
    await expect(page.locator('#sem-rollo')).not.toHaveClass(/cargando/);
    await expect(page.locator('#sem-titulo')).toHaveText('Semana del 01/03 al 07/03/2027');
    await soltar(page);
  });

  test('sin red, «Cargando…» se quita y la tabla vieja se puede volver a tocar', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await quieta(page);
    await retenerSemana(page);
    await verSede(page).selectOption('2');
    await expect(page.locator('#sem-titulo')).toHaveText('Cargando…');
    await sinRed(page, true);
    await soltar(page);
    await expect(page.locator('#aviso-conexion')).toContainText(SIN_CONEXION);
    await expect(page.locator('#sem-titulo')).toHaveText('Semana del 01/03 al 07/03/2027');
    await expect(page.locator('#sem-rollo')).not.toHaveClass(/cargando/);
    await sinRed(page, false);
    await tocar(page, celda(page, BRUNO, 3));
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
  });

  test('la tabla no se mueve de su lugar al guardar, al fallar ni al tocar otro día', async function ({ page }) {
    await abrir(page);
    const alto = function () { return page.locator('#sem-rollo').evaluate(function (e) { return Math.round(e.getBoundingClientRect().top + window.scrollY); }); };
    const y = await alto();
    await tocar(page, celda(page, ANA, 3));
    expect(await alto()).toBe(y);
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(hechoBajo(page, 'sem-c-1-3')).toBeVisible();
    await expect(page.locator('#prog-aviso')).toBeHidden();
    expect(await alto()).toBe(y);
    await tocar(page, celda(page, BRUNO, 4));
    expect(await alto()).toBe(y);
    await tocar(page, opcion(page, 'D · Día'));
    await expect(menu(page).locator('[role="alert"]')).toHaveText(/pide 1 agente en el turno de día/);
    await expect(page.locator('#prog-aviso')).toBeHidden();
    expect(await alto()).toBe(y);
    await tocar(page, page.locator('#sem-semana-1'));
    await page.getByLabel('ALFA INVENTADA, Ana, Viernes 05/03/2027', { exact: true }).selectOption('DESCANSO');
    await tocar(page, page.locator('#sem-semana-guardar'));
    await expect(page.locator('#sem-hecho')).toBeVisible();
    expect(await alto()).toBe(y);
  });

  test('lo que el día ya tiene no lleva el naranja del foco del teclado', async function ({ page }) {
    const NARANJA = 'rgb(245, 158, 11)';
    await abrir(page);
    await quieta(page);
    await celda(page, ANA, 6).focus();
    await page.keyboard.press('Enter');
    await expect(page.locator('#sem-menu-cabeza')).toBeFocused();
    await page.keyboard.press('Tab');
    const foco = menu(page).locator('button:focus');
    await expect(foco).toHaveText('D · Día');
    expect(await foco.evaluate(function (e) { return getComputedStyle(e).outlineColor; })).toBe(NARANJA);
    const tiene = opcion(page, '✓ X · Descanso');
    const marca = await tiene.evaluate(function (e) { const c = getComputedStyle(e); return c.boxShadow + ' ' + c.outline; });
    expect(marca).toContain('rgb(15, 27, 45)');
    expect(marca).not.toContain(NARANJA);
  });

  for (const tactil of [false, true]) {
    test.describe(tactil ? 'pantalla táctil grande' : 'PC', function () {
      test.use({ hasTouch: tactil, isMobile: tactil, viewport: { width: 1366, height: 900 } });
      test('los siete días de «Editar su semana» entran sin cortarse', async function ({ page }) {
        await abrir(page);
        await semanaSiguiente(page, 1);
        await tocar(page, page.locator('#sem-semana-1'));
        await expect(page.locator('select.select-dia')).toHaveCount(7);
        expect(await page.locator('#sem-rollo').evaluate(function (e) { return e.scrollWidth - e.clientWidth; })).toBeLessThanOrEqual(0);
      });
    });
  }

  test.describe('celular', function () {
    test.use({ hasTouch: true, isMobile: true, viewport: { width: 360, height: 740 } });
    test('la lista de sedes de un descansero no se sale de su caja y su letra es de 16 px', async function ({ page }) {
      await page.route('**/simulador.js', async function (ruta) {
        const r = await ruta.fetch();
        await ruta.fulfill({ response: r, body: (await r.text()).replace('SEDE NORTE DE PRUEBA', 'SEDE DE PRUEBA - ALMACEN CENTRAL INVENTADO') });
      });
      await abrir(page);
      await seccion(page, 'Descanseros').click();
      await tocar(page, page.locator('#sem-semana-7'));
      const m = await caja(page).evaluate(function (c) {
        const s = c.querySelector('select');
        return { sobra: s.getBoundingClientRect().right - c.getBoundingClientRect().right, etiqueta: s.closest('label').getBoundingClientRect().right - c.getBoundingClientRect().right, letra: getComputedStyle(s).fontSize };
      });
      expect(m.sobra).toBeLessThanOrEqual(0.5);
      expect(m.etiqueta).toBeLessThanOrEqual(0.5);
      expect(m.letra).toBe('16px');
    });
  });

  test('los días que pasan del límite no se ofrecen, y se dice hasta cuándo se programa', async function ({ page }) {
    // «Hoy» es el miércoles 03/03/2027: 62 días después es el martes 04/05/2027.
    await abrir(page);
    const limite = page.locator('#prog-cuerpo').getByText('Hoy puedes cambiar días hasta el martes 04/05/2027. Los siguientes se ven, pero todavía no se pueden cambiar uno por uno.', { exact: true });
    await expect(limite).toHaveCount(0);
    await semanaSiguiente(page, 9);
    await expect(page.locator('.semana-titulo').first()).toHaveText('Semana del 03/05 al 09/05/2027');
    await expect(limite).toBeVisible();
    const armar = page.getByRole('button', { name: 'Programar la semana automáticamente…', exact: true });
    await expect(armar).toBeVisible();   // su lunes entra en el plazo
    await expect(celda(page, ANA, 1)).toBeVisible();
    await expect(celda(page, ANA, 2)).toHaveCount(0);   // se ve, pero no es un botón
    await tocar(page, page.locator('#sem-semana-1'));
    await expect(page.locator('select.select-dia')).toHaveCount(2);
    await page.locator('select.select-dia').nth(0).selectOption('DESCANSO');
    await page.locator('select.select-dia').nth(1).selectOption('VACACIONES');
    await tocar(page, page.locator('#sem-semana-guardar'));
    await expect(page.locator('#sem-hecho')).toBeVisible();
    expect(await tiene(page, ANA, '2027-05-03')).toBe('X');
    expect(await tiene(page, ANA, '2027-05-04')).toBe('V');
    // «Descanseros»: el martes se puede; el miércoles, no, y dice por qué.
    await seccion(page, 'Descanseros').click();
    await expect(limite).toBeVisible();
    const repartir = page.getByRole('button', { name: 'Repartir a los disponibles automáticamente', exact: true });
    await page.getByRole('button', { name: 'Mar 04/05', exact: true }).click();
    await expect(page.locator('strong.semana-titulo').nth(1)).toHaveText(/^Martes 04\/05\/2027/);
    await expect(page.getByLabel(/^Descansero que cubre S01/).first()).toBeVisible();
    await expect(repartir).toBeVisible();
    await page.evaluate(function () {
      SIMULADOR.responder('GET /api/v1/programacion/descanseros?fecha=2027-05-05', 200, { fecha: '2027-05-05', feriado: null, libres: 1, cubiertos: 0, sinProgramar: 0,
        puestos: [{ sedeId: 1, sede: 'S01 · SEDE NORTE DE PRUEBA', zona: 'NORTE', turno: 'DIURNO', titularId: null, titular: null, ausencia: 'Plaza sin titular', cubreId: null, cubre: null, editable: false, puedeQuitar: false }],
        disponibles: [{ id: 6, nombre: 'GOLF INVENTADO, Gabriel', zona: 'NORTE' }] });
    });
    await page.getByRole('button', { name: 'Mié 05/05', exact: true }).click();
    await expect(page.locator('#prog-cuerpo').getByText('Todavía no se puede programar.', { exact: true }).first()).toBeVisible();
    await expect(page.getByLabel(/^Descansero que cubre/)).toHaveCount(0);
    await expect(repartir).toHaveCount(0);
    // Más adelante todavía: nada se puede cambiar y se sigue diciendo hasta cuándo.
    await seccion(page, 'Semana').click();
    await semanaSiguiente(page, 1);
    await expect(page.locator('#prog-cuerpo').getByText('Hoy puedes cambiar días hasta el martes 04/05/2027. Esta semana se ve, pero todavía no se puede programar.', { exact: true })).toBeVisible();
    await expect(page.locator('#sem-semana-1')).toHaveCount(0);
    await expect(armar).toHaveCount(0);
  });

  test('la semana de los supervisores también dice hasta cuándo se puede cambiar', async function ({ page }) {
    await abrir(page);
    // El simulador no tiene supervisores: la tabla se dibuja sola, con una respuesta fija.
    await page.evaluate(function () {
      const dias = ['03', '04', '05', '06', '07', '08', '09'].map(function (d) { return { fecha: '2027-05-' + d, feriado: null, pasado: false }; });
      const ctx = {
        yo: function () { return { permisos: ['ASIGNACIONES_EDITAR'] }; },
        pedir: async function () {
          return { bien: true, estado: 200, datos: { lunes: '2027-05-03', domingo: '2027-05-09', hoy: '2027-03-03', ultimoDia: '2027-05-04', dias: dias, requeridosDia: 1, requeridosNoche: 0, puedoCambiarRequeridos: false,
            enServicioDia: [1, 1, 1, 1, 1, 1, 1], enServicioNoche: [0, 0, 0, 0, 0, 0, 0],
            filas: [{ id: 1, nombre: 'SUPERVISOR INVENTADO', turno: 'DIURNO', zonas: ['NORTE'], dias: dias.map(function (d, i) { return { trabaja: true, cambiado: false, editable: i < 2 }; }) }] } };
        }
      };
      const c = document.createElement('div');
      SEMANA.iniciar(ctx, function () {}, function () {});
      return SEMANA.pintarSupervisores(c).then(function () { document.getElementById('prog-cuerpo').replaceChildren(c); });
    });
    await expect(page.getByText('Hoy puedes cambiar días hasta el martes 04/05/2027. Los siguientes se ven, pero todavía no se pueden cambiar uno por uno.', { exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: /^SUPERVISOR INVENTADO, / })).toHaveCount(2);
  });
});

// ---------------------------------------------------------------- lo que encontró la revisión a fondo (D289)
test.describe('lo que encontró la revisión a fondo de «Semana» y «Descanseros» (D289)', function () {
  const caja = function (page) { return page.locator('#sem-semana-caja'); };
  const guardar = function (page) { return page.locator('#sem-semana-guardar'); };
  const lista = function (page, etiqueta) { return page.getByLabel(etiqueta, { exact: true }); };
  const aviso = function (page) { return page.locator('#prog-aviso'); };
  const diaDe = function (page, texto) { return page.getByRole('button', { name: texto, exact: true }); };
  const tituloDia = function (page) { return page.locator('strong.semana-titulo').nth(1); };
  /* El pedido llega y el servidor lo hace, pero la respuesta se pierde en el camino. */
  async function perderRespuesta(page, filtro) {
    await page.evaluate(function (f) {
      const antes = window.fetch;
      window.fetch = async function (ruta, o) {
        const r = await antes(ruta, o);
        if (((o && o.method || 'GET') + ' ' + ruta).indexOf(f) !== 0) { return r; }
        window.fetch = antes;
        throw new TypeError('Failed to fetch');
      };
    }, filtro);
  }

  test('repetir «Guardar la semana» cuando se perdió la respuesta: dice que ya está así, no que otro lo cambió', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, page.locator('#sem-semana-1'));
    await lista(page, 'ALFA INVENTADA, Ana, Jueves 04/03/2027').selectOption('DESCANSO');
    await lista(page, 'ALFA INVENTADA, Ana, Viernes 05/03/2027').selectOption('VACACIONES');
    await perderRespuesta(page, 'POST /api/v1/programacion/semana/persona');
    await tocar(page, guardar(page));
    await expect(caja(page).locator('[role="alert"]')).toHaveText(/^Se cortó la conexión: no se sabe si se guardó\./);
    expect(await tiene(page, ANA, JUEVES)).toBe('X');
    await tocar(page, guardar(page));
    await expect(caja(page).locator('[role="alert"]')).toHaveText('Esos días ya están así.');
    await expect(lista(page, 'ALFA INVENTADA, Ana, Jueves 04/03/2027')).toHaveValue('DESCANSO');
    await expect(guardar(page)).toHaveText('Guardar la semana');   // no queda nada por guardar
    await expect(guardar(page)).toBeDisabled();
  });

  test('si la respuesta de la carga llega cortada, se avisa y se puede reintentar', async function ({ page }) {
    await abrir(page);
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.responder('GET /api/v1/programacion/semana', 200); });   // 200 sin datos
    await verSede(page).selectOption('2');
    await expect(aviso(page)).toHaveText('No se pudo cargar la semana.');
    await seccion(page, 'Semana').click();
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
  });

  for (const tam of [[1366, 650], [1366, 768], [1536, 730], [360, 740]]) {
    test.describe('ventana de ' + tam.join('x'), function () {
      test.use({ viewport: { width: tam[0], height: tam[1] } });
      test('tras un rechazo, el mismo punto sigue siendo la misma opción', async function ({ page }) {
        await abrir(page);
        await quieta(page);
        // La fila de Bruno queda abajo del todo: el menú se abre pegado al borde de la ventana.
        await page.evaluate(function () { const r = document.getElementById('sem-c-2-3').getBoundingClientRect(); window.scrollBy(0, r.bottom - window.innerHeight + 8); });
        await celda(page, BRUNO, 3).click();
        await expect(menu(page)).toBeVisible();
        await quieta(page);
        await page.waitForTimeout(500);   // el deslizamiento suave
        const punto = await opcion(page, 'D · Día').boundingBox();
        await opcion(page, 'D · Día').click();
        await expect(menu(page).locator('[role="alert"]')).toHaveText(/pide 1 agente en el turno de día/);
        await expect(menu(page).locator('[role="alert"]')).toBeInViewport();
        await page.waitForTimeout(500);
        const despues = await opcion(page, 'D · Día').boundingBox();
        expect(Math.abs(despues.y - punto.y)).toBeLessThan(1);
        expect(await tiene(page, BRUNO, JUEVES)).toBe('N1');
      });
    });
  }

  test('si se rechaza mientras la pantalla se vuelve a dibujar, el motivo sale arriba', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, BRUNO, 3));
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('POST /api/v1/programacion/dia'); });
    await opcion(page, 'D · Día').click();
    await esperarRetenidos(page, 1);
    await retenerSemana(page);
    await page.getByRole('button', { name: 'Vacaciones, descanso médico o permiso…', exact: true }).click();
    await esperarRetenidos(page, 2);
    await page.evaluate(function () { SIMULADOR.soltar(1); });
    await expect(aviso(page)).toHaveText(/pide 1 agente en el turno de día/);
    await soltar(page);
    await expect(page.locator('#sem-form')).toBeVisible();
    await expect(aviso(page)).toHaveText(/pide 1 agente en el turno de día/);
  });

  test('«Descanseros» con otro día cargando: se guarda en el día que se ve, no en el que está llegando', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await quieta(page);
    await diaDe(page, 'Vie 05/03 ★').click();
    await expect(tituloDia(page)).toHaveText(/^Viernes 05\/03\/2027/);
    await quieta(page);
    await otroAdmin(page, ANA, VIERNES, 'DESCANSO');
    await diaDe(page, 'Vie 05/03 ★').click();
    const puesto = lista(page, 'Descansero que cubre S01 · SEDE NORTE DE PRUEBA de Día');
    await expect(puesto).toBeVisible();
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('GET /api/v1/programacion'); });
    await diaDe(page, 'Jue 04/03').click();
    await esperarRetenidos(page, 1);
    await expect(tituloDia(page)).toHaveText(/^Viernes 05\/03\/2027/);
    await puesto.selectOption(String(GABRIEL));
    await expect.poll(async function () { return tiene(page, GABRIEL, VIERNES); }).toBe('D1>1');
    expect(await tiene(page, GABRIEL, JUEVES)).toBe('');
    await soltar(page);
    await expect(tituloDia(page)).toHaveText(/^Jueves 04\/03\/2027/);
    // «Repartir» con otra semana en camino no reparte nada; con otro día en camino, reparte el que se ve.
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('GET /api/v1/programacion'); });
    const repartir = page.getByRole('button', { name: 'Repartir a los disponibles automáticamente', exact: true });
    await page.evaluate(function () { SIMULADOR.responder('POST /api/v1/programacion/descanseros/repartir', 200, { mensaje: 'Repartidos.' }); });
    await diaDe(page, 'Sáb 06/03').click();
    await repartir.click();
    await soltar(page);
    await expect(tituloDia(page)).toHaveText(/^Sábado 06\/03\/2027/);
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('GET /api/v1/programacion'); });
    await page.getByRole('button', { name: 'Semana siguiente ▶', exact: true }).click();
    await repartir.click();
    await expect(aviso(page)).toHaveText(NO_SE_GUARDO);
    await soltar(page);
    expect((await pedidos(page, 'POST /api/v1/programacion/descanseros/repartir')).map(function (p) { return p.cuerpo; })).toEqual([{ fecha: JUEVES }]);
  });

  test('doble clic en «Quitar»: quita uno solo', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await quieta(page);
    // Dos plazas sin titular cubiertas: al quitar la primera, la segunda sube a su lugar.
    await page.evaluate(function () {
      const fila = function (id, nombre) { return { sedeId: 1, sede: 'S01 · SEDE NORTE DE PRUEBA', zona: 'NORTE', turno: 'DIURNO', titularId: null, titular: null, ausencia: 'Plaza sin titular', cubreId: id, cubre: nombre, editable: true, puedeQuitar: true }; };
      const dia = function (puestos) { SIMULADOR.responder('GET /api/v1/programacion/descanseros', 200, { fecha: '2027-03-04', feriado: null, libres: 0, cubiertos: puestos.length, sinProgramar: 0, puestos: puestos, disponibles: [] }); };
      dia([fila(6, 'GOLF INVENTADO, Gabriel'), fila(7, 'HOTEL INVENTADA, Hilda')]);
      dia([fila(7, 'HOTEL INVENTADA, Hilda')]);
      for (let n = 0; n < 2; n++) { SIMULADOR.responder('POST /api/v1/programacion/dia', 200, { mensaje: 'Sin programar.' }); }
    });
    await diaDe(page, 'Jue 04/03').click();
    const quitar = page.getByRole('button', { name: 'Quitar', exact: true });
    await expect(quitar).toHaveCount(2);
    await quieta(page);
    // Los dos clics de un doble clic, con la respuesta del servidor en medio.
    const b = await quitar.first().boundingBox();
    await page.mouse.click(b.x + 10, b.y + 10);
    await expect(quitar).toHaveCount(1);
    expect(Math.abs((await quitar.first().boundingBox()).y - b.y)).toBeLessThan(60);
    const c = await quitar.first().boundingBox();
    await page.mouse.move(c.x + 10, c.y + 10);
    await page.mouse.down({ clickCount: 2 });   // solo el segundo clic
    await page.mouse.up({ clickCount: 2 });
    await quieta(page);
    expect((await pedidos(page, 'POST /api/v1/programacion/dia')).map(function (p) { return p.cuerpo.agenteId; })).toEqual([GABRIEL]);
  });

  test('se guardó y la carga falla: se dicen las dos cosas', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await page.evaluate(function () { SIMULADOR.responder('GET /api/v1/programacion/semana', 500); });
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(aviso(page)).toHaveText(/^Se guardó: ALFA INVENTADA, Ana · 04\/03\/2027: Descanso\..* No se pudo cargar la semana\.$/);
    await expect(aviso(page)).toHaveClass(/aviso-error/);
  });

  test('se guardó y la red se corta al volver a cargar: se dice, y no queda el menú de antes', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await retenerSemana(page);
    await opcion(page, 'X · Descanso').click();
    await esperarRetenidos(page, 1);
    await sinRed(page, true);
    await soltar(page);
    await expect(aviso(page)).toHaveText(/^Se guardó: ALFA INVENTADA, Ana · 04\/03\/2027: Descanso\..*Pero no se pudo volver a cargar la pantalla: lo que ves es de antes\.$/);
    await expect(menu(page)).toHaveCount(0);
    await sinRed(page, false);
    await tocar(page, celda(page, ANA, 3));   // se vuelve a pedir la semana y el menú dice lo que tiene de verdad
    await expect(page.locator('#sem-menu-cabeza')).toContainText('Tiene ahora: Descanso.');
  });

  test('la red se corta al guardar: junto al botón se dice que no se sabe, no el motivo de antes', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, celda(page, BRUNO, 3));
    const motivo = menu(page).locator('[role="alert"]');
    await tocar(page, opcion(page, 'D · Día'));
    await expect(motivo).toHaveText(/pide 1 agente en el turno de día/);
    await sinRed(page, true);
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(motivo).toHaveText('Se cortó la conexión: no se sabe si se guardó. Cuando vuelva, hazlo de nuevo: si ya estaba guardado, te lo dice.');
    expect(await tiene(page, BRUNO, JUEVES)).toBe('N1');
  });

  test('un día elegido que ya no se puede cambiar se quita avisando', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await tocar(page, page.locator('#sem-semana-7'));
    await lista(page, 'HOTEL INVENTADA, Hilda, Miércoles 03/03/2027').selectOption('PERMISO');
    await lista(page, 'HOTEL INVENTADA, Hilda, Sábado 06/03/2027').selectOption('VACACIONES');
    await otroAdmin(page, HILDA, '2027-03-03', 'RETEN_DIURNO');   // ese turno ya empezó: no se cambia
    await diaDe(page, 'Jue 04/03').click();
    await expect(caja(page).locator('[role="alert"]')).toHaveText(/^Lo que elegiste para este día ya no se puede poner y se quitó: miércoles 03\/03\/2027 \(tiene: Retén de día\)\.$/);
    await expect(guardar(page)).toHaveText('Guardar la semana (1 día cambiado)');
    await expect(lista(page, 'HOTEL INVENTADA, Hilda, Sábado 06/03/2027')).toHaveValue('VACACIONES');
  });

  test('el formulario completo conserva lo elegido al mirar otro día en «Descanseros»', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await tocar(page, celda(page, HILDA, 5));
    await tocar(page, menu(page).getByRole('button', { name: 'Otra sede u otras opciones…', exact: true }));
    await lista(page, 'Ese día tendrá').selectOption('NOCTURNO');
    await lista(page, 'Sede donde trabaja ese día').selectOption('2');
    await diaDe(page, 'Jue 04/03').click();
    await expect(tituloDia(page)).toHaveText(/^Jueves 04\/03\/2027/);
    await expect(lista(page, 'Ese día tendrá')).toHaveValue('NOCTURNO');
    await expect(lista(page, 'Sede donde trabaja ese día')).toHaveValue('2');
  });

  test('un formulario que se está llenando no se cierra al terminar otro guardado', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('POST /api/v1/programacion/dia'); });
    await opcion(page, 'X · Descanso').click();
    await esperarRetenidos(page, 1);
    await page.getByRole('button', { name: 'Vacaciones, descanso médico o permiso…', exact: true }).click();
    await lista(page, 'Persona que se ausenta').selectOption('2');
    await soltar(page);
    await expect(aviso(page)).toHaveText(/^ALFA INVENTADA, Ana · 04\/03\/2027: Descanso\./);
    await expect(lista(page, 'Persona que se ausenta')).toHaveValue('2');
    expect(await tiene(page, ANA, JUEVES)).toBe('X');
  });

  test('«Semana actual» y enseguida «Semana siguiente ▶», sin esperar la carga: va a la siguiente de la que se ve', async function ({ page }) {
    await abrir(page);
    await quieta(page);
    await retenerSemana(page);
    await page.getByRole('button', { name: 'Semana actual', exact: true }).click();
    await page.getByRole('button', { name: 'Semana siguiente ▶', exact: true }).click();
    await soltar(page);
    await expect(page.locator('#sem-titulo')).toHaveText('Semana del 08/03 al 14/03/2027');
  });

  test('un rechazo que llega mientras se mira otra pantalla se avisa al volver, una sola vez', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, BRUNO, 3));
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('POST /api/v1/programacion/dia'); });
    await opcion(page, 'D · Día').click();
    await esperarRetenidos(page, 1);
    const ver = function (si) { return page.evaluate(function (x) { document.getElementById('vista-programacion').hidden = !x; return x ? PROGRAMACION.mostrar('programacion') : null; }, si); };
    await ver(false);
    await soltar(page);
    await expect.poll(async function () { return (await pedidos(page, 'POST /api/v1/programacion/dia'))[0].resultado; }).toBe(409);
    await ver(true);
    await expect(aviso(page)).toHaveText(/pide 1 agente en el turno de día/);
    await ver(false);
    await ver(true);
    await expect(aviso(page)).toBeHidden();
  });

  test('recargar con un guardado en camino: el navegador pregunta', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('POST /api/v1/programacion/dia'); });
    await opcion(page, 'X · Descanso').click();
    await esperarRetenidos(page, 1);
    await page.evaluate(function () { window.setTimeout(function () { location.reload(); }, 0); });
    await expect.poll(function () { return dialogos.splice(0).length; }).toBe(1);
    await soltar(page);
    await expect(page.locator('#sem-hecho')).toBeVisible();
  });

  test('el resultado que sale debajo de la fila también se dice al lector de pantalla', async function ({ page }) {
    await abrir(page);
    const estado = page.locator('#prog-estado');
    await expect(estado).toHaveAttribute('role', 'status');
    await tocar(page, celda(page, ANA, 3));
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(estado).toHaveText(/^ALFA INVENTADA, Ana · 04\/03\/2027: Descanso\./);
  });

  test.describe('pantalla táctil grande', function () {
    test.use({ hasTouch: true, isMobile: true, viewport: { width: 1180, height: 820 } });
    test('en las listas de los días se distingue «Descanso» de «Descanso médico»', async function ({ page }) {
      await abrir(page);
      await page.getByRole('button', { name: 'Semana siguiente ▶', exact: true }).click();
      await expect(page.locator('#sem-titulo')).toHaveText('Semana del 08/03 al 14/03/2027');
      await tocar(page, page.locator('#sem-semana-1'));
      // Sin medir letras, que cambian de una máquina a otra: el relleno de los lados no se come el texto
      // (con el de siempre se leía «Descanso» en las dos) y los siete días siguen entrando.
      const m = await page.locator('select.select-dia').first().evaluate(function (s) { const e = getComputedStyle(s); return { relleno: parseFloat(e.paddingLeft) + parseFloat(e.paddingRight), letra: e.fontSize }; });
      expect(m.relleno).toBeLessThanOrEqual(8);
      expect(m.letra).toBe('16px');
      expect(await page.locator('#sem-rollo').evaluate(function (e) { return e.scrollWidth - e.clientWidth; })).toBeLessThanOrEqual(0);
    });
  });

  // ---- avisos que se perdían o sobraban al combinar dos problemas
  const verPantalla = function (page, si) { return page.evaluate(function (x) { document.getElementById('vista-programacion').hidden = !x; return x ? PROGRAMACION.mostrar('programacion') : null; }, si); };

  test('se corta la conexión con otra sede en camino: el aviso queda arriba', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await page.evaluate(function () {
      const antes = window.fetch;
      window.fetch = function (ruta, o) { return o && o.method === 'POST' ? new Promise(function (bien, mal) { window.CORTAR = function () { mal(new TypeError('Failed to fetch')); }; }) : antes(ruta, o); };
    });
    await opcion(page, 'X · Descanso').click();
    await page.waitForFunction(function () { return !!window.CORTAR; });
    await retenerSemana(page);
    await verSede(page).selectOption('2');
    await esperarRetenidos(page, 1);
    await page.evaluate(function () { window.CORTAR(); });
    await expect(aviso(page)).toHaveText(/^Se cortó la conexión: no se sabe si se guardó\./);
    await soltar(page);
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
    await expect(aviso(page)).toHaveText(/^Se cortó la conexión: no se sabe si se guardó\./);
  });

  test('se perdió la respuesta de un toque: al repetir lo dice, y al cerrar el menú se ve lo que hay', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await perderRespuesta(page, 'POST /api/v1/programacion/dia');
    await opcion(page, 'X · Descanso').click();
    await expect(menu(page).locator('[role="alert"]')).toHaveText(/no se sabe si se guardó/);
    await tocar(page, opcion(page, 'X · Descanso'));
    await expect(menu(page).locator('[role="alert"]')).toHaveText('Ese día ya está programado así.');
    await menu(page).getByRole('button', { name: 'Cerrar', exact: true }).click();
    await expect(celda(page, ANA, 3)).toHaveText('X');
  });

  test('«lo que ves es de antes» se va al elegir otra sede que sí carga', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await tocar(page, celda(page, ANA, 3));
    await quieta(page);
    await retenerSemana(page);
    await opcion(page, 'X · Descanso').click();
    await esperarRetenidos(page, 1);
    await sinRed(page, true);
    await soltar(page);
    await expect(aviso(page)).toHaveText(/lo que ves es de antes\.$/);
    await sinRed(page, false);
    await verSede(page).selectOption('2');
    await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
    await expect(aviso(page)).toBeHidden();
  });

  test('un rechazo pendiente no se pierde si al volver falla la carga: se dicen los dos', async function ({ page }) {
    await abrir(page);
    await tocar(page, celda(page, BRUNO, 3));
    await quieta(page);
    await page.evaluate(function () { SIMULADOR.retener('POST /api/v1/programacion/dia'); });
    await opcion(page, 'D · Día').click();
    await esperarRetenidos(page, 1);
    await verPantalla(page, false);
    await soltar(page);
    await expect.poll(async function () { return (await pedidos(page, 'POST /api/v1/programacion/dia'))[0].resultado; }).toBe(409);
    await page.evaluate(function () { SIMULADOR.responder('GET /api/v1/programacion/semana', 503); });
    await verPantalla(page, true);
    await expect(aviso(page)).toHaveText(/pide 1 agente en el turno de día.* No se pudo cargar la semana\.$/);
  });

  test('«Descanseros»: si se corta la conexión, las listas vuelven a «Elegir…» y se dice que lo segundo no se guardó', async function ({ page }) {
    permitido = /Failed to fetch/;
    await abrir(page);
    await otroAdmin(page, ANA, JUEVES, 'DESCANSO');
    await otroAdmin(page, BRUNO, JUEVES, 'DESCANSO');
    await seccion(page, 'Descanseros').click();
    await quieta(page);
    await diaDe(page, 'Jue 04/03').click();
    await expect(tituloDia(page)).toHaveText(/^Jueves 04\/03\/2027/);
    await quieta(page);
    const puestos = page.getByLabel(/^Descansero que cubre S01/);
    await expect(puestos).toHaveCount(2);
    await page.evaluate(function () { SIMULADOR.retener('POST'); });
    await puestos.nth(0).selectOption(String(GABRIEL));
    await esperarRetenidos(page, 1);
    await puestos.nth(1).selectOption(String(HILDA));
    await expect(aviso(page)).toHaveText(/^Espera: .* Esto no se guardó/);
    await sinRed(page, true);
    await soltar(page);
    await expect(aviso(page)).toHaveText(/^Se cortó la conexión: .* Lo otro que tocaste mientras tanto no se guardó\.$/);
    await expect(puestos.nth(0)).toHaveValue('');
    await expect(puestos.nth(1)).toHaveValue('');
    // Con la red de vuelta se puede elegir otra vez a la misma persona.
    await sinRed(page, false);
    await puestos.nth(0).selectOption(String(GABRIEL));
    await expect.poll(async function () { return tiene(page, GABRIEL, JUEVES); }).toMatch(/1>/);
  });

  test('en «Supervisores», un guardado bueno sale en verde aunque antes «Semana» no cargara', async function ({ page }) {
    await abrir(page);
    // El simulador no tiene supervisores: la tabla se dibuja sola, con un servidor mínimo.
    await page.evaluate(async function () {
      const dias = ['01', '02', '03', '04', '05', '06', '07'].map(function (d) { return { fecha: '2027-03-' + d, feriado: null, pasado: false }; });
      const avisos = window.AVISOS = [];
      const zona = document.getElementById('prog-cuerpo');
      const ctx = {
        yo: function () { return { permisos: ['ASIGNACIONES_EDITAR'] }; },
        pedir: async function (metodo, ruta) {
          if (metodo === 'POST') { return { bien: true, estado: 200, datos: { mensaje: 'Hecho.' } }; }
          if (ruta.indexOf('/supervisores') < 0) { return { bien: false, estado: 503, datos: null }; }
          return { bien: true, estado: 200, datos: { lunes: '2027-03-01', domingo: '2027-03-07', hoy: '2027-03-03', dias: dias, requeridosDia: 1, requeridosNoche: 0, puedoCambiarRequeridos: false,
            enServicioDia: [1, 1, 1, 1, 1, 1, 1], enServicioNoche: [0, 0, 0, 0, 0, 0, 0],
            filas: [{ id: 1, nombre: 'SUPERVISOR INVENTADO', turno: 'DIURNO', zonas: ['NORTE'], dias: dias.map(function () { return { trabaja: true, cambiado: false, editable: true }; }) }] } };
        }
      };
      async function pintar() { const c = document.createElement('div'); await SEMANA.pintarSupervisores(c); zona.replaceChildren(c); }
      SEMANA.iniciar(ctx, function (texto, clase) { if (texto) { avisos.push(clase + ': ' + texto); } }, pintar);
      await SEMANA.pintarSemana(document.createElement('div'));
      await pintar();
    });
    await page.getByRole('button', { name: /^SUPERVISOR INVENTADO, Jueves: / }).click();
    await expect.poll(function () { return page.evaluate(function () { return AVISOS; }); }).toEqual(['aviso-error: No se pudo cargar la semana.', 'aviso-bien: Hecho.']);
  });

  // ---- lo que ninguna prueba vigilaba
  for (const caso of [
    { nombre: 'se rechaza', quien: BRUNO, opcion: 'D · Día', dice: /pide 1 agente en el turno de día/ },
    { nombre: 'se guarda', quien: ANA, opcion: 'X · Descanso', dice: /^ALFA INVENTADA, Ana · 04\/03\/2027: Descanso\./ }]) {
    test('se cambia de sede a mitad de un guardado y ' + caso.nombre + ': sale arriba', async function ({ page }) {
      await abrir(page);
      await tocar(page, celda(page, caso.quien, 3));
      await page.evaluate(function () { SIMULADOR.retener('POST'); });
      await tocar(page, opcion(page, caso.opcion));
      await esperarRetenidos(page, 1);
      await verSede(page).selectOption('2');
      await expect(page.locator('#sem-rollo')).toContainText('CHARLIE INVENTADA, Carla');
      await soltar(page);
      await expect(aviso(page)).toHaveText(caso.dice);
    });
  }

  test('la sede elegida para un descansero se recuerda al volver a dibujar, y se guarda en esa', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await tocar(page, page.locator('#sem-semana-7'));
    await caja(page).locator('select').selectOption('2');
    await lista(page, 'HOTEL INVENTADA, Hilda, Domingo 07/03/2027').selectOption('DIURNO');
    await diaDe(page, 'Jue 04/03').click();
    await expect(tituloDia(page)).toHaveText(/^Jueves 04\/03\/2027/);
    await expect(caja(page).locator('select')).toHaveValue('2');
    await tocar(page, guardar(page));
    await expect(page.locator('#sem-hecho')).toBeVisible();
    expect(await tiene(page, HILDA, '2027-03-07')).toBe('D2');
  });

  test('si se acepta salir sin guardar, «Editar su semana» se cierra y no vuelve', async function ({ page }) {
    await abrir(page);
    await seccion(page, 'Descanseros').click();
    await tocar(page, page.locator('#sem-semana-7'));
    await lista(page, 'HOTEL INVENTADA, Hilda, Domingo 07/03/2027').selectOption('DESCANSO');
    aceptar = true;
    await seccion(page, 'Semana').click();
    expect(dialogos.splice(0)).toHaveLength(1);
    await expect(page.locator('#sem-rollo')).toContainText('ALFA INVENTADA, Ana');
    await seccion(page, 'Descanseros').click();
    await expect(tituloDia(page)).toBeVisible();
    await expect(caja(page)).toHaveCount(0);
  });

  test('no se guardó y la semana tampoco se pudo volver a cargar: dice cómo volver a lo elegido', async function ({ page }) {
    await abrir(page);
    await tocar(page, page.locator('#sem-semana-2'));
    await lista(page, 'BRAVO INVENTADO, Bruno, Jueves 04/03/2027').selectOption('DIURNO');
    await page.evaluate(function () { SIMULADOR.responder('GET /api/v1/programacion/semana', 503); });
    await tocar(page, guardar(page));
    await expect(aviso(page)).toHaveText(/no se perdió: pulsa «Semana»/);
    await seccion(page, 'Semana').click();
    await expect(caja(page).locator('[role="alert"]')).toHaveText(/pide 1 agente en el turno de día/);
    await expect(guardar(page)).toHaveText('Guardar la semana (1 día cambiado)');
  });

  test('quien solo mira no ve botones ni avisos para programar, tampoco después del límite', async function ({ page }) {
    await page.goto('/pruebas/semana.html?permisos=PROGRAMACION_VER');
    await page.waitForFunction(function () { return window.PRUEBA && window.PRUEBA.lista; });
    const titulo = page.locator('#sem-titulo');
    for (let n = 0; n < 9; n++) { const antes = await titulo.textContent(); await page.getByRole('button', { name: 'Semana siguiente ▶', exact: true }).click(); await expect(titulo).not.toHaveText(antes || ''); await expect(titulo).toHaveText(/^Semana del/); }
    await expect(titulo).toHaveText('Semana del 03/05 al 09/05/2027');
    await expect(page.getByText(/Hoy puedes cambiar días/)).toHaveCount(0);
    await expect(page.getByRole('button', { name: /Programar la semana|Vacaciones/ })).toHaveCount(0);
    await expect(page.locator('#sem-rollo button')).toHaveCount(0);
  });

  test('si semana.js no llega a cargar, «Salir» cierra la sesión igual', async function ({ page }) {
    permitido = /./;   // sin semana.js la consola no arranca: aquí solo importa «Salir»
    await page.route('**/js/semana.js', function (ruta) { return ruta.abort(); });
    await page.route('**/index.html', async function (ruta) {
      const r = await ruta.fetch();
      const antes = '<script src="/js/comun.js"></script>';
      await ruta.fulfill({ response: r, body: (await r.text()).replace(antes, '<script src="/pruebas/simulador.js"></script><script>window.PRUEBA = { errores: [] };'
        + "SIMULADOR.responder('POST /api/v1/sesion/salir', 200, {});</script>" + antes) });
    });
    await page.route('**/ingreso.html', function (ruta) { return ruta.fulfill({ contentType: 'text/html', body: '<p id="ingreso">Ingreso</p><script>window.PRUEBA = { errores: [] }; window.SIMULADOR = { fallas: function () { return []; } };</script>' }); });
    await page.goto('/index.html');
    await page.locator('#salir').click();
    await expect(page.locator('#ingreso')).toBeVisible();
  });
});
