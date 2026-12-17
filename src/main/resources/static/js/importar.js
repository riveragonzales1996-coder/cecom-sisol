'use strict';
/* Importar agentes (D131) y sedes (D138) desde Excel: plantilla, vista previa y carga. El archivo
   se lee en el navegador solo para enviarlo; el SERVIDOR lo revisa fila por fila y decide qué se
   carga. Todo texto entra con textContent (CECOM.nodo). */
const IMPORTAR = (function () {
  const N = CECOM.nodo;
  const ESTADOS = { NUEVO: ['Se cargará', 'chip-activo'], REPETIDO: ['Repetido: no se carga', 'chip-bloqueado'], YA_EXISTE: ['Ya registrado: no se toca', 'chip-baja'], ERROR: ['Con error: no se carga', 'chip-bloqueado'] };
  const MAXIMO = 600000;

  /* Lo que cambia entre importar agentes e importar sedes. */
  const CLASES = {
    agentes: {
      ruta: '/api/v1/personal/importar/agentes', plantilla: 'plantilla-agentes.xlsx', permisos: ['PERSONAL_GESTIONAR', 'IMPORTAR'],
      titulo: 'Importar agentes desde Excel', etiqueta: 'Archivo de Excel con los agentes',
      nota: 'Descarga la plantilla, llénala (una fila por agente) y súbela. Primero verás una vista previa; nada se guarda hasta que pulses «Cargar». Un agente que ya existe no se modifica y lo repetido se marca y no se carga. Usa solo datos autorizados.',
      columnas: ['DNI / CE', 'Apellidos y nombres', 'Puesto'], celdas: function (f) { return [f.dni, f.persona, f.puesto]; },
      uno: 'Cargar 1 agente nuevo', varios: function (n) { return 'Cargar ' + n + ' agentes nuevos'; },
      confirmar: function (n) { return 'Se registrarán ' + n + ' agentes nuevos. Las demás filas no se cargan. ¿Continuar?'; }, hecho: 'Agentes cargados.',
      archivo: null, vista: null
    },
    sedes: {
      ruta: '/api/v1/mapa/importar/sedes', plantilla: 'plantilla-sedes.xlsx', permisos: ['SEDES_GESTIONAR', 'IMPORTAR'],
      titulo: 'Importar sedes desde Excel', etiqueta: 'Archivo de Excel con las sedes',
      nota: 'Descarga la plantilla, llénala (una fila por sede, con su punto: latitud y longitud) y súbela. Primero verás una vista previa; nada se guarda hasta que pulses «Cargar». Una sede que ya existe no se modifica y lo repetido se marca y no se carga. Después revisa cada punto en este mapa.',
      columnas: ['Sede', 'Zona', 'Punto y radio'], celdas: function (f) { return [f.sede, f.zona, f.punto]; },
      uno: 'Crear 1 sede nueva', varios: function (n) { return 'Crear ' + n + ' sedes nuevas'; },
      confirmar: function (n) { return 'Se crearán ' + n + ' sedes nuevas. Las demás filas no se cargan. ¿Continuar?'; }, hecho: 'Sedes creadas.',
      archivo: null, vista: null
    }
  };

  let ctx = null;

  function puede(p) { const yo = ctx.yo(); return !!yo && yo.permisos.indexOf(p) >= 0; }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }

  function aBase64(buffer) {
    const bytes = new Uint8Array(buffer);
    let binario = '';
    for (let i = 0; i < bytes.length; i += 0x8000) { binario += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000)); }
    return window.btoa(binario);
  }

  async function descargarPlantilla(k, aviso) {
    try {
      const r = await fetch(k.ruta + '/plantilla', { credentials: 'same-origin', cache: 'no-store' });
      if (r.status === 401) { window.location.reload(); return; }
      if (!r.ok) { aviso('No se pudo generar la plantilla.', 'aviso-error'); return; }
      const url = URL.createObjectURL(await r.blob());
      const a = N('a', { href: url, download: k.plantilla });
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.setTimeout(function () { URL.revokeObjectURL(url); }, 10000);
    } catch (e) { aviso('No se pudo descargar la plantilla. Revisa la conexión.', 'aviso-error'); }
  }

  function pintarVista(k, caja, aviso, alTerminar) {
    CECOM.vaciar(caja);
    if (!k.vista) { return; }
    const v = k.vista;
    caja.appendChild(N('div', { clase: 'resumen' }, [
      N('span', { clase: 'cuenta', texto: 'Filas: ' + v.total }),
      N('span', { clase: 'cuenta', texto: 'Se cargarán: ' + v.nuevos }),
      N('span', { clase: 'cuenta', texto: 'Repetidos: ' + v.repetidos }),
      N('span', { clase: 'cuenta', texto: 'Ya registradas: ' + v.existentes }),
      N('span', { clase: 'cuenta', texto: 'Con error: ' + v.errores })
    ]));
    caja.appendChild(N('p', { clase: 'nota', texto: 'Vista previa de «' + v.archivo + '»: todavía no se guardó nada. Solo se cargarán las filas marcadas «Se cargará». Corrige el Excel y vuelve a revisarlo si hace falta.' }));
    const cuerpo = N('tbody', {});
    for (const f of v.filas) {
      const e = ESTADOS[f.estado] || [f.estado, 'chip-baja'];
      cuerpo.appendChild(N('tr', {}, [
        N('td', { texto: String(f.fila) })].concat(k.celdas(f).map(function (t) { return N('td', { texto: t }); })).concat([
        N('td', {}, [N('span', { clase: 'chip ' + e[1], texto: e[0] })]), N('td', { texto: f.avisos.join(' ') })
      ])));
    }
    caja.appendChild(N('div', { clase: 'rollo' }, [N('table', {}, [
      N('thead', {}, [N('tr', {}, ['Fila'].concat(k.columnas).concat(['Qué pasará', 'Observaciones']).map(function (t) { return N('th', { texto: t }); }))]), cuerpo])]));
    const acc = N('div', { clase: 'acciones' });
    if (v.nuevos > 0) {
      acc.appendChild(boton(v.nuevos === 1 ? k.uno : k.varios(v.nuevos), async function () {
        if (!window.confirm(k.confirmar(v.nuevos))) { return; }
        const r = await ctx.pedir('POST', k.ruta + '/cargar', { nombre: k.archivo.nombre, contenido: k.archivo.contenido, huella: v.huella, nuevos: v.nuevos });
        aviso(mensaje(r, r.bien ? k.hecho : 'No se pudo cargar el archivo.'), r.bien ? 'aviso-bien' : 'aviso-error');
        if (r.bien) { k.vista = null; k.archivo = null; await alTerminar(); }
      }, 'boton'));
    }
    acc.appendChild(boton('Descartar', function () { k.vista = null; k.archivo = null; pintarVista(k, caja, aviso, alTerminar); }));
    caja.appendChild(acc);
  }

  /* El panel plegable. aviso(texto, clase) y alTerminar() los da la pantalla que lo muestra. */
  function panel(k, contenedor, aviso, alTerminar) {
    if (!ctx || !k.permisos.every(puede)) { return; }
    const caja = N('details', { clase: 'ayuda importar', open: !!k.vista });
    caja.appendChild(N('summary', { texto: k.titulo }));
    caja.appendChild(N('p', { clase: 'nota', texto: k.nota }));
    const entrada = N('input', { type: 'file', accept: '.xlsx', 'aria-label': k.etiqueta });
    const resultado = N('div', {});
    const revisar = boton('Revisar archivo', async function () {
      const f = entrada.files && entrada.files[0];
      if (!f) { aviso('Elige el archivo de Excel.', 'aviso-error'); return; }
      if (f.size > MAXIMO) { aviso('El archivo es demasiado grande (máximo 600 KB).', 'aviso-error'); return; }
      k.archivo = { nombre: f.name, contenido: aBase64(await f.arrayBuffer()) };
      const r = await ctx.pedir('POST', k.ruta + '/revisar', k.archivo);
      if (!r.bien) { k.vista = null; aviso(mensaje(r, 'No se pudo leer el archivo.'), 'aviso-error'); pintarVista(k, resultado, aviso, alTerminar); return; }
      aviso('', '');
      k.vista = r.datos;
      pintarVista(k, resultado, aviso, alTerminar);
    }, 'boton');
    caja.appendChild(N('div', { clase: 'acciones' }, [boton('Descargar plantilla', function () { descargarPlantilla(k, aviso); }), entrada, revisar]));
    caja.appendChild(resultado);
    pintarVista(k, resultado, aviso, alTerminar);
    contenedor.appendChild(caja);
  }

  /* Dentro de Programación → Personal. */
  function enPersonal(contenedor, aviso, alTerminar) { panel(CLASES.agentes, contenedor, aviso, alTerminar); }
  /* Dentro de Mapa (solo el administrador). */
  function enMapa(contenedor, aviso, alTerminar) { panel(CLASES.sedes, contenedor, aviso, alTerminar); }

  function iniciar(contexto) { ctx = contexto; }

  return { iniciar: iniciar, enPersonal: enPersonal, enMapa: enMapa };
})();
