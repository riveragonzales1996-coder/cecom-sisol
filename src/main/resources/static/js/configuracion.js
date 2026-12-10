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
    return true;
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
    else { accion.appendChild(boton('Cambiar…', function () { editando = v.clave; avisar(''); pintar(); })); }
    return N('tr', {}, [N('td', { texto: v.descripcion }), N('td', {}, [N('strong', { texto: v.valor || '(vacío)' })]), N('td', { texto: limites(v) }), accion]);
  }

  function tabla(valores) {
    return N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Qué es', 'Valor', 'Límites', ''].map(function (t) { return N('th', { texto: t }); }))]),
      N('tbody', {}, valores.map(filaValor))])]);
  }

  function pintar() {
    const c = porId('cfg-cuerpo');
    CECOM.vaciar(c);
    if (!datos) { return; }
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
    avisar('');
    if (await cargar()) { pintar(); }
  }

  function iniciar(contexto) { ctx = contexto; }

  return { iniciar: iniciar, mostrar: mostrar };
})();
