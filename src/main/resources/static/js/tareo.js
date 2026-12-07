'use strict';
/* Pantalla «Tareo» (fase F1.6, primera parte): la asistencia del mes, una fila por persona y una
   columna por día. El SERVIDOR la calcula con la hora real de cada relevo validado; aquí solo se
   muestra. Todo texto entra con textContent (CECOM.nodo). */
const TAREO = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const TURNOS = { DIURNO: 'Día', NOCTURNO: 'Noche' };
  /* estado → [letra, nombre, clase] */
  const ESTADOS = {
    TRABAJADO: ['', 'Trabajó', 'tar-trabajado'], RETEN: ['R', 'Retén', 'tar-trabajado'], FALTA: ['FALTA', 'Falta', 'tar-falta'],
    EN_CURSO: ['…', 'Turno en curso, aún sin relevo validado', 'tar-programado'], PROGRAMADO: ['·', 'Programado', 'tar-programado'],
    DESCANSO: ['X', 'Descanso', 'tar-libre'], PERMISO: ['P', 'Permiso', 'tar-libre'], DESCANSO_MEDICO: ['M', 'Descanso médico', 'tar-libre'],
    PERMISO_O_MEDICO: ['P/M', 'Permiso o descanso médico', 'tar-libre'], VACACIONES: ['V', 'Vacaciones', 'tar-libre'],
    FERIADO_LIBRE: ['F', 'Feriado libre', 'tar-libre'], DOBLE_TURNO: ['DT', 'Doble turno', 'tar-doble']
  };

  let ctx = null;
  let datos = null;
  let pedido = 0;

  function porId(id) { return document.getElementById(id); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }

  function celda(c, dia) {
    if (!c.estado) { return N('td', { clase: 'tar-celda' + (dia.feriado ? ' tar-feriado-col' : '') }); }
    const e = ESTADOS[c.estado] || [c.estado, c.estado, 'tar-libre'];
    let titulo = e[1];
    const lineas = [];
    if (c.estado === 'TRABAJADO') {
      lineas.push(N('strong', { texto: c.ingreso || '—' }));
      lineas.push(N('span', { texto: (c.salida || '—') + (c.salidaEstimada ? '*' : '') }));
      lineas.push(N('span', { clase: 'tar-sede', texto: c.sede || '' }));
      titulo = 'Trabajó en ' + (c.sede || '') + ' (' + (TURNOS[c.turno] || '') + '): ingreso ' + (c.ingreso || '—') + ', salida ' + (c.salida ? c.salida + (c.salidaEstimada ? ' (fin del turno: nadie lo relevó)' : '') : 'aún sin registrar');
    } else {
      lineas.push(N('strong', { texto: e[0] }));
      if (c.sede && (c.estado === 'FALTA' || c.estado === 'PROGRAMADO' || c.estado === 'EN_CURSO')) { lineas.push(N('span', { clase: 'tar-sede', texto: c.sede })); titulo += ' · ' + c.sede + ' (' + (TURNOS[c.turno] || '') + ')'; }
    }
    if (c.cobertura) { lineas.push(N('span', { clase: 'tar-cobertura', texto: 'cob.' })); titulo += ' · cubrió un puesto sin asignar (cobertura autorizada)'; }
    if (c.horasExtra) {
      lineas.push(N('span', { clase: 'tar-extra', texto: '+' + c.horasExtra + ' h' })); titulo += ' · doble turno: ' + c.horasExtra + ' horas extras';
      if (c.sedeExtra) { lineas.push(N('span', { clase: 'tar-sede', texto: c.sedeExtra })); titulo += ' en ' + c.sedeExtra + ' (cubrió un puesto sin asignar, con autorización)'; }
    }
    if (c.feriado && (c.estado === 'TRABAJADO' || c.estado === 'RETEN')) { titulo += ' · feriado trabajado (paga doble)'; }
    const clase = 'tar-celda ' + (c.feriado && (c.estado === 'TRABAJADO' || c.estado === 'RETEN') ? 'tar-feriado-trabajado' : e[2]);
    return N('td', { clase: clase, title: titulo }, lineas);
  }

  function pintar() {
    const c = porId('tar-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { porId('tar-cuenta').textContent = ''; return; }
    const sel = porId('tar-sede');
    if (sel.options.length <= 2) {
      for (const s of datos.sedes) { sel.appendChild(N('option', { value: String(s.id), texto: s.codigo + ' · ' + s.nombre + ' (' + (ZONAS[s.zona] || s.zona) + ')' })); }
    }
    const cab = [N('th', { clase: 'tar-fija', texto: 'Apellidos y nombres' })];
    for (const d of datos.dias) { cab.push(N('th', { clase: 'tar-dia' + (d.feriado ? ' tar-feriado-col' : ''), title: d.feriado || '' }, [d.letra, N('div', { texto: String(d.numero) + (d.feriado ? '★' : '') })])); }
    const tot = datos.detalleCompleto
      ? [['Trab.', 'Días trabajados'], ['Desc.', 'Descansos'], ['Faltas', 'Faltas'], ['Perm.', 'Permisos'], ['D. méd.', 'Descansos médicos'], ['Vac.', 'Vacaciones'], ['Fer. libres', 'Feriados libres'], ['Fer. trab.', 'Feriados trabajados (paga doble)'], ['Dobles', 'Dobles turnos'], ['Cob.', 'Días en que cubrió un puesto sin asignar (ya contados en «Trab.»)'], ['Total días', 'Días trabajados + dobles turnos']]
      : [['Trab.', 'Días trabajados'], ['Desc.', 'Descansos'], ['Faltas', 'Faltas'], ['Perm. y d. méd.', 'Permisos y descansos médicos'], ['Vac.', 'Vacaciones'], ['Fer. libres', 'Feriados libres'], ['Fer. trab.', 'Feriados trabajados (paga doble)'], ['Dobles', 'Dobles turnos'], ['Cob.', 'Días en que cubrió un puesto sin asignar (ya contados en «Trab.»)'], ['Total días', 'Días trabajados + dobles turnos']];
    for (const t of tot) { cab.push(N('th', { clase: 'tar-total', title: t[1], texto: t[0] })); }
    const cuerpo = N('tbody', {});
    if (!datos.filas.length) { cuerpo.appendChild(N('tr', {}, [N('td', { colspan: String(1 + datos.dias.length + tot.length), texto: 'No hay personal con ese filtro.' })])); }
    for (const f of datos.filas) {
      const quien = N('td', { clase: 'tar-fija' }, [N('strong', { texto: f.nombre }),
        N('div', { clase: 'nota', texto: (f.tipo === 'DESCANSERO' ? 'Descansero · zona ' + (ZONAS[f.zona] || f.zona) : 'Titular · ' + (f.sede || 'sin sede') + ' · ' + (TURNOS[f.turno] || '—')) + (f.activo ? '' : ' · de baja') })]);
      const tr = N('tr', {}, [quien]);
      f.dias.forEach(function (x, i) { tr.appendChild(celda(x, datos.dias[i])); });
      const t = f.totales;
      const valores = datos.detalleCompleto
        ? [t.trabajados, t.descansos, t.faltas, t.permisos, t.descansosMedicos, t.vacaciones, t.feriadosLibres, t.feriadosTrabajados, t.doblesTurnos, t.coberturas, t.totalDias]
        : [t.trabajados, t.descansos, t.faltas, t.permisosYMedicos, t.vacaciones, t.feriadosLibres, t.feriadosTrabajados, t.doblesTurnos, t.coberturas, t.totalDias];
      valores.forEach(function (v, i) { tr.appendChild(N('td', { clase: 'tar-total' + (i === valores.length - 1 ? ' tar-total-dias' : '') + (tot[i][0] === 'Faltas' && v > 0 ? ' tar-falta' : ''), texto: String(v) })); });
      cuerpo.appendChild(tr);
    }
    c.appendChild(N('div', { clase: 'rollo tar-rollo' }, [N('table', { clase: 'tabla-tareo' }, [N('thead', {}, [N('tr', {}, cab)]), cuerpo])]));
    porId('tar-cuenta').textContent = datos.filas.length === 1 ? '1 persona' : datos.filas.length + ' personas';
  }

  async function cargar() {
    const mio = ++pedido;
    const mes = porId('tar-mes').value;
    const sede = porId('tar-sede').value;
    ctx.avisar('tar-aviso', '');
    const r = await ctx.pedir('GET', '/api/v1/tareo?mes=' + encodeURIComponent(mes) + (sede ? '&sede=' + encodeURIComponent(sede) : ''));
    if (mio !== pedido) { return; }
    if (!r.bien) { ctx.avisar('tar-aviso', mensaje(r, 'No se pudo cargar el tareo.'), 'aviso-error'); datos = null; pintar(); return; }
    datos = r.datos;
    if (!porId('tar-mes').value) { porId('tar-mes').value = datos.mes; }
    pintar();
  }

  function mostrar(vista) {
    if (vista !== 'tareo' || !ctx) { return; }
    cargar().catch(function () { /* sin sesión: ya se redirigió */ });
  }

  function iniciar(contexto) {
    ctx = contexto;
    porId('tar-mes').addEventListener('change', function () { cargar().catch(function () {}); });
    porId('tar-sede').addEventListener('change', function () { cargar().catch(function () {}); });
  }

  return { iniciar: iniciar, mostrar: mostrar };
})();
