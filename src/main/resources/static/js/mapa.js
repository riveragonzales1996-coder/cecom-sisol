'use strict';
/* Pantalla «Mapa y geocercas» (fase F1.4). Muestra las sedes con su geocerca y, a quien tiene
   permiso, le deja mover el punto y cambiar el radio con un motivo, ver el historial y volver a una
   versión anterior; agregar y eliminar pines adicionales (otras puertas de la misma sede); y, al
   administrador, crear sedes, darlas de baja y reactivarlas. Todo texto entra con textContent (CECOM.nodo). El SERVIDOR valida y decide:
   esta pantalla solo ayuda a elegir el punto. Los cuadritos del mapa los trae el propio servidor.
   F2.2: a quien puede ver ubicaciones (TELEMETRIA_VER) le muestra los agentes con turno, en la
   última ubicación que mandó su celular en ese turno, tal como llegó (nunca se mueve ni se corrige).
   Hallazgos 223 y 224: el punto relleno va en la última lectura CONFIABLE; una lectura imprecisa se
   dibuja solo como área aproximada (círculo punteado), sin punto relleno ni rojo ni ámbar. Qué
   lectura es cuál y el estado los decide el SERVIDOR: aquí solo se dibuja lo que manda. */
const MAPA = (function () {
  const N = CECOM.nodo;
  const ZONAS = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const COLOR = { NORTE: '#1d4ed8', SUR: '#047857', ESTE: '#b45309', CENTRO: '#7c3aed' };
  const TIPOS = { EDICION: 'Edición', RESTAURACION: 'Vuelta a una versión anterior', RESTAURAR_ORIGINAL: 'Vuelta al punto original', IMPORTACION: 'Importación' };
  const LIMITES = [[-12.90, -77.55], [-11.25, -76.25]];
  const MOVIMIENTO_GRANDE_M = 300;
  /* Estado del GPS de cada agente: texto y color (los mismos de la leyenda). */
  const AGENTE = {
    EN_PUESTO: ['En puesto', '#15803d'],
    EN_TRANSITO: ['En tránsito', '#d97706'],
    FUERA_RANGO: ['Fuera de rango', '#dc2626'],
    SIN_SENAL: ['Sin señal', '#6b7280'],
    EN_ESPERA: ['Retén en espera', '#0e7490'],
    POR_CONFIRMAR: ['En el borde o imprecisa: por confirmar', '#334155']
  };
  /* Hallazgo 300: por qué un agente con turno todavía no mandó su ubicación, y qué hacer. El motivo de
     cada uno y el orden de la lista los decide el SERVIDOR (MotivoSinUbicacion): aquí van las palabras. */
  const SIN_UBICACION = {
    SIN_APP: ['No tiene la app activada', 'Genera su código en Programación → Personal (lo hace el administrador).'],
    CODIGO_PENDIENTE: ['Tiene un código pendiente', 'Pídele que abra la app y escriba su DNI (o su carnet de extranjería) y su código.'],
    CODIGO_VENCIDO: ['Su código venció', 'Genera otro código en Programación → Personal (lo hace el administrador).'],
    AVISO_SIN_RESPUESTA: ['No respondió el aviso de ubicación', 'Pídele que abra la app, lea el aviso y lo responda.'],
    AVISO_NO_ACEPTADO: ['No aceptó el aviso', 'Llámalo para confirmar que está en su puesto. Si quiere cambiar su respuesta: en la app, «Ver o cambiar mi respuesta».'],
    AVISO_POR_REVISAR: ['Falta su respuesta o su aceptación del aviso de ubicación', 'Llámalo y pídele que abra la app y revise el aviso.'],
    SIN_PERMISO_PRECISO: ['Falta el permiso de ubicación precisa', 'Pídele que lo active en la app, en «Revisión del celular».'],
    GPS_APAGADO: ['GPS apagado', 'Pídele que encienda la ubicación (GPS) de su celular.'],
    APP_SIN_ABRIR: ['No abrió la app en este turno', 'Llámalo y pídele que abra la app con internet.'],
    ENVIO_SIN_EMPEZAR: ['El envío de su turno no empezó: lo más probable es que no abrió la app', 'Llámalo y pídele que abra la app y haga lo que le indique. (El celular se conecta solo cada hora, aunque no la abra.)'],
    CONECTADA_SIN_UBICACION: ['La app se conectó, pero no manda ubicación', 'Pídele que abra la app en un lugar despejado y haga lo que le indique.']
  };
  const AREA_COLOR = '#334155';      // área aproximada de una lectura imprecisa: color neutro
  const SIMULADA_FONDO = '#111827';  // D247: ubicación simulada (GPS falso)
  const SIMULADA_BORDE = '#dc2626';
  const SIN_PRECISION_M = 9999;      // la app la manda así cuando el celular no informa precisión
  const CIRCULO_MAXIMO_M = 1000;     // un círculo de precisión más grande no ayuda a ubicar a nadie
  const AGENTES_CADA_MS = 30000;

  let ctx = null;
  let mapa = null;
  let datos = null;           // { sedes, puedoEditar, radioMin, radioMax }
  const capas = {};           // id -> { marcador, circulo }
  let elegida = null;         // id de la sede abierta en el panel
  let edicion = null;         // { lat, lon, radio } mientras se edita
  let historial = null;       // lista del historial de la sede abierta
  let volverA = null;         // id del historial al que se quiere volver (formulario abierto)
  let nuevo = null;           // { tipo: 'pin' | 'sede', lat, lon, radio, capas } mientras se coloca un pin o una sede nueva
  let accion = null;          // { tipo: 'baja' | 'pin' | 'reactivar', id } formulario de motivo abierto
  let agentes = null;         // respuesta de /api/v1/mapa/agentes
  let capasAgentes = [];      // puntos y círculos de precisión de los agentes
  let temporizador = null;    // actualización de los agentes mientras se ve el mapa
  let avisoAgentes = false;   // la lectura de los agentes está fallando (el aviso rojo sale una sola vez seguida)
  let listaAbierta = false;   // si está abierta la lista de quienes todavía no mandaron su ubicación
  let puntoEmergencia = null; // { lat, lon, precision, texto } pedido desde la barra roja (F2.4)
  let capasEmergencia = [];

  function porId(id) { return document.getElementById(id); }
  /* El resultado de cada acción se muestra arriba del mapa Y se trae a la vista: si la persona
     está más abajo, en el panel, no debe quedarse sin saber por qué algo no se hizo. */
  function avisar(texto, clase) {
    ctx.avisar('map-aviso', texto, clase);
    if (texto) { porId('map-aviso').scrollIntoView({ behavior: 'smooth', block: 'nearest' }); }
  }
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
      avisar('No se pudo cargar el componente del mapa. Actualiza la página.', 'aviso-error');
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
      avisar('Algunos cuadritos del mapa no cargaron: el servidor no pudo traerlos de internet. Las sedes y sus geocercas se muestran igual.', 'aviso');
    });
    capa.addTo(mapa);
    // Los agentes van en su propia capa, encima de las geocercas Y de los marcadores de las sedes:
    // un agente en su puesto está casi en el punto de la sede y el marcador no debe taparlo.
    mapa.createPane('agentes');
    mapa.getPane('agentes').style.zIndex = 620;
    mapa.on('click', function (e) {
      if (nuevo) { colocar(e.latlng.lat, e.latlng.lng); return; }
      if (!edicion) { return; }
      moverA(e.latlng.lat, e.latlng.lng);
    });
  }

  async function cargar(conservarVista) {
    const r = await ctx.pedir('GET', '/api/v1/mapa/sedes');
    if (!r.bien) { avisar(mensaje(r, 'No se pudo leer el mapa de sedes.'), 'aviso-error'); return; }
    datos = r.datos;
    porId('map-nueva').hidden = !datos.puedoGestionarSedes;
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
      for (const x of capas[id].extras) { mapa.removeLayer(x); }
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
      marcador.on('click', function () { if (!nuevo) { elegir(s.id, false); } });
      // Pines adicionales (otras puertas): círculo punteado y un punto pequeño.
      const extras = [];
      for (const p of s.pines) {
        extras.push(L.circle([p.latitud, p.longitud], {
          radius: p.radioM, color: color, weight: abierta ? 3 : 2, dashArray: '6 6', fillColor: color, fillOpacity: abierta ? 0.2 : 0.08, interactive: false
        }).addTo(mapa));
        const punto = L.circleMarker([p.latitud, p.longitud], { radius: 6, color: '#ffffff', weight: 2, fillColor: color, fillOpacity: 1 }).addTo(mapa);
        punto.bindTooltip(N('span', { texto: s.codigo + ' · ' + p.nombre + ' · ' + p.radioM + ' m' }), { direction: 'top' });
        punto.on('click', function () { if (!nuevo && !edicion) { elegir(s.id, false); } });
        extras.push(punto);
      }
      capas[s.id] = { marcador: marcador, circulo: circulo, extras: extras };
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
    quitarNuevo();
    accion = null;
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
    quitarNuevo();
    accion = null;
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
      avisar('El punto se mueve más de ' + MOVIMIENTO_GRANDE_M + ' m. Revisa que sea la sede correcta y marca la casilla de confirmación.', 'aviso-error');
      return;
    }
    const r = await ctx.pedir('POST', '/api/v1/mapa/sedes/' + s.id + '/geocerca',
      { latitud: edicion.lat, longitud: edicion.lon, radioM: edicion.radio, motivo: motivo, version: s.version });
    avisar(mensaje(r, r.bien ? 'Guardado.' : 'No se pudo guardar la geocerca.'), r.bien ? 'aviso-bien' : 'aviso-error');
    if (r.bien || r.estado === 409) { edicion = null; await cargar(true); }
  }

  async function restaurar(cuerpo) {
    const s = sede(elegida);
    cuerpo.version = s.version;
    const r = await ctx.pedir('POST', '/api/v1/mapa/sedes/' + s.id + '/restaurar', cuerpo);
    avisar(mensaje(r, r.bien ? 'Hecho.' : 'No se pudo restaurar.'), r.bien ? 'aviso-bien' : 'aviso-error');
    if (r.bien || r.estado === 409) { volverA = null; edicion = null; await cargar(true); }
  }

  // ==================================================================== pin o sede nuevos
  function quitarNuevo() {
    if (nuevo && nuevo.capas && mapa) { mapa.removeLayer(nuevo.capas.circulo); mapa.removeLayer(nuevo.capas.punto); }
    nuevo = null;
  }

  /* Coloca (o recoloca) en el mapa el pin o la sede que se está creando. */
  function colocar(lat, lon) {
    if (!nuevo) { return; }
    nuevo.lat = Number(coord(lat));
    nuevo.lon = Number(coord(lon));
    const s = sede(elegida);
    const color = nuevo.tipo === 'sede' ? '#be123c' : (COLOR[s ? s.zona : ''] || '#334155');
    if (!nuevo.capas) {
      nuevo.capas = {
        circulo: L.circle([nuevo.lat, nuevo.lon], { radius: nuevo.radio, color: color, weight: 3, dashArray: '4 6', fillColor: color, fillOpacity: 0.2, interactive: false }).addTo(mapa),
        punto: L.circleMarker([nuevo.lat, nuevo.lon], { radius: 7, color: '#ffffff', weight: 2, fillColor: color, fillOpacity: 1, interactive: false }).addTo(mapa)
      };
    } else {
      nuevo.capas.circulo.setLatLng([nuevo.lat, nuevo.lon]);
      nuevo.capas.punto.setLatLng([nuevo.lat, nuevo.lon]);
    }
    resumenNuevo();
  }

  function radioNuevo(valor) {
    if (!nuevo) { return; }
    const r = Math.round(Number(valor));
    if (!Number.isFinite(r)) { return; }
    nuevo.radio = r;
    if (nuevo.capas && r >= datos.radioMin && r <= datos.radioMax) { nuevo.capas.circulo.setRadius(r); }
  }

  function resumenNuevo() {
    const e = porId('nv-resumen');
    if (!e || !nuevo) { return; }
    if (nuevo.lat === null) { e.textContent = 'Aún no eliges el punto: pulsa en el mapa.'; e.className = 'nota resaltada'; return; }
    let t = 'Punto elegido: ' + coord(nuevo.lat) + ', ' + coord(nuevo.lon);
    let lejos = false;
    const s = sede(elegida);
    if (nuevo.tipo === 'pin' && s) {
      const d = distancia(s.latitud, s.longitud, nuevo.lat, nuevo.lon);
      lejos = d > datos.pinDistanciaMaxM;
      t += ' · a ' + d.toFixed(1) + ' m del punto principal' + (lejos ? ' (el máximo es ' + datos.pinDistanciaMaxM + ' m)' : '');
    }
    e.textContent = t;
    e.className = lejos ? 'nota aviso-error' : 'nota resaltada';
  }

  function campoPegar() {
    const pegar = N('input', { type: 'text', placeholder: '-12.046400, -77.042800', 'aria-label': 'Pegar coordenadas', autocomplete: 'off' });
    pegar.addEventListener('change', function () {
      const m = pegar.value.match(/(-?\d{1,2}\.\d+)\s*[,;\s]\s*(-?\d{1,3}\.\d+)/);
      if (!m) { avisar('No reconozco esas coordenadas. Pégalas así: -12.046400, -77.042800', 'aviso-error'); return; }
      colocar(Number(m[1]), Number(m[2]));
      if (mapa) { mapa.setView([nuevo.lat, nuevo.lon], Math.max(mapa.getZoom(), 17)); }
    });
    return N('label', { clase: 'campo campo-ancho' }, ['O pega las coordenadas (por ejemplo, copiadas de Google Maps)', pegar]);
  }

  function campoRadio(valor) {
    const num = N('input', { type: 'number', min: String(datos.radioMin), max: String(datos.radioMax), step: '1', value: String(valor), 'aria-label': 'Radio en metros' });
    num.addEventListener('input', function () { radioNuevo(num.value); });
    return N('label', { clase: 'campo campo-corto' }, ['Radio (' + datos.radioMin + ' a ' + datos.radioMax + ' m)', num]);
  }

  async function enviarNuevo(ruta, cuerpo) {
    if (!nuevo || nuevo.lat === null) { avisar('Primero pulsa en el mapa para elegir el punto.', 'aviso-error'); return; }
    cuerpo.latitud = nuevo.lat; cuerpo.longitud = nuevo.lon; cuerpo.radioM = nuevo.radio;
    const r = await ctx.pedir('POST', ruta, cuerpo);
    avisar(mensaje(r, r.bien ? 'Guardado.' : 'No se pudo guardar.'), r.bien ? 'aviso-bien' : 'aviso-error');
    if (r.bien) { quitarNuevo(); await cargar(true); }
  }

  function empezarPin() {
    const s = sede(elegida);
    if (!s) { return; }
    if (edicion) { cancelarEdicion(); }
    quitarNuevo();
    accion = null; volverA = null;
    nuevo = { tipo: 'pin', lat: null, lon: null, radio: s.radioM, capas: null };
    pintarPanel();
  }

  function empezarSede() {
    if (edicion) { cancelarEdicion(); }
    quitarNuevo();
    accion = null; volverA = null; elegida = null; historial = null;
    porId('map-sede').value = '';
    nuevo = { tipo: 'sede', lat: null, lon: null, radio: 80, capas: null };
    pintarCapas();
    pintarPanel();
  }

  function formularioPin(s) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    f.appendChild(linea('Un pin adicional es otra puerta o acceso de esta MISMA sede. Pulsa en el mapa donde está (a ' + datos.pinDistanciaMaxM + ' m o menos del punto principal). El agente contará como «en su puesto» dentro de cualquiera de los pines.'));
    const nombre = N('input', { type: 'text', maxlength: '60', placeholder: 'Puerta de emergencia', autocomplete: 'off' });
    const motivo = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo' });
    f.appendChild(N('label', { clase: 'campo' }, ['Nombre del pin', nombre]));
    f.appendChild(campoRadio(nuevo.radio));
    f.appendChild(campoPegar());
    f.appendChild(N('p', { id: 'nv-resumen', clase: 'nota resaltada' }));
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, ['Motivo (mínimo 10 letras). Por ejemplo: «los agentes del turno noche ingresan por la puerta lateral»', motivo]));
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Agregar pin' }), boton('Cancelar', function () { quitarNuevo(); pintarPanel(); })]));
    f.addEventListener('submit', function (e) { e.preventDefault(); enviarNuevo('/api/v1/mapa/sedes/' + s.id + '/pines', { nombre: nombre.value, motivo: motivo.value }); });
    setTimeout(resumenNuevo, 0);
    return f;
  }

  function formularioSede() {
    const f = N('form', { clase: 'formulario', novalidate: true });
    f.appendChild(linea('Pulsa en el mapa donde está la puerta de la sede nueva. Recibirá su código sola (el siguiente a la última). Cuántos agentes tiene por turno se define después, en la programación.'));
    const nombre = N('input', { type: 'text', maxlength: '80', autocomplete: 'off' });
    const zona = N('select', { 'aria-label': 'Zona' });
    for (const z of Object.keys(ZONAS)) { zona.appendChild(N('option', { value: z, texto: ZONAS[z] })); }
    const direccion = N('input', { type: 'text', maxlength: '200', autocomplete: 'off' });
    f.appendChild(N('label', { clase: 'campo' }, ['Nombre de la sede', nombre]));
    f.appendChild(N('label', { clase: 'campo campo-corto' }, ['Zona', zona]));
    f.appendChild(N('label', { clase: 'campo' }, ['Dirección (opcional)', direccion]));
    f.appendChild(campoRadio(nuevo.radio));
    f.appendChild(campoPegar());
    f.appendChild(N('p', { id: 'nv-resumen', clase: 'nota resaltada' }));
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: 'Crear sede' }), boton('Cancelar', function () { quitarNuevo(); pintarPanel(); })]));
    f.addEventListener('submit', function (e) { e.preventDefault(); enviarNuevo('/api/v1/mapa/sedes', { nombre: nombre.value, zona: zona.value, direccion: direccion.value }); });
    setTimeout(resumenNuevo, 0);
    return f;
  }

  /* Formulario corto que solo pide un motivo (eliminar un pin, dar de baja o reactivar una sede). */
  function formularioMotivo(texto, etiqueta, ruta) {
    const f = N('form', { clase: 'formulario', novalidate: true });
    const motivo = N('textarea', { maxlength: '500', rows: '2', 'aria-label': 'Motivo' });
    f.appendChild(N('label', { clase: 'campo campo-ancho' }, [texto + ' Motivo (mínimo 10 letras):', motivo]));
    const error = N('p', { clase: 'aviso-error', role: 'alert', hidden: true });
    f.appendChild(error);
    f.appendChild(N('div', { clase: 'acciones' }, [N('button', { type: 'submit', clase: 'boton', texto: etiqueta }), boton('Cancelar', function () { accion = null; pintarPanel(); })]));
    f.addEventListener('submit', async function (e) {
      e.preventDefault();
      const baja = accion && accion.tipo === 'baja';
      const r = await ctx.pedir('POST', ruta, { motivo: motivo.value });
      avisar(mensaje(r, r.bien ? 'Hecho.' : 'No se pudo completar.'), r.bien ? 'aviso-bien' : 'aviso-error');
      // Si no se pudo, el motivo se repite junto al botón (el aviso de arriba puede no verse).
      error.textContent = r.bien ? '' : mensaje(r, 'No se pudo completar.');
      error.hidden = r.bien;
      if (r.bien) {
        accion = null;
        if (baja) { elegida = null; historial = null; porId('map-sede').value = ''; }
        await cargar(true);
      }
    });
    setTimeout(function () { motivo.focus(); }, 0);
    return f;
  }

  function pintarSedesDeBaja(p) {
    if (!datos.puedoGestionarSedes || !datos.deBaja.length) { return; }
    p.appendChild(N('h4', { texto: 'Sedes dadas de baja' }));
    const lista = N('ol', { clase: 'historial' });
    for (const b of datos.deBaja) {
      const item = N('li');
      item.appendChild(N('strong', { texto: b.codigo + ' · ' + b.nombre + ' · Zona ' + (ZONAS[b.zona] || b.zona) }));
      item.appendChild(linea('Baja: ' + (b.bajaHora || '—') + ' por ' + (b.bajaPor || '—')));
      if (b.bajaMotivo) { item.appendChild(linea('Motivo: ' + b.bajaMotivo)); }
      if (accion && accion.tipo === 'reactivar' && accion.id === b.id) {
        item.appendChild(formularioMotivo('Reactivar ' + b.codigo + ' · ' + b.nombre + '.', 'Reactivar sede', '/api/v1/mapa/sedes/' + b.id + '/reactivar'));
      } else {
        item.appendChild(boton('Reactivar…', function () { accion = { tipo: 'reactivar', id: b.id }; pintarPanel(); }));
      }
      lista.appendChild(item);
    }
    p.appendChild(lista);
  }

  function pintarPines(p, s) {
    p.appendChild(N('h4', { texto: 'Pines adicionales (otras puertas)' }));
    if (!s.pines.length) { p.appendChild(linea('Esta sede solo tiene su punto principal.')); }
    const lista = N('ol', { clase: 'historial' });
    for (const x of s.pines) {
      const item = N('li');
      item.appendChild(N('strong', { texto: x.nombre + ' · radio ' + x.radioM + ' m' }));
      item.appendChild(linea('A ' + x.distanciaAlPrincipalM.toFixed(1) + ' m del punto principal · ' + coord(x.latitud) + ', ' + coord(x.longitud)));
      item.appendChild(linea('Agregado el ' + x.creadoHora + ' por ' + x.creadoPor));
      if (s.puedoEditar && !edicion && !nuevo) {
        if (accion && accion.tipo === 'pin' && accion.id === x.id) {
          item.appendChild(formularioMotivo('Eliminar el pin «' + x.nombre + '». No se borra de la historia: deja de valer como geocerca.', 'Eliminar pin', '/api/v1/mapa/sedes/' + s.id + '/pines/' + x.id + '/eliminar'));
        } else {
          item.appendChild(boton('Eliminar pin…', function () { accion = { tipo: 'pin', id: x.id }; volverA = null; pintarPanel(); }, 'boton-2 boton-peligro'));
        }
      }
      lista.appendChild(item);
    }
    if (s.pines.length) { p.appendChild(lista); }
    if (nuevo && nuevo.tipo === 'pin') { p.appendChild(formularioPin(s)); }
    else if (s.puedoEditar && !edicion) {
      if (s.pines.length < datos.pinesMax) { p.appendChild(N('div', { clase: 'acciones' }, [boton('Agregar pin…', empezarPin)])); }
      else { p.appendChild(linea('Esta sede ya tiene el máximo de ' + datos.pinesMax + ' pines adicionales.')); }
    }
  }

  // ==================================================================== panel
  function pintarPanel() {
    const p = porId('map-panel');
    CECOM.vaciar(p);
    if (nuevo && nuevo.tipo === 'sede') {
      p.appendChild(N('h3', { texto: 'Nueva sede' }));
      p.appendChild(formularioSede());
      return;
    }
    const s = sede(elegida);
    if (!s) {
      p.appendChild(linea('Pulsa una sede en el mapa, o elígela en la lista, para ver su geocerca y su historial.'));
      pintarSedesDeBaja(p);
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
    } else if (s.puedoEditar && !nuevo) {
      const acc = N('div', { clase: 'acciones' });
      acc.appendChild(boton('Mover punto o cambiar radio…', empezarEdicion, 'boton'));
      if (!s.enOriginal) { acc.appendChild(boton('Volver al punto original…', function () { volverA = 'ORIGINAL'; accion = null; pintarPanel(); })); }
      if (datos.puedoGestionarSedes && !s.conAgentesProgramados) { acc.appendChild(boton('Dar de baja esta sede…', function () { accion = { tipo: 'baja', id: s.id }; volverA = null; pintarPanel(); }, 'boton-2 boton-peligro')); }
      p.appendChild(acc);
      if (datos.puedoGestionarSedes && s.conAgentesProgramados) {
        p.appendChild(linea('Esta sede no se puede dar de baja ahora: tiene agentes en un turno en curso o por empezar. El botón «Dar de baja esta sede…» aparecerá cuando ese turno termine.'));
      }
      if (volverA === 'ORIGINAL') { p.appendChild(formularioVolver(null)); }
      if (accion && accion.tipo === 'baja') {
        p.appendChild(formularioMotivo('Dar de baja ' + s.codigo + ' · ' + s.nombre + '. Dejará de verse en el mapa y en el tablero; su historia se conserva y se puede reactivar.' + (s.turnosFuturos === 1 ? ' OJO: se quitará de la programación su turno futuro.' : (s.turnosFuturos > 1 ? ' OJO: se quitarán de la programación sus ' + s.turnosFuturos + ' turnos futuros.' : '')), 'Dar de baja', '/api/v1/mapa/sedes/' + s.id + '/baja'));
      }
    } else if (datos.puedoEditar && !s.puedoEditar) {
      p.appendChild(linea('Esta sede no es de tu zona: solo puedes verla.'));
    }

    pintarPines(p, s);

    p.appendChild(N('h4', { texto: 'Historial de cambios' }));
    if (historial === null) { p.appendChild(linea('Cargando…')); return; }
    if (!historial.length) { p.appendChild(linea('Sin cambios desde la importación.')); return; }
    const lista = N('ol', { clase: 'historial' });
    for (const h of historial) {
      const item = N('li', { clase: h.esActual ? 'historial-actual' : '' });
      item.appendChild(N('strong', { texto: h.hora + ' · ' + h.usuario }));
      item.appendChild(linea((TIPOS[h.tipo] || h.tipo) + ' · radio ' + h.radioAntes + ' → ' + h.radioNuevo + ' m · punto movido ' + h.movidoM.toFixed(1) + ' m' + (h.esActual ? ' · (vigente)' : '')));
      if (h.motivo) { item.appendChild(linea('Motivo: ' + h.motivo)); }
      if (s.puedoEditar && !edicion && !nuevo && !h.esActual) {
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
      if (!m) { avisar('No reconozco esas coordenadas. Pégalas así: -12.046400, -77.042800', 'aviso-error'); return; }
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

  // ==================================================================== agentes (F2.2)
  function puedeVerAgentes() {
    const yo = ctx.yo();
    return !!yo && yo.permisos.indexOf('TELEMETRIA_VER') >= 0 && yo.permisos.indexOf('MAPA_VER') >= 0;
  }

  function quitarAgentes() {
    if (mapa) { for (const c of capasAgentes) { mapa.removeLayer(c); } }
    capasAgentes = [];
  }

  function metrosAgente(m) { return Math.round(m) + ' m'; }
  function precisionAgente(m) { return m >= SIN_PRECISION_M ? 'desconocida' : '±' + metrosAgente(m); }
  function hayDato(x) { return x !== null && x !== undefined; }
  function nombreAgente(a) { return a.agente + (a.tipo === 'RETEN' ? ' (retén)' : ''); }

  function textoAgente(a, estado) {
    let t = nombreAgente(a) + ' · ' + (a.sede || 'sin puesto asignado') + ' · ' + estado;
    if (hayDato(a.distanciaM)) { t += ' · a ' + metrosAgente(a.distanciaM) + ' del punto'; }
    t += ' · precisión ' + precisionAgente(a.precisionM);
    t += (a.estado === 'SIN_SENAL' || a.estado === 'EN_ESPERA' ? ' · última ubicación hace ' : ' · hace ') + a.minutos + ' min';
    if (!a.simulada && !a.confiable) {
      t += ' · lectura NO confiable: ubicación aproximada' + (a.aproximada ? ' (Wi-Fi o antenas, sin GPS)' : '');
      if (hayDato(a.precisaHaceMin)) { t += ' · sin lectura precisa desde hace ' + a.precisaHaceMin + ' min'; }
    } else if (a.aproximada) { t += ' · ubicación aproximada (Wi-Fi o antenas, sin GPS)'; }
    if (a.reciente) { t += ' · su lectura más nueva (hace ' + a.reciente.minutos + ' min) es imprecisa y no cambia su estado: es el círculo punteado'; }
    return t;
  }

  /* Hallazgo 223: una lectura imprecisa no dice dónde está el agente, solo «por aquí». Se dibuja
     como un círculo punteado tenue del tamaño de su precisión y un aro vacío en el centro (para
     poder pasar el cursor), nunca como punto relleno. Va donde la mandó el celular: no se mueve. */
  function pintarAreaAproximada(lat, lon, precisionM, color, texto) {
    const centro = [lat, lon];
    if (precisionM < CIRCULO_MAXIMO_M) {
      capasAgentes.push(L.circle(centro, {
        pane: 'agentes', radius: precisionM, color: color, weight: 1, opacity: 0.6, dashArray: '4 6', fillColor: color, fillOpacity: 0.05, interactive: false
      }).addTo(mapa));
    }
    const aro = L.circleMarker(centro, {
      pane: 'agentes', radius: 6, color: color, weight: 2, opacity: 0.8, dashArray: '3 3', fillColor: color, fillOpacity: 0, bubblingMouseEvents: false
    }).addTo(mapa);
    aro.bindTooltip(N('span', { texto: texto }), { direction: 'top' });
    capasAgentes.push(aro);
  }

  function pintarAgentes() {
    quitarAgentes();
    const resumen = porId('map-agentes-resumen');
    if (!mapa || !agentes || !porId('map-agentes').checked) {
      for (const id of ['map-agentes-resumen', 'map-sin-ubicacion', 'map-sin-ubicacion-lista']) { porId(id).hidden = true; }
      return;
    }
    const z = porId('map-zona').value;
    const visibles = agentes.agentes.filter(function (a) { return !z || a.zona === z; });
    for (const a of visibles) {
      const e = AGENTE[a.estado] || [a.estado, '#334155'];
      const centro = [a.latitud, a.longitud];
      // Hallazgo 223: si el servidor manda además una lectura más nueva pero imprecisa, va aparte
      // y debajo del punto: solo el área aproximada, en color neutro.
      if (a.reciente) {
        pintarAreaAproximada(a.reciente.latitud, a.reciente.longitud, a.reciente.precisionM, AREA_COLOR,
          nombreAgente(a) + ' · ubicación aproximada ' + precisionAgente(a.reciente.precisionM) + (a.reciente.aproximada ? ' (Wi-Fi o antenas, sin GPS)' : '') + ' · hace ' + a.reciente.minutos + ' min · lectura NO confiable: no cambia su estado (' + e[0] + ')');
      }
      // Una lectura imprecisa nunca es un punto relleno: solo su área, con el color de su estado
      // (neutro, gris de «sin señal» o celeste del retén), nunca rojo ni ámbar.
      if (!a.simulada && !a.confiable) {
        pintarAreaAproximada(a.latitud, a.longitud, a.precisionM, e[1], textoAgente(a, e[0]));
        continue;
      }
      // D247: una ubicación simulada (GPS falso) no dice dónde está el agente. Se pinta distinta
      // (negra con borde rojo, sin círculo de precisión) para que nadie la tome por real.
      // D246: la aproximada (Wi-Fi o antenas, sin GPS) va con borde punteado y relleno claro.
      if (!a.simulada && a.precisionM < CIRCULO_MAXIMO_M) {
        capasAgentes.push(L.circle(centro, {
          pane: 'agentes', radius: a.precisionM, color: e[1], weight: 1, opacity: 0.7, dashArray: a.aproximada ? '4 4' : null, fillColor: e[1], fillOpacity: 0.1, interactive: false
        }).addTo(mapa));
      }
      // Sin propagar el clic al mapa: tocar a un agente nunca mueve una geocerca que se está editando.
      const punto = L.circleMarker(centro, a.simulada
        ? { pane: 'agentes', radius: 8, color: SIMULADA_BORDE, weight: 3, fillColor: SIMULADA_FONDO, fillOpacity: 1, bubblingMouseEvents: false }
        : { pane: 'agentes', radius: 7, color: a.aproximada ? e[1] : '#ffffff', weight: 2, dashArray: a.aproximada ? '3 3' : null, fillColor: e[1], fillOpacity: a.aproximada ? 0.35 : 1, bubblingMouseEvents: false }
      ).addTo(mapa);
      punto.bindTooltip(N('span', { texto: textoAgente(a, a.simulada ? 'UBICACIÓN SIMULADA (GPS falso): no se sabe dónde está' : e[0]) }), { direction: 'top' });
      capasAgentes.push(punto);
    }
    // Hallazgo 283: mientras la lectura falle, esto es lo último que se leyó. La línea empieza
    // diciéndolo (ningún otro aviso se escribe en ese lugar) y los agentes se ven atenuados. No se
    // mueve ni se borra ningún punto; el de una emergencia no se atenúa.
    if (avisoAgentes) { for (const c of capasAgentes) { c.getElement().style.opacity = '0.4'; } }
    resumen.className = avisoAgentes ? 'nota desactualizado' : 'nota';
    let t = (avisoAgentes ? 'SIN CONEXIÓN: lo que ves es de las ' + agentes.hora + ' · ' : '') + 'Agentes del turno en el mapa: ' + visibles.length + (z ? ' en la zona ' + (ZONAS[z] || z) : '');
    const falsas = visibles.filter(function (a) { return a.simulada; }).length;
    if (falsas > 0) { t += ' · ' + falsas + ' con UBICACIÓN SIMULADA (GPS falso)'; }
    // Hallazgo 227: los retenes en espera van aparte. No envían ubicación y eso es lo normal.
    if (agentes.retenesEnEspera > 0) {
      t += ' · ' + (agentes.retenesEnEspera === 1 ? '1 retén en espera (no envía ubicación hasta que lo envían a un puesto; todas las zonas)' : agentes.retenesEnEspera + ' retenes en espera (no envían ubicación hasta que los envían a un puesto; todas las zonas)');
    }
    // Hallazgo 300: quien no vino y ya tiene su puesto cubierto tampoco es alguien a quien llamar.
    if (agentes.puestosCubiertos > 0) {
      t += ' · ' + agentes.puestosCubiertos + (agentes.puestosCubiertos === 1 ? ' titular ausente con su puesto ya cubierto' : ' titulares ausentes con su puesto ya cubierto') + ' (todas las zonas)';
    }
    // D275: quien no tiene celular no envía ubicación. Nunca se dibuja: se cuenta aparte.
    if (agentes.sinCelular > 0) {
      t += ' · ' + (agentes.sinCelular === 1 ? '1 agente sin celular (no envía ubicación; todas las zonas)' : agentes.sinCelular + ' agentes sin celular (no envían ubicación; todas las zonas)');
    }
    resumen.textContent = t + ' · actualizado ' + agentes.hora + ' (hora del servidor).';
    resumen.hidden = false;
    pintarSinUbicacion(z);
  }

  function filaSinUbicacion(a) {
    let t = ' · ' + a.sede + ' (zona ' + (ZONAS[a.zona] || a.zona) + ')';
    if (a.ultimoContacto) { t += ' · último contacto: ' + a.ultimoContacto; }
    if (hayDato(a.minutos)) { t += (a.motivo === 'CONECTADA_SIN_UBICACION' || a.motivo === 'ENVIO_SIN_EMPEZAR' ? ' · se conectó hace ' : ' · lo informó hace ') + a.minutos + ' min'; }
    return N('li', {}, [N('strong', { texto: nombreAgente(a) }), t]);
  }

  /* Hallazgo 300: la línea «N agentes con turno todavía no mandaron su ubicación» es un botón que abre,
     ahí mismo, la lista de quiénes son y por qué. El número y la lista salen de lo mismo, así que
     siempre coinciden. Se vuelve a pintar con cada lectura (30 s) sin cerrarse ni perder el lugar. */
  function pintarSinUbicacion(z) {
    const b = porId('map-sin-ubicacion');
    const lista = porId('map-sin-ubicacion-lista');
    const total = agentes.listaSinUbicacion.length;
    const visibles = agentes.listaSinUbicacion.filter(function (a) { return !z || a.zona === z; });
    const n = visibles.length;
    b.textContent = n + (n === 1 ? ' agente con turno todavía no mandó' : ' agentes con turno todavía no mandaron') + ' su ubicación'
      + (z ? ' en la zona ' + (ZONAS[z] || z) + ' (' + total + ' en todas las zonas)' : ' (todas las zonas)');
    b.setAttribute('aria-expanded', String(listaAbierta));
    // Si se resolvió el último con la lista abierta, no desaparece de golpe: dice que ya no falta nadie.
    b.hidden = total === 0 && !listaAbierta;
    lista.hidden = !listaAbierta;
    if (!listaAbierta) { return; }
    const nueva = N('div');
    if (avisoAgentes) { nueva.appendChild(linea('SIN CONEXIÓN: esta lista es de las ' + agentes.hora + '.', 'nota desactualizado')); }
    if (z) { nueva.appendChild(linea('Solo la zona ' + (ZONAS[z] || z) + ': ' + n + ' de ' + total + '.')); }
    if (n === 0) { nueva.appendChild(linea('Ya no falta la ubicación de ningún agente con turno' + (z ? ' de esta zona.' : '.'))); }
    let motivo = null;
    let ul = null;
    for (const a of visibles) {
      if (a.motivo !== motivo) {
        motivo = a.motivo;
        const m = SIN_UBICACION[motivo] || ['No se sabe por qué', 'Llámalo para confirmar que está en su puesto.'];
        const cuantos = visibles.filter(function (x) { return x.motivo === a.motivo; }).length;
        nueva.appendChild(N('h3', { texto: m[0] + ' (' + cuantos + ')' }));
        nueva.appendChild(linea('Qué hacer: ' + m[1], 'nota resaltada'));
        ul = N('ul');
        nueva.appendChild(ul);
      }
      ul.appendChild(filaSinUbicacion(a));
    }
    // Si nada cambió no se toca: quien está leyendo o copiando un nombre no pierde el lugar.
    if (nueva.textContent === lista.textContent) { return; }
    const lugar = lista.scrollTop;
    CECOM.vaciar(lista);
    while (nueva.firstChild) { lista.appendChild(nueva.firstChild); }
    lista.scrollTop = lugar;
  }

  async function cargarAgentes() {
    if (!mapa || !puedeVerAgentes() || !porId('map-agentes').checked) {
      agentes = null;
      pintarAgentes();
      return;
    }
    let r;
    try {
      r = await ctx.pedir('GET', '/api/v1/mapa/agentes');
    } catch (e) {
      if (e && e.message === 'sin sesion') { return; }
      r = { bien: false, estado: 0, datos: null }; // sin conexión con el servidor
    }
    if (!r.bien) {
      if (!avisoAgentes) {
        const porDefecto = r.estado === 0
          ? 'No hay conexión con el servidor: no se pudo leer la ubicación de los agentes. Se reintenta solo cada 30 s.'
          : 'No se pudo leer la ubicación de los agentes (código ' + r.estado + '). Se reintenta solo cada 30 s.';
        avisar(mensaje(r, porDefecto), 'aviso-error');
      }
      avisoAgentes = true;
      pintarAgentes(); // los mismos puntos, marcados como viejos (hallazgo 283)
      return;
    }
    // Si el error anterior ya pasó, el aviso rojo se quita solo (antes se quedaba pegado).
    if (avisoAgentes) { avisar(''); }
    avisoAgentes = false;
    agentes = r.datos;
    pintarAgentes();
  }

  // ==================================================================== emergencia (F2.4)
  /* La barra roja pide ver dónde está el agente de una emergencia (D204). */
  function verEmergencia(lat, lon, precision, texto) {
    puntoEmergencia = { lat: lat, lon: lon, precision: precision, texto: texto };
  }

  function pintarEmergencia() {
    if (mapa) { for (const c of capasEmergencia) { mapa.removeLayer(c); } }
    capasEmergencia = [];
    if (!mapa || !puntoEmergencia) { return; }
    const p = puntoEmergencia;
    const centro = [p.lat, p.lon];
    if (p.precision < CIRCULO_MAXIMO_M) {
      capasEmergencia.push(L.circle(centro, {
        pane: 'agentes', radius: p.precision, color: '#dc2626', weight: 2, opacity: 0.9, fillColor: '#dc2626', fillOpacity: 0.15, interactive: false
      }).addTo(mapa));
    }
    const marca = L.circleMarker(centro, {
      pane: 'agentes', radius: 10, color: '#ffffff', weight: 3, fillColor: '#dc2626', fillOpacity: 1, bubblingMouseEvents: false
    }).addTo(mapa);
    marca.bindTooltip(N('span', { texto: p.texto }), { direction: 'top', permanent: true });
    capasEmergencia.push(marca);
    mapa.setView(centro, Math.max(mapa.getZoom(), 17));
  }

  // ==================================================================== arranque
  function iniciar(contexto) {
    ctx = contexto;
    porId('map-nueva').addEventListener('click', empezarSede);
    porId('map-zona').addEventListener('change', function () {
      if (edicion) { cancelarEdicion(); }
      quitarNuevo();
      elegida = null; historial = null; volverA = null; accion = null;
      pintarSelector(); pintarCapas(); encuadrar(); pintarPanel(); pintarAgentes();
    });
    porId('map-agentes').addEventListener('change', cargarAgentes);
    porId('map-sin-ubicacion').addEventListener('click', function () { listaAbierta = !listaAbierta; pintarSinUbicacion(porId('map-zona').value); });
    porId('map-sede').addEventListener('change', function () {
      const v = porId('map-sede').value;
      if (v) { elegir(Number(v), true); }
    });
    porId('map-todas').addEventListener('click', encuadrar);
  }

  /* Importar sedes desde Excel (D138): solo lo ve quien puede (el servidor decide igual). */
  function pintarImportar() {
    const c = porId('map-importar');
    CECOM.vaciar(c);
    IMPORTAR.enMapa(c, avisar, async function () { await cargar(false); pintarImportar(); });
  }

  function mostrar(vista) {
    if (temporizador) { window.clearInterval(temporizador); temporizador = null; }
    if (vista !== 'mapa') { puntoEmergencia = null; pintarEmergencia(); return; }
    porId('map-zona-campo').hidden = false; /* D134: todos ven todas las zonas y pueden filtrar */
    const conAgentes = puedeVerAgentes();
    porId('map-agentes-campo').hidden = !conAgentes;
    porId('map-agentes-leyenda').hidden = !conAgentes;
    pintarImportar();
    crearMapa();
    if (mapa) {
      // El mapa se creó con la pestaña oculta: hay que avisarle su tamaño real.
      setTimeout(function () { mapa.invalidateSize(); }, 0);
    }
    cargar(!!datos || !!puntoEmergencia).then(pintarEmergencia).catch(function () { /* el aviso ya se mostró */ });
    if (conAgentes) {
      cargarAgentes();
      temporizador = window.setInterval(cargarAgentes, AGENTES_CADA_MS);
    }
  }

  return { iniciar: iniciar, mostrar: mostrar, verEmergencia: verEmergencia };
})();
