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
  await expect(page.locator('#prog-aviso')).toHaveText(/pide 1 agente en el turno de día/);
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
  expect(p[0].cuerpo).toEqual({ agenteId: ANA, dias: [{ fecha: JUEVES, tipo: 'DESCANSO', sedeId: null, motivo: null }, { fecha: VIERNES, tipo: 'NOCTURNO', sedeId: 1, motivo: null }] });
  expect(p[1].cuerpo).toEqual({ agenteId: ANA, dias: [{ fecha: JUEVES, tipo: 'DESCANSO', sedeId: null, motivo: null }] });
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
    await esperarRetenidos(page, 3);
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
