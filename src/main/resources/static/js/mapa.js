'use strict';
/* Pantalla «Mapa y geocercas» (fase F1.4). Muestra las sedes con su geocerca y, a quien tiene
   permiso, le deja mover el punto y cambiar el radio con un motivo, ver el historial y volver a una
   versión anterior. Todo texto entra con textContent (CECOM.nodo). El SERVIDOR valida y decide:
   esta pantalla solo ayuda a elegir el punto. Los cuadritos del mapa los trae el propio servidor. */
const MAPA = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const COLOR = { NORTE: '#1d4ed8', SUR: '#047857', ESTE: '#b45309', CENTRO: '#7c3aed' };
  const TIPOS = { EDICION: 'Edición', RESTAURACION: 'Vuelta a una versión anterior', RESTAURAR_ORIGINAL: 'Vuelta al punto original', IMPORTACION: 'Importación' };
  const LIMITES = [[-12.90, -77.55], [-11.25, -76.25]];
  const MOVIMIENTO_GRANDE_M = 300;

  let ctx = null;
  let mapa = null;
  let datos = null;           // { sedes, puedoEditar, radioMin, radioMax }
  const capas = {};           // id -> { marcador, circulo }
  let elegida = null;         // id de la sede abierta en el panel
  let edicion = null;         // { lat, lon, radio } mientras se edita
  let historial = null;       // lista del historial de la sede abierta
  let volverA = null;         // id del historial al que se quiere volver (formulario abierto)

  function porId(id) { return document.getElementById(id); }
  function mensaje(r, porDefecto) { return (r.datos && r.datos.mensaje) || porDefecto; }
  function boton(texto, alClic, clase) { return N('button', { type: 'button', clase: clase || 'boton-2', texto: texto, alClic: alClic }); }
  function linea(texto, clase) { return N('p', { clase: clase || 'nota', texto: texto }); }
  function coord(x) { return Number(x).toFixed(6); }
  function sede(id) { return datos ? datos.sedes.find(function (s) { return s.id === id; }) : null; }

  /* Distancia aproximada en metros (Haversine), solo para AVISAR al editar. La que vale es la del servidor. */
  function distancia(lat1, lon1, lat2, lon2) {
    const R = 6371008.8;
    const r = Math.PI / 180;
    const a = Math.sin((lat2 - lat1) * r / 2) ** 2 + Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin((lon2 - lon1) * r / 2) ** 2;
    return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  }

  // ==================================================================== mapa
  function crearMapa() {
    if (mapa) { return; }
    if (typeof L === 'undefined') {
      ctx.avisar('map-aviso', 'No se pudo cargar el componente del mapa. Actualiza la página.', 'aviso-error');
      return;
    }
    mapa = L.map('mapa', { minZoom: 10, maxZoom: 19, maxBounds: LIMITES, maxBoundsViscosity: 0.8, zoomControl: true });
    // Sin el enlace externo que Leaflet agrega por defecto: el crédito del mapa va en texto.
    mapa.attributionControl.setPrefix(false);
    mapa.setView([-12.05, -77.0], 11);
    const capa = L.tileLayer('/api/v1/mapa/teselas/{z}/{x}/{y}', {
      minZoom: 10, maxZoom: 19, bounds: LIMITES,
      attribution: '© colaboradores de OpenStreetMap'
    });
    let avisado = false;
    capa.on('tileerror', function () {
      if (avisado) { return; }
      avisado = true;
      ctx.avisar('map-aviso', 'Algunos cuadritos del mapa no cargaron: el servidor no pudo traerlos de internet. Las sedes y sus geocercas se muestran igual.', 'aviso');
    });
    capa.addTo(mapa);
    mapa.on('click', function (e) {
      if (!edicion) { return; }
      moverA(e.latlng.lat, e.latlng.lng);
    });
  }

  async function cargar(conservarVista) {
    const r = await ctx.pedir('GET', '/api/v1/mapa/sedes');
    if (!r.bien) { ctx.avisar('map-aviso', mensaje(r, 'No se pudo leer el mapa de sedes.'), 'aviso-error'); return; }
    datos = r.datos;
    pintarSelector();
    pintarCapas();
    if (!conservarVista) { encuadrar(); }
    if (elegida !== null) {
      if (!sede(elegida)) { elegida = null; }
      await cargarHistorial();
    }
    pintarPanel();
  }

  function sedesVisibles() {
    const z = porId('map-zona').value;
    return datos.sedes.filter(function (s) { return !z || s.zona === z; });
  }

  function encuadrar() {
    if (!mapa) { return; }
    const ss = sedesVisibles();
    if (!ss.length) { return; }
    mapa.fitBounds(ss.map(function (s) { return [s.latitud, s.longitud]; }), { padding: [30, 30], maxZoom: 15 });
  }

  function etiqueta(s) { return N('span', { texto: s.codigo + ' · ' + s.nombre + ' · ' + s.radioM + ' m' }); }

  function pintarCapas() {
    if (!mapa) { return; }
    for (const id of Object.keys(capas)) {
      mapa.removeLayer(capas[id].marcador);
      mapa.removeLayer(capas[id].circulo);
      delete capas[id];
    }
    const visibles = sedesVisibles();
    for (const s of visibles) {
      const color = COLOR[s.zona] || '#334155';
      const abierta = s.id === elegida;
      const editando = abierta && edicion;
      const punto = editando ? [edicion.lat, edicion.lon] : [s.latitud, s.longitud];
      const circulo = L.circle(punto, {
        radius: editando ? edicion.radio : s.radioM, color: color, weight: abierta ? 3 : 2, fillColor: color, fillOpacity: abierta ? 0.25 : 0.12, interactive: false
      }).addTo(mapa);
      const marcador = L.marker(punto, { keyboard: true, title: s.codigo + ' ' + s.nombre, alt: s.codigo, draggable: false }).addTo(mapa);
      marcador.bindTooltip(etiqueta(s), { direction: 'top', offset: [0, -30] });
      marcador.on('click', function () { elegir(s.id, false); });
      capas[s.id] = { marcador: marcador, circulo: circulo };
    }
    if (edicion && capas[elegida]) { prepararArrastre(); }
  }

  function pintarSelector() {
    const sel = porId('map-sede');
    const actual = sel.value;
    CECOM.vaciar(sel);
    sel.appendChild(N('option', { value: '', texto: 'Elige una sede…' }));
    for (const s of sedesVisibles()) { sel.appendChild(N('option', { value: String(s.id), texto: s.codigo + ' · ' + s.nombre })); }
    sel.value = elegida !== null ? String(elegida) : actual;
  }

  async function elegir(id, centrar) {
    if (edicion && id !== elegida) { cancelarEdicion(); }
    elegida = id;
    volverA = null;
    historial = null;
    porId('map-sede').value = String(id);
    pintarCapas();
    const s = sede(id);
    if (centrar && s && mapa) { mapa.setView([s.latitud, s.longitud], Math.max(mapa.getZoom(), 17)); }
    pintarPanel();
    await cargarHistorial();
    pintarPanel();
  }

  async function cargarHistorial() {
    if (elegida === null) { return; }
    const r = await ctx.pedir('GET', '/api/v1/mapa/sedes/' + elegida + '/historial');
    historial = r.bien ? r.datos : [];
  }

  // ==================================================================== edición
  function empezarEdicion() {
    const s = sede(elegida);
    if (!s) { return; }
    edicion = { lat: s.latitud, lon: s.longitud, radio: s.radioM };
    volverA = null;
    prepararArrastre();
    pintarPanel();
  }

  function prepararArrastre() {
    const c = capas[elegida];
    if (!c) { return; }
    c.marcador.dragging.enable();
    c.marcador.off('drag dragend');
    c.marcador.on('drag', function (e) { const p = e.target.getLatLng(); edicion.lat = p.lat; edicion.lon = p.lng; c.circulo.setLatLng(p); actualizarCampos(); });
    c.marcador.on('dragend', function (e) { const p = e.target.getLatLng(); moverA(p.lat, p.lng); });
  }

  function moverA(lat, lon) {
    if (!edicion) { return; }
    edicion.lat = Number(coord(lat));
    edicion.lon = Number(coord(lon));
    const c = capas[elegida];
    if (c) { c.marcador.setLatLng([edicion.lat, edicion.lon]); c.circulo.setLatLng([edicion.lat, edicion.lon]); }
    actualizarCampos();
  }

  function cambiarRadio(valor) {
    if (!edicion) { return; }
    const r = Math.round(Number(valor));
    if (!Number.isFinite(r)) { return; }
    edicion.radio = r;
    const c = capas[elegida];
    if (c && r >= datos.radioMin && r <= datos.radioMax) { c.circulo.setRadius(r); }
    actualizarCampos();
  }

  /* Refleja en el formulario lo que se ve en el mapa, sin redibujar todo (para no perder lo escrito). */
  function actualizarCampos() {
    const s = sede(elegida);
    if (!edicion || !s) { return; }
    const lat = porId('ed-lat'); const lon = porId('ed-lon'); const rad = porId('ed-radio'); const num = porId('ed-radio-num');
    if (lat && document.activeElement !== lat) { lat.value = coord(edicion.lat); }
    if (lon && document.activeElement !== lon) { lon.value = coord(edicion.lon); }
    if (rad && document.activeElement !== rad) { rad.value = String(edicion.radio); }
    if (num && document.activeElement !== num) { num.value = String(edicion.radio); }
    const d = distancia(s.latitud, s.longitud, edicion.lat, edicion.lon);
    const resumen = porId('ed-resumen');
    if (resumen) {
      resumen.textContent = 'El punto se mueve ' + d.toFixed(1) + ' m · radio ' + s.radioM + ' m → ' + edicion.radio + ' m';
      resumen.className = d > MOVIMIENTO_GRANDE_M ? 'nota aviso-error' : 'nota resaltada';
    }
    const grande = porId('ed-grande');
    if (grande) { grande.hidden = d <= MOVIMIENTO_GRANDE_M; }
  }

  function cancelarEdicion() {
    edicion = null;
    const c = capas[elegida];
    const s = sede(elegida);
    if (c && s) {
      c.marcador.dragging.disable();
      c.marcador.off('drag dragend');
      c.marcador.setLatLng([s.latitud, s.longitud]);
      c.circulo.setLatLng([s.latitud, s.longitud]);
      c.circulo.setRadius(s.radioM);
    }
  }

  async function guardar(motivo) {
    const s = sede(elegida);
    const d = distancia(s.latitud, s.longitud, edicion.lat, edicion.lon);
    const confirma = porId('ed-confirma');
    if (d > MOVIMIENTO_GRANDE_M && !(confirma && confirma.checked)) {
      ctx.avisar('map-aviso', 'El punto se mueve más de ' + MOVIMIENTO_GRANDE_M + ' m. Revisa que sea la sede correcta y marca la casilla de confirmación.', 'aviso-error');
      return;
    }
    const r = await ctx.pedir('POST', '/api/v1/mapa/sedes/' + s.id + '/geocerca',
      { latitud: edicion.lat, longitud: edicion.lon, radioM: edicion.radio, motivo: motivo, version: s.version });
    ctx.avisar('map-aviso', mensaje(r, r.bien ? 'Guardado.' : 'No se pudo guardar la geocerca.'), r.bien ? 'aviso-bien' : 'aviso-error');
    if (r.bien || r.estado === 409) { edicion = null; await cargar(true); }
  }

  async function restaurar(cuerpo) {
    const s = sede(elegida);
    cuerpo.version = s.version;
    const r = await ctx.pedir('POST', '/api/v1/mapa/sedes/' + s.id + '/restaurar', cuerpo);
    ctx.avisar('map-aviso', mensaje(r, r.bien ? 'Hecho.' : 'No se pudo restaurar.'), r.bien ? 'aviso-bien' : 'aviso-error');
    if (r.bien || r.estado === 409) { volverA = null; edicion = null; await cargar(true); }
  }

  // ==================================================================== panel
  function pintarPanel() {
    const p = porId('map-panel');
    CECOM.vaciar(p);
    const s = sede(elegida);
    if (!s) {
      p.appendChild(linea('Pulsa una sede en el mapa, o elígela en la lista, para ver su geocerca y su historial.'));
      return;
    }
    p.appendChild(N('h3', { texto: s.codigo + ' · ' + s.nombre }));
    p.appendChild(linea('Zona ' + (ZONAS[s.zona] || s.zona) + ' · radio de ' + s.radioM + ' m'));
    p.appendChild(linea('Punto: ' + coord(s.latitud) + ', ' + coord(s.longitud)));
    p.appendChild(linea(s.enOriginal ? 'Está en el punto y radio originales (los de la importación).'
      : 'Original: ' + coord(s.latitudOriginal) + ', ' + coord(s.longitudOriginal) + ' · ' + s.radioOriginal + ' m', s.enOriginal ? 'nota' : 'nota resaltada'));
    if (!s.verificadoEnCampo) { p.appendChild(linea('Punto aún NO verificado en campo.', 'nota resaltada')); }

    if (edicion) {
      p.appendChild(formularioEdicion(s));
    } else if (s.puedoEditar) {
      const acc = N('div', { clase: 'acciones' });
      acc.appendChild(boton('Mover punto o cambiar radio…', empezarEdicion, 'boton'));
      if (!s.enOriginal) { acc.appendChild(boton('Volver al punto original…', function () { volverA = 'ORIGINAL'; pintarPanel(); })); }
      p.appendChild(acc);
      if (volverA === 'ORIGINAL') { p.appendChild(formularioVolver(null)); }
    } else if (datos.puedoEditar) {
      p.appendChild(linea('Esta sede no es de tu zona: solo puedes verla.'));
    }

    p.appendChild(N('h4', { texto: 'Historial de cambios' }));
    if (historial === null) { p.appendChild(linea('Cargando…')); return; }
    if (!historial.length) { p.appendChild(linea('Sin cambios desde la importación.')); return; }
    const lista = N('ol', { clase: 'historial' });
    for (const h of historial) {
      const item = N('li', { clase: h.esActual ? 'historial-actual' : '' });
      item.appendChild(N('strong', { texto: h.hora + ' · ' + h.usuario }));
      item.appendChild(linea((TIPOS[h.tipo] || h.tipo) + ' · radio ' + h.radioAntes + ' → ' + h.radioNuevo + ' m · punto movido ' + h.movidoM.toFixed(1) + ' m' + (h.esActual ? ' · (vigente)' : '')));
      if (h.motivo) { item.appendChild(linea('Motivo: ' + h.motivo)); }
      if (s.puedoEditar && !edicion && !h.esActual) {
        if (volverA === h.id) { item.appendChild(formularioVolver(h)); }
        else { item.appendChild(boton('Volver a esta versión…', function () { volverA = h.id; pintarPanel(); })); }
      }
      lista.appendChild(item);
    }
    p.appendChild(lista);
  }

  function formularioEdicion(s) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    f.appendChild(linea('Arrastra el marcador o pulsa en el mapa donde está la puerta de la sede. También puedes escribir las coordenadas (por ejemplo, copiadas de Google Maps).', 'nota'));
    const lat = N('input', { id: 'ed-lat', type: 'number', step: '0.000001', min: '-12.6', max: '-11.55', inputmode: 'decimal', value: coord(edicion.lat) });
    const lon = N('input', { id: 'ed-lon', type: 'number', step: '0.000001', min: '-77.25', max: '-76.55', inputmode: 'decimal', value: coord(edicion.lon) });
    const pegar = N('input', { type: 'text', placeholder: '-12.046400, -77.042800', 'aria-label': 'Pegar coordenadas', autocomplete: 'off' });
    const rad = N('input', { id: 'ed-radio', type: 'range', min: String(datos.radioMin), max: String(datos.radioMax), step: '5', value: String(edicion.radio), 'aria-label': 'Radio en metros' });
    const num = N('input', { id: 'ed-radio-num', type: 'number', min: String(datos.radioMin), max: String(datos.radioMax), step: '1', value: String(edicion.radio), 'aria-label': 'Radio en metros (número)' });
    const motivo = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo del cambio' });
    lat.addEventListener('input', function () { const v = Number(lat.value); if (Number.isFinite(v) && lat.value !== '') { moverA(v, edicion.lon); } });
    lon.addEventListener('input', function () { const v = Number(lon.value); if (Number.isFinite(v) && lon.value !== '') { moverA(edicion.lat, v); } });
    pegar.addEventListener('change', function () {
      const m = pegar.value.match(/(-?\d{1,2}\.\d+)\s*[,;\s]\s*(-?\d{1,3}\.\d+)/);
      if (!m) { ctx.avisar('map-aviso', 'No reconozco esas coordenadas. Pégalas así: -12.046400, -77.042800', 'aviso-error'); return; }
      moverA(Number(m[1]), Number(m[2]));
      if (mapa) { mapa.setView([edicion.lat, edicion.lon], Math.max(mapa.getZoom(), 17)); }
    });
    rad.addEventListener('input', function () { cambiarRadio(rad.value); });
    num.addEventListener('input', function () { cambiarRadio(num.value); });
    f.appendChild(N('label', { clase: 'campo' }, ['Latitud', lat]));
    f.appendChild(N('label', { clase: 'campo' }, ['Longitud', lon]));
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['O pega las coordenadas juntas', pegar]));
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Radio de la geocerca (' + datos.radioMin + ' a ' + datos.radioMax + ' m)', rad]));
    f.appendChild(N('label', { clase: 'campo campo-corto' }, ['Metros', num]));
    f.appendChild(N('p', { id: 'ed-resumen', clase: 'nota resaltada' }));
    const confirma = N('input', { id: 'ed-confirma', type: 'checkbox' });
    const grande = N('label', { id: 'ed-grande', clase: 'campo campo-ancho casilla' }, [confirma, ' Confirmo que el punto se mueve más de ' + MOVIMIENTO_GRANDE_M + ' m y que es la sede correcta']);
    grande.hidden = true;
    f.appendChild(grande);
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras). Por ejemplo: «punto verificado en la puerta principal»', motivo]));
    const cancelar = boton('Cancelar', function () { cancelarEdicion(); pintarPanel(); });
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Guardar geocerca' }), cancelar]));
    f.addEventListener('submit', function (e) { e.preventDefault(); guardar(motivo.value); });
    setTimeout(actualizarCampos, 0);
    return f;
  }

  function formularioVolver(h) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    const motivo = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo' });
    const texto = h ? 'Volver a: radio ' + h.radioNuevo + ' m, punto ' + coord(h.latitudNueva) + ', ' + coord(h.longitudNueva) + '. Motivo (mínimo 10 letras):'
      : 'Volver al punto y radio originales. Motivo (mínimo 10 letras):';
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, [texto, motivo]));
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Confirmar' }), boton('Cancelar', function () { volverA = null; pintarPanel(); })]));
    f.addEventListener('submit', function (e) {
      e.preventDefault();
      restaurar(h ? { historialId: h.id, motivo: motivo.value } : { original: true, motivo: motivo.value });
    });
    setTimeout(function () { motivo.focus(); }, 0);
    return f;
  }

  // ==================================================================== arranque
  function iniciar(contexto) {
    ctx = contexto;
    porId('map-zona').addEventListener('change', function () {
      if (edicion) { cancelarEdicion(); }
      elegida = null; historial = null; volverA = null;
      pintarSelector(); pintarCapas(); encuadrar(); pintarPanel();
    });
    porId('map-sede').addEventListener('change', function () {
      const v = porId('map-sede').value;
      if (v) { elegir(Number(v), true); }
    });
    porId('map-todas').addEventListener('click', encuadrar);
  }

  function mostrar(vista) {
    if (vista !== 'mapa') { return; }
    const yo = ctx.yo();
    porId('map-zona-campo').hidden = !!(yo && yo.zona);
    crearMapa();
    if (mapa) {
      // El mapa se creó con la pestaña oculta: hay que avisarle su tamaño real.
      setTimeout(function () { mapa.invalidateSize(); }, 0);
    }
    cargar(!!datos);
  }

  return { iniciar: iniciar, mostrar: mostrar };
})();
