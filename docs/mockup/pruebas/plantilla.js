// Verifica que cada {{dato}} de la plantilla exista en lo que entrega renderVals(), respetando los sc-for.
const cargar = require('./cargar.js');
const [,, archivo, modo] = process.argv;
const { Component, plantilla } = cargar(archivo);
// --- recorrer la plantilla
const usos = []; // {expr, scope:[{v, list}]}
const re = /<sc-for\s+list="\{\{\s*([^}]+?)\s*\}\}"\s+as="(\w+)"[^>]*>|<\/sc-for>|\{\{\s*([^}]+?)\s*\}\}/g;
let m; const pila = [];
const limpio = plantilla.replace(/hint-placeholder-(val|count)="[^"]*"/g, '');
while ((m = re.exec(limpio))) {
  if (m[0].startsWith('</sc-for')) pila.pop();
  else if (m[0].startsWith('<sc-for')) { usos.push({ expr: m[1], scope: pila.slice() }); pila.push({ v: m[2], list: m[1] }); }
  else usos.push({ expr: m[3], scope: pila.slice() });
}
if (pila.length) console.log('PLANTILLA: sc-for sin cerrar', pila);
const NO = Symbol('no');
function resolver(vals, expr, scope) { // devuelve valor, NO (clave ausente) o undefined-vacío (lista vacía => null)
  const partes = expr.split('.'); let base;
  const sc = [...scope].reverse().find((x) => x.v === partes[0]);
  if (sc) { const lista = resolver(vals, sc.list, scope.slice(0, scope.indexOf(sc))); if (lista === NO) return NO; if (lista === null) return null; if (!Array.isArray(lista)) return NO; if (!lista.length) return null; base = lista; partes.shift();
    // probar en TODOS los elementos
    let alguno = null; for (const el of base) { let v = el, ok = true; for (const p of partes) { if (v === null || v === undefined || typeof v !== 'object' && typeof v !== 'string' || !(p in Object(v))) { ok = false; break; } v = v[p]; } if (!ok) return NO; alguno = v; } return alguno === undefined ? NO : alguno; }
  let v = vals; for (const p of partes) { if (v === null || v === undefined || !(p in Object(v))) return NO; v = v[p]; } return v === undefined ? NO : v;
}
const estado = new Map(); // expr|scope -> 'ok' | 'falta' | 'vacio'
function revisar(vals, etiqueta) {
  for (const u of usos) { const k = u.expr + ' @ ' + u.scope.map((s) => s.list).join('>'); const r = resolver(vals, u.expr, u.scope);
    const antes = estado.get(k) || { ok: 0, falta: [], vacio: 0 };
    if (r === NO) antes.falta.push(etiqueta); else if (r === null) antes.vacio++; else antes.ok++;
    estado.set(k, antes); }
}
const estados = require(modo === 'app' ? './estados_app.js' : './estados_main.js')(Component);
let n = 0; for (const [etq, c] of estados) { let v; try { v = c.renderVals(); } catch (e) { console.log('ERROR al dibujar', etq, e.message); continue; } revisar(v, etq); n++; }
let faltas = 0, sinver = 0;
const CONDICIONALES = ['clave.u @ ', 'clave.c @ ']; // solo existen cuando hay una clave temporal en pantalla (van dentro de un sc-if)
for (const [k, e] of estado) { if (e.falta.length && e.ok && CONDICIONALES.indexOf(k) >= 0) continue; if (e.falta.length) { faltas++; console.log('FALTA', k, '| en', e.falta.length, 'estados, p. ej.', e.falta.slice(0, 3).join(' ; '), '| ok en', e.ok); } else if (!e.ok) { sinver++; console.log('sin verificar (lista siempre vacía):', k); } }
console.log(`holes: ${usos.length} usos, ${estado.size} distintos, ${n} estados revisados, faltan=${faltas}, sin verificar=${sinver}`);
process.exit(faltas || sinver ? 1 : 0);
