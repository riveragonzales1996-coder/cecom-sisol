'use strict';
/* Importar agentes desde Excel (fase F1.6, D131): plantilla, vista previa y carga. El archivo se
   lee en el navegador solo para enviarlo; el SERVIDOR lo revisa fila por fila y decide qué se
   carga. Todo texto entra con textContent (CECOM.nodo). */
const IMPORTAR = (function () {
  const N = CECOM.nodo;
  const ESTADOS = { NUEVO: ['Se cargará', 'chip-activo'], REPETIDO: ['Repetido: no se carga', 'chip-bloqueado'], YA_EXISTE: ['Ya registrado: no se toca', 'chip-baja'], ERROR: ['Con error: no se carga', 'chip-bloqueado'] };
  const MAXIMO = 600000;

  let ctx = null;
  let archivo = null; // { nombre, contenido } del archivo elegido
  let vista = null;

  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  function aBase64(buffer) {
    const bytes = new Uint8Array(buffer);
    let binario = '';
    for (let i = 0; i < bytes.length; i += 0x8000) { binario += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000)); }
    return window.btoa(binario);
  }

  async function descargarPlantilla(aviso) {
    try {
      const r = await fetch('/api/v1/personal/importar/agentes/plantilla', { credentials: 'same-origin', cache: 'no-store' });
      if (r.status === 401) { window.location.reload(); return; }
      if (!r.ok) { aviso('No se pudo generar la plantilla.', 'aviso-error'); return; }
      const url = URL.createObjectURL(await r.blob());
      const a = N('a', { href: url, download: 'plantilla-agentes.xlsx' });
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.setTimeout(function () { URL.revokeObjectURL(url); }, 10000);
    } catch (e) { aviso('No se pudo descargar la plantilla. Revisa la conexión.', 'aviso-error'); }
  }

  function pintarVista(caja, aviso, alTerminar) {
    CECOM.vaciar(caja);
    if (!vista) { return; }
    const v = vista;
    caja.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'Filas: ' + v.total }),
      N('span', { clase: 'cuenta', texto: 'Se cargarán: ' + v.nuevos }),
      N('span', { clase: 'cuenta', texto: 'Repetidos: ' + v.repetidos }),
      N('span', { clase: 'cuenta', texto: 'Ya registrados: ' + v.existentes }),
      N('span', { clase: 'cuenta', texto: 'Con error: ' + v.errores })
    ]));
    caja.appendChild(N('p', { clase: 'nota', texto: 'Vista previa de «' + v.archivo + '»: todavía no se guardó nada. Solo se cargarán las filas marcadas «Se cargará». Corrige el Excel y vuelve a revisarlo si hace falta.' }));
    const cuerpo = N('tbody', {});
    for (const f of v.filas) {
      const e = ESTADOS[f.estado] || [f.estado, 'chip-baja'];
      cuerpo.appendChild(N('tr', {}, [
        N('td', { texto: String(f.fila) }), N('td', { texto: f.dni }), N('td', { texto: f.persona }), N('td', { texto: f.puesto }),
        N('td', {}, [N('span', { clase: 'chip ' + e[1], texto: e[0] })]), N('td', { texto: f.avisos.join(' ') })
      ]));
    }
    caja.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, [N('th', { texto: 'Fila' }), N('th', { texto: 'DNI' }), N('th', { texto: 'Apellidos y nombres' }), N('th', { texto: 'Puesto' }), N('th', { texto: 'Qué pasará' }), N('th', { texto: 'Observaciones' })])]), cuerpo])]));
    const acc = N('div', { clase: 'acciones' });
    if (v.nuevos > 0) {
      acc.appendChild(boton(v.nuevos === 1 ? 'Cargar 1 agente nuevo' : 'Cargar ' + v.nuevos + ' agentes nuevos', async function () {
        if (!window.confirm('Se registrarán ' + v.nuevos + ' agentes nuevos. Las demás filas no se cargan. ¿Continuar?')) { return; }
        const r = await ctx.pedir('POST', '/api/v1/personal/importar/agentes/cargar', { nombre: archivo.nombre, contenido: archivo.contenido, huella: v.huella, nuevos: v.nuevos });
        aviso(mensaje(r, r.bien ? 'Agentes cargados.' : 'No se pudo cargar el archivo.'), r.bien ? 'aviso-bien' : 'aviso-error');
        if (r.bien) { vista = null; archivo = null; await alTerminar(); }
      }, 'boton'));
    }
    acc.appendChild(boton('Descartar', function () { vista = null; archivo = null; pintarVista(caja, aviso, alTerminar); }));
    caja.appendChild(acc);
  }

  /* Dentro de Programación → Personal. aviso(texto, clase) y alTerminar() los da esa pantalla. */
  function enPersonal(contenedor, aviso, alTerminar) {
    if (!ctx || !puede('PERSONAL_GESTIONAR') || !puede('IMPORTAR')) { return; }
    const caja = N('details', { clase: 'ayuda importar', open: !!vista });
    caja.appendChild(N('summary', { texto: 'Importar agentes desde Excel' }));
    caja.appendChild(N('p', { clase: 'nota', texto: 'Descarga la plantilla, llénala (una fila por agente) y súbela. Primero verás una vista previa; nada se guarda hasta que pulses «Cargar». Un agente que ya existe no se modifica y lo repetido se marca y no se carga. Usa solo datos autorizados.' }));
    const entrada = N('input', { type: 'file', accept: '.xlsx', 'aria-label': 'Archivo de Excel con los agentes' });
    const resultado = N('div', {});
    const revisar = boton('Revisar archivo', async function () {
      const f = entrada.files && entrada.files[0];
      if (!f) { aviso('Elige el archivo de Excel.', 'aviso-error'); return; }
      if (f.size > MAXIMO) { aviso('El archivo es demasiado grande (máximo 600 KB).', 'aviso-error'); return; }
      archivo = { nombre: f.name, contenido: aBase64(await f.arrayBuffer()) };
      const r = await ctx.pedir('POST', '/api/v1/personal/importar/agentes/revisar', archivo);
      if (!r.bien) { vista = null; aviso(mensaje(r, 'No se pudo leer el archivo.'), 'aviso-error'); pintarVista(resultado, aviso, alTerminar); return; }
      aviso('', '');
      vista = r.datos;
      pintarVista(resultado, aviso, alTerminar);
    }, 'boton');
    caja.appendChild(N('div', { clase: 'acciones' }, [boton('Descargar plantilla', function () { descargarPlantilla(aviso); }), entrada, revisar]));
    caja.appendChild(resultado);
    pintarVista(resultado, aviso, alTerminar);
    contenedor.appendChild(caja);
  }

  function iniciar(contexto) { ctx = contexto; }

  return { iniciar: iniciar, enPersonal: enPersonal };
})();
