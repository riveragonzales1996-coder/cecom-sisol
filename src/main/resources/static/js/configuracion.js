'use strict';
/* Pantalla de configuración y tabla de permisos (fase F1.8). Solo el administrador. La consola
   solo muestra y envía: el SERVIDOR y la base comprueban los límites. Todo texto entra con
   textContent (CECOM.nodo). */
const CONFIGURACION = (function () {
  const N = CECOM.nodo;
  const ROLES = { ADMIN: 'Administrador', OPERADOR: 'Operador', SUPERVISOR: 'Supervisor', PANTALLA: 'Televisor', AGENTE: 'Agente' };

  let ctx = null;
  let datos = null;
  let editando = null;   // el valor cuyo formulario está abierto
  let horario = null;    // D219: horario de los turnos
  let editandoHorario = false;

  function porId(id) { return document.getElementById(id); }
  function avisar(texto, clase) { ctx.avisar('cfg-aviso', texto, clase); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }
  function limites(v) {
    if (v.tipo === 'TEXTO') { return 'solo números; vacío: sin botón'; }
    return v.minimo !== null && v.maximo !== null ? 'de ' + v.minimo + ' a ' + v.maximo : '';
  }

  async function cargar() {
    const r = await ctx.pedir('GET', '/api/v1/configuracion');
    if (!r.bien) { avisar(mensaje(r, 'No se pudo leer la configuración.'), 'aviso-error'); return false; }
    datos = r.datos;
    const h = await ctx.pedir('GET', '/api/v1/horario-turnos');
    horario = h.bien ? h.datos : null;
    if (horario) { CECOM.horario.dia = horario.dia; CECOM.horario.noche = horario.noche; }
    return true;
  }

  /* D219: el horario de los turnos se cambia desde mañana o después; hoy y lo pasado no cambian. */
  function formularioHorario() {
    const desde = N('input', { type: 'date', min: horario.primeraFecha, value: horario.primeraFecha, required: '' });
    const dia = N('input', { type: 'time', step: '900', value: horario.dia, required: '' });
    const noche = N('input', { type: 'time', step: '900', value: horario.noche, required: '' });
    const motivo = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Motivo del cambio' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('div', { clase: 'fila' }, [
        N('label', { clase: 'campo campo-corto' }, ['Desde el día (mañana o después)', desde]),
        N('label', { clase: 'campo campo-corto' }, ['Empieza el turno de día', dia]),
        N('label', { clase: 'campo campo-corto' }, ['Empieza el turno de noche', noche])
      ]),
      N('label', { clase: 'campo campo-ancho' }, ['Motivo del cambio (queda en la bitácora)', motivo]),
      N('p', { clase: 'nota', texto: 'Cada turno dura entre 8 y 16 horas; las horas van de 15 en 15 minutos. El turno de noche termina cuando empieza el de día siguiente. Los turnos de hoy y los pasados (y su tareo) no cambian.' }),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar el horario' }), boton('Cancelar', function () { editandoHorario = false; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/horario-turnos', { desde: desde.value, dia: dia.value, noche: noche.value, motivo: motivo.value });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo guardar.'); error.hidden = false; return; }
      editandoHorario = false;
      avisar(mensaje(r, 'Guardado.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function pintarHorario(c) {
    c.appendChild(N('h3', { texto: 'Horario de los turnos' }));
    c.appendChild(N('p', {}, ['Hoy: turno de día de ', N('strong', { texto: horario.dia + ' a ' + horario.noche }), ', turno de noche de ', N('strong', { texto: horario.noche + ' a ' + horario.dia }), '.']));
    const filas = horario.horarios.map(function (h, i) {
      return N('tr', {}, [N('td', { texto: i === 0 ? 'Vigente (desde ' + h.desde + ')' : 'Desde el ' + h.desde }), N('td', { texto: h.dia }), N('td', { texto: h.noche }), N('td', { texto: h.porQuien + (h.motivo ? ': ' + h.motivo : '') })]);
    });
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Horario', 'Día empieza', 'Noche empieza', 'Quién y por qué'].map(function (t) { return N('th', { texto: t }); }))]),
      N('tbody', {}, filas)])]));
    if (horario.puedoCambiar) {
      if (editandoHorario) { c.appendChild(formularioHorario()); }
      else { c.appendChild(N('div', { clase: 'fila' }, [boton('Cambiar el horario…', function () { editandoHorario = true; editando = null; avisar(''); pintar(); })])); }
    }
  }

  function formulario(v) {
    /* El teléfono de la central (D208) es el único valor de texto; se puede dejar vacío. */
    const valor = v.tipo === 'TEXTO'
      ? N('input', { type: 'tel', inputmode: 'tel', value: v.valor, maxlength: '20', 'aria-label': 'Valor nuevo' })
      : N('input', { type: 'text', inputmode: 'decimal', value: v.valor, maxlength: '9', 'aria-label': 'Valor nuevo', required: '' });
    const motivo = N('textarea', { rows: '2', maxlength: '300', 'aria-label': 'Motivo del cambio' });
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    const f = N('form', { clase: 'formulario', novalidate: '' }, [
      N('div', { clase: 'fila' }, [
        N('label', { clase: 'campo campo-corto' }, ['Valor nuevo (' + limites(v) + ')', valor]),
        N('label', { clase: 'campo campo-ancho' }, ['Motivo del cambio (queda en la bitácora)', motivo])
      ]),
      N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar' }), boton('Cancelar', function () { editando = null; pintar(); })]),
      error
    ]);
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const r = await ctx.pedir('POST', '/api/v1/configuracion', { clave: v.clave, valor: valor.value, motivo: motivo.value, version: v.version });
      if (!r.bien) { error.textContent = mensaje(r, 'No se pudo guardar.'); error.hidden = false; return; }
      editando = null;
      avisar(mensaje(r, 'Guardado.'), 'aviso-bien');
      if (await cargar()) { pintar(); }
    });
    return f;
  }

  function filaValor(v) {
    const accion = N('td', {});
    if (!v.editable) { accion.appendChild(N('span', { clase: 'nota', texto: v.nota || '' })); }
    else if (editando === v.clave) { accion.appendChild(formulario(v)); }
    else { accion.appendChild(boton('Cambiar…', function () { editando = v.clave; editandoHorario = false; avisar(''); pintar(); })); }
    return N('tr', {}, [N('td', { texto: v.descripcion }), N('td', {}, [N('strong', { texto: v.valor || '(vacío)' })]), N('td', { texto: limites(v) }), accion]);
  }

  function tabla(valores) {
    return N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Qué es', 'Valor', 'Límites', ''].map(function (t) { return N('th', { texto: t }); }))]),
      N('tbody', {}, valores.map(filaValor))])]);
  }

  /* D242: el mes de hoy en Lima, como «2026-12». */
  function mesHoy() {
    return new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Lima', year: 'numeric', month: '2-digit' }).format(new Date());
  }

  async function descargar(ruta, nombre, mes, b) {
    if (!/^[0-9]{4}-[0-9]{2}$/.test(mes)) { avisar('Elige el mes.', 'aviso-error'); return; }
    b.disabled = true;
    try {
      const r = await fetch(ruta + '?mes=' + encodeURIComponent(mes), { credentials: 'same-origin', cache: 'no-store' });
      if (r.status === 401) { window.location.reload(); return; }
      if (!r.ok) {
        let m = 'No se pudo generar el Excel.';
        try { m = (await r.json()).mensaje || m; } catch (e) { /* sin mensaje del servidor */ }
        avisar(m, 'aviso-error');
        return;
      }
      const url = URL.createObjectURL(await r.blob());
      const a = N('a', { href: url, download: nombre + '-' + mes + '.xlsx' });
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.setTimeout(function () { URL.revokeObjectURL(url); }, 10000);
      avisar('Excel descargado (' + nombre + ' ' + mes + '). Tiene datos del personal: guárdalo en un lugar seguro.', 'aviso-bien');
    } catch (e) {
      avisar('No se pudo descargar el Excel. Revisa la conexión.', 'aviso-error');
    } finally { b.disabled = false; }
  }

  function exportar() {
    const mes = N('input', { type: 'month', min: '2024-01', value: mesHoy(), 'aria-label': 'Mes a exportar' });
    const tareo = boton('Exportar tareo', function () { descargar('/api/v1/tareo/excel', 'tareo', mes.value, tareo); }, 'boton');
    const prog = boton('Exportar programación', function () { descargar('/api/v1/programacion/excel', 'programacion', mes.value, prog); }, 'boton');
    return N('div', {}, [
      N('h3', { texto: 'Exportar' }),
      N('p', { clase: 'nota', texto: 'Elige el mes y descarga su Excel: el tareo (lo trabajado por cada persona, para la planilla) o la programación (el turno y la sede de cada persona cada día). Llevan datos del personal: guárdalos en un lugar seguro.' }),
      N('div', { clase: 'fila' }, [N('span', { texto: 'Mes:' }), mes, tareo, prog])]);
  }

  /* «30/12/2026 a las 12:32», en la hora de Lima. */
  function cuando(iso) {
    const d = new Date(iso);
    const dia = new Intl.DateTimeFormat('es-PE', { timeZone: 'America/Lima', day: '2-digit', month: '2-digit', year: 'numeric' }).format(d);
    const hora = new Intl.DateTimeFormat('es-PE', { timeZone: 'America/Lima', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(d);
    return dia + ' a las ' + hora;
  }

  /* D284 (hallazgo 209): qué versión corre el servidor, para saber si falta instalar lo aprobado. */
  function pintarVersion(c) {
    const v = datos.version;
    c.appendChild(N('h3', { texto: 'Versión instalada' }));
    if (!v) {
      c.appendChild(N('p', { clase: 'nota', texto: 'No se sabe: esta instalación no anotó su versión (es lo normal en una PC de pruebas).' }));
      return;
    }
    c.appendChild(N('p', {}, [
      'Lo último que incluye es el ', N('strong', { texto: v.cambio ? 'pull request ' + v.cambio : 'cambio ' + v.codigo }),
      v.aprobada ? (v.cambio ? ', aprobado el ' : ', del ') + cuando(v.aprobada) : '', '. ',
      v.instalada ? 'Se instaló el ' : '', v.instalada ? N('strong', { texto: cuando(v.instalada) }) : '', v.instalada ? '. ' : '',
      'Código: ' + v.codigo + '.']));
    c.appendChild(N('p', { clase: 'nota', texto: 'Si aprobaste otro pull request después de esa fecha, falta instalarlo. Si solo cambia pruebas o documentos, no hace falta.' }));
  }

  function pintar() {
    const c = porId('cfg-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { return; }
    pintarVersion(c);
    if (horario) { pintarHorario(c); }
    if (ctx.yo() && ctx.yo().rol === 'ADMIN') {
      /* D242: exportar el tareo y la programación de un mes (solo el administrador). */
      c.appendChild(exportar());
    }
    for (const g of datos.grupos) { c.appendChild(N('h3', { texto: g.nombre })); c.appendChild(tabla(g.valores)); }
    c.appendChild(N('h3', { texto: 'Valores que se cambian en otra pantalla, o que son fijos' }));
    c.appendChild(tabla(datos.otros));
    c.appendChild(N('h3', { texto: 'Qué puede hacer cada rol' }));
    c.appendChild(N('p', { clase: 'nota', texto: 'Esta tabla es solo para mirar: muestra los permisos tal como están en el sistema. Cambiar los permisos de un rol necesita una actualización del sistema, para que quede probada.' }));
    const cuerpo = N('tbody', {});
    for (const p of datos.permisos) {
      cuerpo.appendChild(N('tr', {}, [N('td', { texto: p.descripcion })].concat(datos.roles.map(function (r) {
        const si = p.roles.indexOf(r) >= 0;
        return N('td', { clase: si ? 'permiso-si' : 'permiso-no', texto: si ? 'Sí' : '—' });
      }))));
    }
    c.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, [N('th', { texto: 'Permiso' })].concat(datos.roles.map(function (r) { return N('th', { texto: ROLES[r] || r }); })))]), cuerpo])]));
  }

  async function mostrar(vista) {
    if (vista !== 'configuracion') { return; }
    editando = null;
    editandoHorario = false;
    avisar('');
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) { ctx = contexto; }

  return { iniciar: iniciar, mostrar: mostrar };
})();
