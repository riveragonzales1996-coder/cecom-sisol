'use strict';
/* Parte diario (fase F1.8): el resumen de un día, para leer e imprimir. Lo arma el SERVIDOR con
   lo que ya está guardado. Todo texto entra con textContent (CECOM.nodo). */
const PARTE = (function () {
  const N = CECOM.nodo;
  function textoTurno(t) { return t === 'DIURNO' ? 'Día (' + CECOM.tramo('DIURNO') + ')' : t === 'NOCTURNO' ? 'Noche (' + CECOM.tramo('NOCTURNO') + ')' : t; }
  const CORTO = { DIURNO: 'Día', NOCTURNO: 'Noche' };

  let ctx = null;
  let datos = null;
  let fecha = '';

  function porId(id) { return document.getElementById(id); }
  function avisar(texto, clase) { ctx.avisar('par-aviso', texto, clase); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function larga(iso) { return iso.split('-').reverse().join('/'); }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/parte' + (fecha ? '?fecha=' + encodeURIComponent(fecha) : ''));
    if (!r.bien) { avisar(mensaje(r, 'No se pudo armar el parte.'), 'aviso-error'); return false; }
    avisar('');
    datos = r.datos;
    fecha = datos.fecha;
    return true;
  }

  function tabla(titulos, filas) {
    return N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, titulos.map(function (t) { return N('th', { texto: t }); }))]),
      N('tbody', {}, filas.map(function (f) { return N('tr', {}, f.map(function (x) { return N('td', { texto: String(x) }); })); }))])]);
  }

  function lista(c, titulo, lineas, vacio, columnas, celdas) {
    c.appendChild(N('h3', { texto: titulo + ' (' + lineas.length + ')' }));
    if (!lineas.length) { c.appendChild(N('p', { clase: 'nota', texto: vacio })); return; }
    c.appendChild(tabla(columnas, lineas.map(celdas)));
  }

  function pintar() {
    const c = porId('par-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { return; }
    porId('par-fecha').value = datos.fecha;
    c.appendChild(N('p', {}, [N('strong', { texto: 'Parte diario del ' + larga(datos.fecha) + '. ' }),
      datos.esHoy ? 'El día todavía no termina: los números son hasta las ' + datos.generado + '.' : 'Generado a las ' + datos.generado + '.']));
    const filas = [
      ['Puestos programados', 'puestos'], ['Relevos validados', 'validados'], ['Validados con excepción', 'conExcepcion'],
      ['Cubiertos (doble turno, retén o cambio de sede)', 'cubiertos'], ['Sin relevo o por confirmar', 'pendientes'],
      ['Dobles turnos marcados', 'doblesTurnos'], ['Cambios de sede autorizados', 'cambiosDeSede'], ['Retenes que llegaron', 'retenes'], ['Coberturas de puestos sin asignar', 'coberturas'],
      ['Reportes aceptados', 'reportesAceptados'], ['Reportes rechazados', 'reportesRechazados'], ['Alarmas por reporte omitido', 'alarmasReporte'], ['   de ellas, atendidas', 'alarmasReporteAtendidas'],
      ['Confirmaron su asistencia', 'confirmaron'], ['Avisaron que no irían', 'avisaronQueNo'], ['Alertas por no confirmar', 'sinConfirmar']
    ];
    // D275: de los validados, los que registró una persona. Si el servidor no los manda, no salen.
    if (datos.turnos.some(function (t) { return t.aMano !== undefined; })) { filas.splice(2, 0, ['   de ellos, a mano (sin ubicación comprobada)', 'aMano']); }
    c.appendChild(N('h3', { texto: 'Resumen por turno' }));
    c.appendChild(tabla([''].concat(datos.turnos.map(function (t) { return textoTurno(t.turno); })),
      filas.map(function (f) { return [f[0]].concat(datos.turnos.map(function (t) { return t[f[1]]; })); })));
    c.appendChild(N('p', {}, [N('strong', { texto: 'Ocurrencias del día: ' + datos.ocurrencias + '. ' }), datos.ocurrenciasSinAtender ? 'Sin atender: ' + datos.ocurrenciasSinAtender + '.' : 'Todas atendidas.']));
    lista(c, 'Emergencias', datos.emergencias, 'No hubo emergencias.', ['Hora', 'Agente', 'Sede', 'Qué pasó y qué se hizo'], function (l) { return [l.hora, l.agente, l.sede, l.detalle]; });
    lista(c, 'Puestos sin relevo', datos.sinRelevo, 'Ningún puesto quedó sin relevo.', ['Turno', 'Sede', 'Agente programado', 'Detalle'], function (l) { return [CORTO[l.turno] || l.turno, l.sede, l.agente, l.detalle || '']; });
    lista(c, 'Relevos validados con excepción', datos.excepciones, 'No hubo excepciones.', ['Hora', 'Turno', 'Sede', 'Agente', 'Motivo'], function (l) { return [l.hora, CORTO[l.turno] || l.turno, l.sede, l.agente, l.detalle]; });
    if (datos.aMano) { lista(c, 'Ingresos a mano', datos.aMano, 'No hubo ingresos a mano.', ['Hora escrita', 'Turno', 'Sede', 'Agente', 'Quién lo registró y por qué'], function (l) { return [l.hora, CORTO[l.turno] || l.turno, l.sede, l.agente, l.detalle]; }); }
  }

  async function mostrar(vista) {
    if (vista !== 'parte') { return; }
    fecha = '';
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) {
    ctx = contexto;
    porId('par-fecha').addEventListener('change', async function () { fecha = porId('par-fecha').value; if (await cargar()) { pintar(); } });
    porId('par-imprimir').addEventListener('click', function () { window.print(); });
  }

  return { iniciar: iniciar, mostrar: mostrar };
})();
