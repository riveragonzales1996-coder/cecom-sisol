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
    if (!c.estado) { return N('td', { clase: 'tar-celda' + (dia.feriado ? ' tar-feriado-col' : ''), title: 'Sin registro' }); }
    const e = ESTADOS[c.estado] || [c.estado, c.estado, 'tar-libre'];
    let titulo = e[1];
    const lineas = [];
    if (c.estado === 'TRABAJADO' && !c.ingreso && c.corregido) {
      /* Corregido a «trabajó» sin registro del sistema: cuenta el día, pero no hay horas (D123). */
      lineas.push(N('strong', { texto: 'Trabajó' }));
      lineas.push(N('span', { clase: 'tar-sede', texto: c.sede || '' }));
      titulo = 'Trabajó en ' + (c.sede || '') + ' (' + (TURNOS[c.turno] || '') + '), sin horas registradas';
    } else if (c.estado === 'TRABAJADO') {
      lineas.push(N('strong', { texto: c.ingreso || '—' }));
      lineas.push(N('span', { texto: (c.salida || '—') + (c.salidaEstimada ? '*' : '') }));
      lineas.push(N('span', { clase: 'tar-sede', texto: c.sede || '' }));
      titulo = 'Trabajó en ' + (c.sede || '') + ' (' + (TURNOS[c.turno] || '') + '): ingreso ' + (c.ingreso || '—') + ', salida ' + (c.salida ? c.salida + (c.salidaEstimada ? ' (fin del turno: nadie lo relevó)' : '') : 'aún sin registrar');
      if (c.aMano) { lineas.push(N('span', { clase: 'tar-cobertura', texto: 'a mano' })); titulo += ' · ingreso registrado a mano, sin ubicación comprobada'; }
    } else {
      lineas.push(N('strong', { texto: e[0] }));
      if (c.sede && (c.estado === 'FALTA' || c.estado === 'PROGRAMADO' || c.estado === 'EN_CURSO')) { lineas.push(N('span', { clase: 'tar-sede', texto: c.sede })); titulo += ' · ' + c.sede + ' (' + (TURNOS[c.turno] || '') + ')'; }
      if (c.estado === 'FALTA' && c.sinRegistrar && !c.corregido) { titulo += ' · No tiene celular y nadie registró su ingreso: confirma si vino.'; }
    }
    if (c.cobertura) { lineas.push(N('span', { clase: 'tar-cobertura', texto: 'cob.' })); titulo += ' · cubrió un puesto sin asignar (cobertura autorizada)'; }
    if (c.horasExtra) {
      lineas.push(N('span', { clase: 'tar-extra', texto: '+' + c.horasExtra + ' h' })); titulo += ' · doble turno: ' + c.horasExtra + ' horas extras';
      if (c.sedeExtra) { lineas.push(N('span', { clase: 'tar-sede', texto: c.sedeExtra })); titulo += ' en ' + c.sedeExtra + ' (cubrió un puesto sin asignar, con autorización)'; }
      if (c.extraAMano) { titulo += ', registradas a mano'; }
    }
    if (c.feriado && (c.estado === 'TRABAJADO' || c.estado === 'RETEN')) { titulo += ' · feriado trabajado (paga doble)'; }
    const clase = 'tar-celda ' + (c.feriado && (c.estado === 'TRABAJADO' || c.estado === 'RETEN') ? 'tar-feriado-trabajado' : e[2]);
    if (c.corregido) { lineas.push(N('span', { clase: 'tar-corregido', texto: '✎' })); titulo += ' · ' + (c.correccion || 'Corregido por el administrador'); }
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
        f.repetido ? N('span', { clase: 'chip chip-bloqueado tar-repetido', title: 'Esta persona aparece en dos filas del tareo. No debería: revisa en Programación → Personal si está registrada dos veces.', texto: f.repetido === 'DNI' ? 'Repetido: mismo DNI' : 'Repetido: mismo nombre' }) : null,
        N('div', { clase: 'nota', texto: (f.tipo === 'DESCANSERO' ? 'Descansero · zona ' + (ZONAS[f.zona] || f.zona) : 'Titular · ' + (f.sede || 'sin sede') + ' · ' + (TURNOS[f.turno] || '—')) + (f.activo ? '' : ' · de baja') })]);
      const tr = N('tr', {}, [quien]);
      f.dias.forEach(function (x, i) {
        const td = celda(x, datos.dias[i]);
        if (datos.puedoCorregir && datos.dias[i].corregible) {
          td.classList.add('tar-corregible');
          td.setAttribute('tabindex', '0');
          td.setAttribute('role', 'button');
          td.setAttribute('aria-label', 'Corregir el día ' + datos.dias[i].numero + ' de ' + f.nombre + '. ' + (td.title || ''));
          const abrir = function () { abrirCorreccion(f, i, x); };
          td.addEventListener('click', abrir);
          td.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); abrir(); } });
        }
        tr.appendChild(td);
      });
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

  // ==================================================================== correcciones (D123)
  function cerrarCorreccion() { const c = porId('tar-form'); CECOM.vaciar(c); c.hidden = true; }

  function fechaDe(i) { return datos.mes + '-' + String(datos.dias[i].numero).padStart(2, '0'); }

  async function abrirCorreccion(f, i, c) {
    const caja = porId('tar-form');
    CECOM.vaciar(caja);
    caja.hidden = false;
    const dia = datos.dias[i];
    const fecha = fechaDe(i);
    const e = ESTADOS[c.estado];
    const form = N('form', { clase: 'formulario', novalidate: true });
    form.appendChild(N('h3', { texto: 'Corregir el ' + String(dia.numero).padStart(2, '0') + '/' + datos.mes.slice(5) + '/' + datos.mes.slice(0, 4) + ' de ' + f.nombre }));
    form.appendChild(N('p', { clase: 'nota', texto: 'Hoy figura: ' + (e ? e[1] : 'Sin registro') + (c.sede ? ' · ' + c.sede : '') + (c.corregido ? ' (ya corregido)' : '') + '. Solo cambia qué pasó ese día; las horas de ingreso y salida no se tocan.' }));
    const que = N('select', { 'aria-label': 'Qué pasó ese día' });
    const opciones = [['TRABAJADO', 'Trabajó'], ['FALTA', 'Falta'], ['DESCANSO', 'Descanso'], ['PERMISO', 'Permiso'], ['DESCANSO_MEDICO', 'Descanso médico'], ['VACACIONES', 'Vacaciones']];
    if (dia.feriado) { opciones.push(['FERIADO_LIBRE', 'Feriado libre']); }
    if (c.corregido) { opciones.push(['ORIGINAL', 'Quitar la corrección (volver a lo que calcula el sistema)']); }
    for (const o of opciones) { que.appendChild(N('option', { value: o[0], texto: o[1] })); }
    const sede = N('select', { 'aria-label': 'Sede donde trabajó' });
    for (const s of datos.sedes) { sede.appendChild(N('option', { value: String(s.id), texto: s.codigo + ' · ' + s.nombre })); }
    if (f.sedeId) { sede.value = String(f.sedeId); }
    const turno = N('select', { 'aria-label': 'Turno que trabajó' }, [N('option', { value: 'DIURNO', texto: 'Día' }), N('option', { value: 'NOCTURNO', texto: 'Noche' })]);
    if (c.turno || f.turno) { turno.value = c.turno || f.turno; }
    const campoSede = N('label', { clase: 'campo' }, ['Sede donde trabajó', sede]);
    const campoTurno = N('label', { clase: 'campo campo-corto' }, ['Turno', turno]);
    const alElegir = function () { const t = que.value === 'TRABAJADO'; campoSede.hidden = !t; campoTurno.hidden = !t; };
    que.addEventListener('change', alElegir);
    const motivo = N('textarea', { maxlength: '300', rows: '2', 'aria-label': 'Motivo de la corrección' });
    form.appendChild(N('label', { clase: 'campo' }, ['Qué pasó ese día', que]));
    form.appendChild(campoSede);
    form.appendChild(campoTurno);
    form.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras)', motivo]));
    form.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar corrección' }), N('button', { type: 'button', clase: 'boton-2', texto: 'Cancelar', alClic: cerrarCorreccion })]));
    const historial = N('div', { clase: 'tar-historial' });
    form.appendChild(historial);
    alElegir();
    form.addEventListener('submit', async function (ev) {
      ev.preventDefault();
      const cuerpo = { agenteId: f.id, fecha: fecha, estado: que.value, motivo: motivo.value };
      if (que.value === 'TRABAJADO') { cuerpo.sedeId = Number(sede.value); cuerpo.turno = turno.value; }
      const r = await ctx.pedir('POST', '/api/v1/tareo/correcciones', cuerpo);
      if (!r.bien) { ctx.avisar('tar-aviso', mensaje(r, 'No se pudo guardar la corrección.'), 'aviso-error'); return; }
      cerrarCorreccion();
      await cargar();
      ctx.avisar('tar-aviso', mensaje(r, 'Corrección guardada.'), 'aviso-bien');
    });
    caja.appendChild(form);
    caja.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    const h = await ctx.pedir('GET', '/api/v1/tareo/correcciones?agenteId=' + encodeURIComponent(f.id) + '&fecha=' + encodeURIComponent(fecha));
    if (!h.bien || !h.datos.length || !historial.isConnected) { return; }
    historial.appendChild(N('strong', { texto: 'Correcciones anteriores de este día' }));
    for (const x of h.datos) {
      historial.appendChild(N('p', { clase: 'nota', texto: x.cuando + ' · ' + x.por + ': ' + x.antes + ' → ' + x.estado + (x.sede ? ' en ' + x.sede : '') + '. Motivo: ' + x.motivo }));
    }
  }

  // ==================================================================== Excel (D56)
  async function descargarExcel() {
    const mes = (datos && datos.mes) || porId('tar-mes').value;
    const b = porId('tar-excel');
    b.disabled = true;
    try {
      const r = await fetch('/api/v1/tareo/excel?mes=' + encodeURIComponent(mes), { credentials: 'same-origin', cache: 'no-store' });
      if (r.status === 401) { window.location.reload(); return; }
      if (!r.ok) {
        let m = 'No se pudo generar el Excel.';
        try { m = (await r.json()).mensaje || m; } catch (e) { /* sin mensaje del servidor */ }
        ctx.avisar('tar-aviso', m, 'aviso-error');
        return;
      }
      const url = URL.createObjectURL(await r.blob());
      const a = N('a', { href: url, download: 'tareo-' + mes + '.xlsx' });
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.setTimeout(function () { URL.revokeObjectURL(url); }, 10000);
      ctx.avisar('tar-aviso', 'Excel del tareo de ' + mes + ' descargado. Tiene DNI de todo el personal: guárdalo en un lugar seguro.', 'aviso-bien');
    } catch (e) {
      ctx.avisar('tar-aviso', 'No se pudo descargar el Excel. Revisa la conexión.', 'aviso-error');
    } finally { b.disabled = false; }
  }

  async function cargar() {
    const mio = ++pedido;
    cerrarCorreccion();
    const mes = porId('tar-mes').value;
    const sede = porId('tar-sede').value;
    ctx.avisar('tar-aviso', '');
    const r = await ctx.pedir('GET', '/api/v1/tareo?mes=' + encodeURIComponent(mes) + (sede ? '&sede=' + encodeURIComponent(sede) : ''));
    if (mio !== pedido) { return; }
    if (!r.bien) { ctx.avisar('tar-aviso', mensaje(r, 'No se pudo cargar el tareo.'), 'aviso-error'); datos = null; pintar(); return; }
    datos = r.datos;
    if (!porId('tar-mes').value) { porId('tar-mes').value = datos.mes; }
    const yo = ctx.yo();
    porId('tar-excel').hidden = !(datos.puedoCorregir && yo && yo.permisos.indexOf('EXPORTAR') >= 0);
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
    porId('tar-excel').addEventListener('click', function () { descargarExcel(); });
  }

  return { iniciar: iniciar, mostrar: mostrar };
})();
