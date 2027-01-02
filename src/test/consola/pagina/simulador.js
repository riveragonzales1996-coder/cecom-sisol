'use strict';
/* Servidor simulado para las pruebas de la consola (D282). Reemplaza a «fetch» solo en las rutas
   /api/ y contesta como el sistema real (ServicioProgramacion.java), con datos inventados: ninguna
   persona, DNI ni celular es real, porque el repositorio es público. Sigue las reglas básicas del
   servidor: el tope de agentes de cada sede por turno, que los días pasados y los turnos que ya
   empezaron no se cambian, y los feriados. También simula la red lenta (retener las respuestas
   hasta soltarlas, o una demora fija) y la falta de red («fetch» falla como en un navegador sin
   conexión).

   Lo usan las pruebas (semana.spec.js) y sirve para probar a mano: con «node servidor.js», abrir
   http://127.0.0.1:4173/pruebas/semana.html y, en la consola del navegador, usar por ejemplo
   SIMULADOR.retener('GET'), SIMULADOR.soltar() o SIMULADOR.sinRed(true).

   Rutas que contesta: GET /api/v1/programacion/semana?desde=, GET /api/v1/programacion/descanseros?fecha=,
   POST /api/v1/programacion/dia y POST /api/v1/programacion/semana/persona (y la ficha CSRF).
   Lo que no está aquí no se simula: la actividad de un turno (relevo, solicitud, retén en camino),
   la bitácora, las ausencias de varios días ni «Programar la semana automáticamente…». */
const SIMULADOR = (function () {
  const fetchReal = window.fetch.bind(window);
  const FICHA = 'ficha-de-prueba';
  const NOMBRE_DIA = ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'];
  const NOMBRE_ZONA = { NORTE: 'Norte', SUR: 'Sur', ESTE: 'Este', CENTRO: 'Centro' };
  const TRABAJO = ['DIURNO', 'NOCTURNO', 'RETEN_DIURNO', 'RETEN_NOCTURNO'];
  const LIBRES = ['DESCANSO', 'PERMISO', 'DESCANSO_MEDICO', 'VACACIONES', 'FERIADO'];
  const LETRA_LIBRE = { DESCANSO: 'X', PERMISO: 'P', DESCANSO_MEDICO: 'M', VACACIONES: 'V', FERIADO: 'F' };
  const YA_ASI = 'Ese día ya está programado así.';
  const YA_SIN = 'Ese día ya está sin programar.';
  const DIAS_ADELANTE = 62;
  // Horario de los turnos (D219) en minutos del día, y la ventana de relevo (10 minutos antes).
  const DIA = 7 * 60;
  const NOCHE = 19 * 60;
  const VENTANA = 10;

  // ================================================================== los datos inventados
  /* La semana de prueba empieza el lunes 01/03/2027 y «hoy» es el miércoles 03/03/2027 a las 10:00
     (hora de Lima): el lunes y el martes ya pasaron y el turno de día de hoy ya empezó. El viernes
     05/03 es un feriado inventado. Cada persona tiene su semana escrita en corto: «D1» es turno de
     día en la sede 1, «N2» de noche en la sede 2, «X» descanso, «» sin programar y «N1>2» de noche
     en la sede 1 cubriendo a la persona 2. */
  const LUNES = '2027-03-01';
  const SEMANA = {
    1: ['D1', 'D1', 'D1', 'D1', 'D1', 'D1', 'X'],
    2: ['N1', 'N1', 'N1', 'N1', 'N1', 'X', 'N1'],
    3: ['X', 'D2', 'D2', 'D2', 'D2', 'D2', 'D2'],
    4: ['D2', 'X', 'D2', 'D2', 'D2', 'D2', ''],
    5: ['N2', 'N2', 'X', 'N2', 'N2', 'N2', 'N2'],
    6: ['', '', '', '', '', 'N1>2', 'X'],
    7: ['X', '', '', '', '', '', '']
  };

  function datosIniciales() {
    const datos = {
      ahora: '2027-03-03T10:00',
      feriados: { '2027-03-05': 'Feriado inventado' },
      sedes: [
        { id: 1, codigo: 'S01', nombre: 'SEDE NORTE DE PRUEBA', zona: 'NORTE', diurno: 1, nocturno: 1 },
        { id: 2, codigo: 'S02', nombre: 'SEDE SUR DE PRUEBA', zona: 'SUR', diurno: 2, nocturno: 1 }
      ],
      // Nombres inventados, como los guarda el sistema: «APELLIDOS, Nombres».
      personas: [
        { id: 1, nombre: 'ALFA INVENTADA, Ana', tipo: 'TITULAR', sedeId: 1, turno: 'DIURNO', zona: 'NORTE', descansos: [7] },
        { id: 2, nombre: 'BRAVO INVENTADO, Bruno', tipo: 'TITULAR', sedeId: 1, turno: 'NOCTURNO', zona: 'NORTE', descansos: [6] },
        { id: 3, nombre: 'CHARLIE INVENTADA, Carla', tipo: 'TITULAR', sedeId: 2, turno: 'DIURNO', zona: 'SUR', descansos: [1] },
        { id: 4, nombre: 'DELTA INVENTADO, Darío', tipo: 'TITULAR', sedeId: 2, turno: 'DIURNO', zona: 'SUR', descansos: [2] },
        { id: 5, nombre: 'ECO INVENTADA, Elena', tipo: 'TITULAR', sedeId: 2, turno: 'NOCTURNO', zona: 'SUR', descansos: [3] },
        { id: 6, nombre: 'GOLF INVENTADO, Gabriel', tipo: 'DESCANSERO', sedeId: null, turno: null, zona: 'NORTE', descansos: [7] },
        { id: 7, nombre: 'HOTEL INVENTADA, Hilda', tipo: 'DESCANSERO', sedeId: null, turno: null, zona: 'SUR', descansos: [1] }
      ],
      turnos: [],
      libres: [],
      siguiente: 1
    };
    Object.keys(SEMANA).forEach(function (id) {
      SEMANA[id].forEach(function (codigo, i) {
        const fecha = mas(LUNES, i);
        if (!codigo) { return; }
        if (codigo === 'X') { datos.libres.push({ agenteId: Number(id), fecha: fecha, tipo: 'DESCANSO' }); return; }
        const m = /^([DN])(\d)(?:>(\d+))?$/.exec(codigo);
        datos.turnos.push({ id: datos.siguiente++, agenteId: Number(id), tipo: 'TITULAR', sedeId: Number(m[2]), fecha: fecha,
          turno: m[1] === 'D' ? 'DIURNO' : 'NOCTURNO', cubreA: m[3] ? Number(m[3]) : null, motivo: null });
      });
    });
    return datos;
  }

  let estado = datosIniciales();
  let permisos = ['ASIGNACIONES_EDITAR'];

  // ================================================================== fechas y horas
  function partes(iso) { return iso.split('-').map(Number); }
  function mas(iso, n) { const p = partes(iso); return new Date(Date.UTC(p[0], p[1] - 1, p[2] + n)).toISOString().slice(0, 10); }
  function diaDeLaSemana(iso) { const p = partes(iso); return (new Date(Date.UTC(p[0], p[1] - 1, p[2])).getUTCDay() + 6) % 7; }
  function lunesDe(iso) { return mas(iso, -diaDeLaSemana(iso)); }
  function corta(iso) { const p = iso.split('-'); return p[2] + '/' + p[1] + '/' + p[0]; }
  function diaTexto(iso) { return NOMBRE_DIA[diaDeLaSemana(iso)] + ' ' + corta(iso); }
  /* Minutos desde 1970 de una hora de Lima: alcanzan para comparar (todas están en la misma zona). */
  function minutos(iso, delDia) { const p = partes(iso); return Date.UTC(p[0], p[1] - 1, p[2]) / 60000 + delDia; }
  function ahora() { const t = estado.ahora.split('T'); const h = t[1].split(':').map(Number); return minutos(t[0], h[0] * 60 + h[1]); }
  function hoy() { return estado.ahora.slice(0, 10); }
  function inicio(fecha, turno) { return minutos(fecha, turno === 'NOCTURNO' ? NOCHE : DIA); }
  function fin(fecha, turno) { return turno === 'NOCTURNO' ? minutos(fecha, 24 * 60 + DIA) : minutos(fecha, NOCHE); }
  /* ¿Ya se abrió la ventana de relevo de ese turno? ¿Ya terminó? (como en ServicioProgramacion) */
  function abierto(fecha, turno) { return ahora() >= inicio(fecha, turno) - VENTANA; }
  function terminado(fecha, turno) { return ahora() >= fin(fecha, turno); }

  // ================================================================== ayudas
  function error(estadoHttp, mensaje) { const e = new Error(mensaje); e.estadoHttp = estadoHttp; return e; }
  function persona(id) { return estado.personas.find(function (p) { return p.id === id; }) || null; }
  function sede(id) { return estado.sedes.find(function (s) { return s.id === id; }) || null; }
  function sedeTexto(s) { return s.codigo + ' · ' + s.nombre; }
  function pide(s, turno) { return turno === 'NOCTURNO' ? s.nocturno : s.diurno; }
  function agentes(n) { return n === 1 ? '1 agente' : n + ' agentes'; }
  function turnoTexto(turno) { return turno === 'NOCTURNO' ? 'noche' : 'día'; }
  function porNombre(a, b) { return a.nombre.localeCompare(b.nombre, 'es') || a.id - b.id; }
  function personas() { return estado.personas.slice().sort(porNombre); }
  function turnosDe(agenteId, fecha) {
    return estado.turnos.filter(function (t) { return t.agenteId === agenteId && t.fecha === fecha; })
      .sort(function (a, b) { return inicio(a.fecha, a.turno) - inicio(b.fecha, b.turno); });
  }
  function libreDe(agenteId, fecha) { return estado.libres.find(function (l) { return l.agenteId === agenteId && l.fecha === fecha; }) || null; }
  function ocupadas(sedeId, fecha, turno) {
    return estado.turnos.filter(function (t) { return t.tipo === 'TITULAR' && t.sedeId === sedeId && t.fecha === fecha && t.turno === turno; }).length;
  }
  function libreTexto(tipo) { return { DESCANSO: 'Descanso', VACACIONES: 'Vacaciones', FERIADO: 'Feriado libre' }[tipo] || 'Permiso o descanso médico'; }
  function libreExacto(tipo) { return { PERMISO: 'Permiso', DESCANSO_MEDICO: 'Descanso médico' }[tipo] || libreTexto(tipo); }
  function sinDetalle(tipo) { return tipo === 'PERMISO' || tipo === 'DESCANSO_MEDICO' ? 'PERMISO_O_MEDICO' : tipo; }
  function corto(t) {
    const letra = (t.tipo === 'RETEN' ? 'R' : '') + (t.turno === 'NOCTURNO' ? 'N' : 'D');
    return t.tipo === 'RETEN' ? letra : letra + ' · ' + sede(t.sedeId).codigo;
  }
  function describir(t, p) {
    return t.tipo === 'RETEN' ? 'Retén de ' + turnoTexto(t.turno) + ' (zona ' + NOMBRE_ZONA[p.zona] + ')' : 'Turno de ' + turnoTexto(t.turno) + ' en ' + sedeTexto(sede(t.sedeId));
  }
  function edita() { return permisos.indexOf('ASIGNACIONES_EDITAR') >= 0; }
  function exigirVer() { if (!edita() && permisos.indexOf('PROGRAMACION_VER') < 0) { throw error(403, 'No tienes permiso para ver la programación.'); } }
  function exigirEditar() { if (!edita()) { throw error(403, 'No tienes permiso para cambiar la programación.'); } }

  function fecha(texto) {
    const t = String(texto === null || texto === undefined ? '' : texto).trim();
    if (!/^\d{4}-\d{2}-\d{2}$/.test(t) || mas(t, 0) !== t || t < '2020-01-01' || t > '2100-12-31') { throw error(400, 'Elige una fecha válida.'); }
    return t;
  }
  /* De hoy a 62 días adelante; de madrugada vale también «ayer» para el turno de noche que sigue. */
  function fechaProgramable(texto, nocturno) {
    const f = fecha(texto);
    const anocheEnCurso = nocturno && f === mas(hoy(), -1) && !terminado(f, 'NOCTURNO');
    if (f < hoy() && !anocheEnCurso) { throw error(400, 'Ese día ya pasó: su asistencia se corrige en el tareo, no en la programación.'); }
    if (f > mas(hoy(), DIAS_ADELANTE)) { throw error(400, 'Hoy solo se programa hasta el ' + diaTexto(mas(hoy(), DIAS_ADELANTE)).toLowerCase() + ' (' + DIAS_ADELANTE + ' días adelante).'); }
    return f;
  }
  function tipoValido(tipo) { return TRABAJO.indexOf(tipo) >= 0 || LIBRES.indexOf(tipo) >= 0 || tipo === 'SIN_PROGRAMAR'; }

  /* Todo o nada, como una transacción de la base: si algo falla, los datos quedan como estaban. */
  function transaccion(hacer) {
    const antes = estado;
    estado = structuredClone(antes);
    try { return hacer(); } catch (e) { estado = antes; throw e; }
  }

  /* Lo que identifica lo que esa persona tiene ese día: si cambia, cambia la huella (D287). */
  function huella(agenteId, f) {
    const l = libreDe(agenteId, f);
    return (l ? l.tipo : '') + turnosDe(agenteId, f).map(function (t) { return '|' + [t.tipo, t.turno, t.sedeId, t.cubreA, t.motivo].join(':'); }).join('');
  }

  // ================================================================== ver la semana
  function semana(desde) {
    exigirVer();
    const puede = edita();
    const lunes = lunesDe(desde ? fecha(desde) : hoy());
    const dias = [];
    for (let i = 0; i < 7; i++) { const f = mas(lunes, i); dias.push({ fecha: f, feriado: estado.feriados[f] || null, pasado: f < hoy() }); }
    let sinProgramar = 0;
    const filas = personas().map(function (p) {
      const celdas = dias.map(function (d) {
        const f = d.fecha;
        const suyos = turnosDe(p.id, f);
        const t = suyos[0];
        const l = libreDe(p.id, f);
        // Un día sin turno se puede programar mientras quede algún turno suyo sin terminar.
        const enPlazo = f <= mas(hoy(), DIAS_ADELANTE);
        const libreEditable = enPlazo && !terminado(f, 'NOCTURNO');
        if (t) {
          const reten = t.tipo === 'RETEN';
          const cubierto = t.cubreA ? persona(t.cubreA) : null;
          const otros = suyos.slice(1);
          return { tipo: reten ? 'RETEN_' + t.turno : t.turno, sedeId: t.sedeId, sede: t.sedeId ? sedeTexto(sede(t.sedeId)) : null,
            otraSede: !reten && p.sedeId !== null && p.sedeId !== t.sedeId, cubreA: t.cubreA, cubreANombre: cubierto ? cubierto.nombre : null,
            motivo: puede ? t.motivo : null, feriadoTrabajado: !!estado.feriados[f], editable: puede && enPlazo && !abierto(f, t.turno),
            ademas: otros.length ? otros.map(corto).join(' + ') : null,
            ademasTitulo: otros.length ? otros.map(function (x) { return describir(x, p); }).join(' + ') : null };
        }
        if (l) {
          return { tipo: puede ? l.tipo : sinDetalle(l.tipo), sedeId: null, sede: null, otraSede: false, cubreA: null, cubreANombre: null,
            motivo: null, feriadoTrabajado: false, editable: puede && libreEditable, ademas: null, ademasTitulo: null };
        }
        if (f >= hoy() && p.tipo === 'TITULAR' && p.sedeId !== null) { sinProgramar++; }
        return { tipo: null, sedeId: null, sede: null, otraSede: false, cubreA: null, cubreANombre: null, motivo: null,
          feriadoTrabajado: false, editable: puede && libreEditable, ademas: null, ademasTitulo: null };
      });
      return { id: p.id, nombre: p.nombre, tipo: p.tipo, sedeId: p.sedeId, turno: p.turno, zona: p.zona, descansos: p.descansos.slice(), dias: celdas,
        huellas: puede ? dias.map(function (d) { return huella(p.id, d.fecha); }) : null };
    });
    const sedes = estado.sedes.map(function (s) {
      function programados(turno) { return dias.map(function (d) { return ocupadas(s.id, d.fecha, turno); }); }
      return { id: s.id, codigo: s.codigo, nombre: s.nombre, zona: s.zona, diurno: s.diurno, nocturno: s.nocturno,
        programadosDiurno: programados('DIURNO'), programadosNocturno: programados('NOCTURNO') };
    });
    return { lunes: lunes, domingo: mas(lunes, 6), hoy: hoy(), dias: dias, sedes: sedes, filas: filas, sinProgramar: sinProgramar, ultimoDia: mas(hoy(), DIAS_ADELANTE) };
  }

  // ================================================================== cambiar un día
  function cambiarDia(d) {
    exigirEditar();
    if (!d || d.agenteId === null || d.agenteId === undefined) { throw error(400, 'Elige a la persona.'); }
    const p = persona(Number(d.agenteId));
    if (!p) { throw error(404, 'Ese agente no existe o está dado de baja.'); }
    const tipo = d.tipo || '';
    const f = fechaProgramable(d.fecha, /NOCTURNO$/.test(tipo));
    if (!tipoValido(tipo)) { throw error(400, 'Elige qué tendrá esa persona ese día.'); }
    return aplicar(p, f, tipo, d.sedeId === null || d.sedeId === undefined ? null : Number(d.sedeId), d.motivo, d.cubreA === null || d.cubreA === undefined ? null : Number(d.cubreA));
  }

  /* Varios días de una misma semana de una persona (D278): todos o ninguno; un día que ya estaba
     así no cuenta como error. */
  function cambiarSemana(d) {
    exigirEditar();
    if (!d || d.agenteId === null || d.agenteId === undefined) { throw error(400, 'Elige a la persona.'); }
    if (!d.dias || !d.dias.length) { throw error(400, 'No cambiaste ningún día.'); }
    if (d.dias.length > 7) { throw error(400, 'Se guarda una semana a la vez: como máximo 7 días.'); }
    const p = persona(Number(d.agenteId));
    if (!p) { throw error(404, 'Ese agente no existe o está dado de baja.'); }
    const porDia = {};
    let lunes = null;
    for (const x of d.dias) {
      if (!x) { throw error(400, 'Falta un día.'); }
      const tipo = x.tipo || '';
      const f = fecha(x.fecha);
      if (lunes === null) { lunes = lunesDe(f); } else if (lunes !== lunesDe(f)) { throw error(400, 'Los días deben ser de una misma semana.'); }
      if (porDia[f]) { throw error(400, 'El ' + diaTexto(f) + ' viene dos veces.'); }
      porDia[f] = x;
      try { fechaProgramable(x.fecha, /NOCTURNO$/.test(tipo)); } catch (e) { throw enElDia(f, e); }
      if (!tipoValido(tipo)) { throw error(400, 'Elige qué tendrá esa persona el ' + diaTexto(f) + '.'); }
    }
    const cambios = [];
    let iguales = 0;
    for (const f of Object.keys(porDia).sort()) {
      const x = porDia[f];
      let hecho;
      try {
        hecho = aplicar(p, f, x.tipo, x.sedeId === null || x.sedeId === undefined ? null : Number(x.sedeId), x.motivo, null, x.huella);
      } catch (e) {
        if (e.message === YA_ASI || e.message === YA_SIN) { iguales++; continue; }
        throw enElDia(f, e);
      }
      const prefijo = p.nombre + ' · ';
      cambios.push(hecho.indexOf(prefijo) === 0 ? hecho.slice(prefijo.length) : hecho);
    }
    if (!cambios.length) { throw error(400, 'Esos días ya están así.'); }
    let m = p.nombre + ': ' + (cambios.length === 1 ? 'se cambió 1 día.' : 'se cambiaron ' + cambios.length + ' días.');
    if (iguales > 0) { m += iguales === 1 ? ' 1 ya estaba así.' : ' ' + iguales + ' ya estaban así.'; }
    return { mensaje: m, cambios: cambios };
  }

  /* Si ese día cambió desde que se abrió «Editar su semana», no se guarda (D287). */
  function exigirSinCambios(p, f, antes) {
    if (antes === null || antes === undefined || antes === huella(p.id, f)) { return; }
    const l = libreDe(p.id, f);
    const suyos = turnosDe(p.id, f);
    const tiene = suyos.length ? suyos.map(function (t) { return describir(t, p); }).join(' + ') : (l ? libreExacto(l.tipo) : 'Sin programar');
    throw error(409, 'Ese día cambió mientras lo editabas; ahora tiene: ' + tiene + '.');
  }

  function enElDia(f, e) { return e.estadoHttp ? error(e.estadoHttp, diaTexto(f) + ': ' + e.message + ' No se guardó ningún día.') : e; }

  /* El cambio de un día ya revisado en lo básico; devuelve el mensaje para la pantalla. */
  function aplicar(p, f, tipo, sedePedida, motivoTexto, cubrePedido, huellaPedida) {
    const actuales = turnosDe(p.id, f);
    const libre = libreDe(p.id, f);
    let ahoraTexto;
    let aviso = '';
    if (TRABAJO.indexOf(tipo) >= 0) {
      const reten = tipo.indexOf('RETEN_') === 0;
      const turno = reten ? tipo.slice('RETEN_'.length) : tipo;
      let s = null;
      let motivo = null;
      let cubre = null;
      if (!reten) {
        const sedeId = sedePedida !== null ? sedePedida : p.sedeId;
        if (sedeId === null) { throw error(400, 'Elige la sede donde trabajará ese día.'); }
        s = sede(sedeId);
        if (!s) { throw error(400, 'Esa sede no existe o está dada de baja.'); }
        if (p.tipo === 'TITULAR' && p.sedeId !== null && p.sedeId !== s.id) {
          // Cambio de sede programado (D43): siempre con un motivo breve.
          motivo = String(motivoTexto || '').trim().slice(0, 300);
          if (Array.from(motivo).length < 10) { throw error(400, 'Ese día trabajará en otra sede: escribe el motivo del cambio (mínimo 10 letras).'); }
        }
      }
      if (actuales.length === 1) {
        const t = actuales[0];
        const mismoTipo = reten === (t.tipo === 'RETEN') && t.turno === turno;
        const mismaSede = reten || t.sedeId === s.id;
        if (mismoTipo && mismaSede && (t.motivo || null) === (motivo || null) && (cubrePedido === null || t.cubreA === cubrePedido)) { throw error(400, YA_ASI); }
      }
      exigirSinCambios(p, f, huellaPedida);
      if (terminado(f, turno)) { throw error(409, 'Ese turno ya terminó: ya no se programa.'); }
      if (abierto(f, turno)) { aviso = ' Ese turno ya empezó: aparecerá como pendiente en «Sedes y relevos» hasta que llegue.'; }
      quitarTurnos(actuales, f);
      if (libre) { quitarLibre(p.id, f); }
      if (!reten) {
        const n = pide(s, turno);
        if (ocupadas(s.id, f, turno) >= n) {
          throw error(409, sedeTexto(s) + ' pide ' + agentes(n) + ' en el turno de ' + turnoTexto(turno) + (n === 1 ? ' y ya lo tiene programado el ' : ' y ya los tiene programados el ')
            + corta(f) + '. Libera un puesto ese día o cambia el número en «Agentes por sede».');
        }
        cubre = aQuienCubre(p, s, f, turno, cubrePedido);
        // Si esta persona vuelve a su propio puesto, quien la cubría deja de ser su reemplazo.
        if (p.sedeId === s.id && turno === p.turno) {
          estado.turnos.forEach(function (t) { if (t.cubreA === p.id && t.fecha === f) { t.cubreA = null; } });
        }
      }
      estado.turnos.push({ id: estado.siguiente++, agenteId: p.id, tipo: reten ? 'RETEN' : 'TITULAR', sedeId: reten ? null : s.id, fecha: f, turno: turno, cubreA: cubre, motivo: motivo });
      ahoraTexto = reten ? 'Retén de ' + turnoTexto(turno) + ' (zona ' + NOMBRE_ZONA[p.zona] + ')' : 'Turno de ' + turnoTexto(turno) + ' en ' + sedeTexto(s);
      if (cubre !== null) { const c = persona(cubre); aviso = ' Cubre a ' + (c ? c.nombre : 'otro agente') + '.' + aviso; }
    } else if (LIBRES.indexOf(tipo) >= 0) {
      if (libre && libre.tipo === tipo && !actuales.length) { throw error(400, YA_ASI); }
      exigirSinCambios(p, f, huellaPedida);
      if (abierto(f, 'NOCTURNO')) { throw error(409, 'Ese día ya está terminando: su asistencia se corrige en el tareo, no en la programación.'); }
      if (tipo === 'FERIADO' && !estado.feriados[f]) { throw error(400, 'El ' + corta(f) + ' no está en la lista de feriados. Agrégalo primero en «Feriados».'); }
      quitarTurnos(actuales, f);
      if (libre) { quitarLibre(p.id, f); }
      estado.libres.push({ agenteId: p.id, fecha: f, tipo: tipo });
      ahoraTexto = libreTexto(tipo);
      if (p.tipo === 'TITULAR' && p.sedeId !== null && actuales.length) { aviso = ' Su puesto queda libre ese día: puedes cubrirlo en «Descanseros».'; }
    } else {
      if (!actuales.length && !libre) { throw error(400, YA_SIN); }
      exigirSinCambios(p, f, huellaPedida);
      if (!actuales.length && abierto(f, 'NOCTURNO')) { throw error(409, 'Ese día ya está terminando: su asistencia se corrige en el tareo, no en la programación.'); }
      quitarTurnos(actuales, f);
      if (libre) { quitarLibre(p.id, f); }
      ahoraTexto = 'Sin programar';
    }
    return p.nombre + ' · ' + corta(f) + ': ' + (LIBRES.indexOf(tipo) >= 0 ? libreExacto(tipo) : ahoraTexto) + '.' + aviso;
  }

  /* Quita los turnos de ese día; ninguno puede haber empezado. */
  function quitarTurnos(actuales, f) {
    for (const t of actuales) {
      if (abierto(f, t.turno)) {
        throw error(409, 'El turno que tenía ese día ya empezó o está por empezar: ya no se cambia desde la programación. Lo que pase ahora se resuelve en «Sedes y relevos».');
      }
    }
    estado.turnos = estado.turnos.filter(function (t) { return actuales.indexOf(t) < 0; });
  }
  function quitarLibre(agenteId, f) { estado.libres = estado.libres.filter(function (l) { return !(l.agenteId === agenteId && l.fecha === f); }); }

  /* A qué titular cubre quien trabaja en un puesto que no es el suyo (o null: una plaza sin titular). */
  function aQuienCubre(p, s, f, turno, pedido) {
    if (p.sedeId === s.id && turno === p.turno) { return null; }
    const delDia = estado.turnos.filter(function (t) { return t.fecha === f; });
    const ausentes = [];
    for (const t of personas()) {
      if (t.id === p.id || t.tipo !== 'TITULAR' || t.sedeId !== s.id || t.turno !== turno) { continue; }
      let trabajaAhi = false;
      let cubierto = false;
      let programado = !!libreDe(t.id, f);
      for (const x of delDia) {
        if (x.agenteId === t.id) { programado = true; if (x.sedeId === s.id && x.turno === turno) { trabajaAhi = true; } }
        if (x.cubreA === t.id) { cubierto = true; }
      }
      if (programado && !trabajaAhi && !cubierto) { ausentes.push(t.id); }
    }
    if (pedido !== null) {
      if (ausentes.indexOf(pedido) < 0) { throw error(409, 'Ese puesto ya no está libre o ya tiene quien lo cubra. Actualiza la pantalla.'); }
      return pedido;
    }
    return ausentes.length ? ausentes[0] : null;
  }

  // ================================================================== descanseros
  /* Los puestos que quedan libres un día y quién los cubre, y los descanseros disponibles. */
  function descanseros(fechaTexto) {
    exigirVer();
    const f = fechaTexto ? fecha(fechaTexto) : hoy();
    const lista = personas();
    const delDia = estado.turnos.filter(function (t) { return t.fecha === f; });
    const turnoDe = {};
    const cubreA = {};
    for (const t of delDia) {
      if (!(t.agenteId in turnoDe)) { turnoDe[t.agenteId] = t; }
      if (t.cubreA !== null) { cubreA[t.cubreA] = t; }
    }
    const libreDelDia = {};
    for (const l of estado.libres) { if (l.fecha === f) { libreDelDia[l.agenteId] = l; } }
    const puestos = [];
    let libres = 0;
    let cubiertos = 0;
    let sinProgramar = 0;
    for (const s of estado.sedes) {
      for (const turno of ['DIURNO', 'NOCTURNO']) {
        const enPlazo = f <= mas(hoy(), DIAS_ADELANTE);
        const editable = enPlazo && !terminado(f, turno);
        const puedeQuitar = enPlazo && !abierto(f, turno);
        function puesto(titular, ausencia, quienCubre) {
          return { sedeId: s.id, sede: sedeTexto(s), zona: s.zona, turno: turno, titularId: titular ? titular.id : null, titular: titular ? titular.nombre : null,
            ausencia: ausencia, cubreId: quienCubre ? quienCubre.id : null, cubre: quienCubre ? quienCubre.nombre : null, editable: editable, puedeQuitar: puedeQuitar };
        }
        let trabajando = 0;
        const sinTitular = [];
        for (const t of delDia) {
          if (t.tipo !== 'TITULAR' || t.sedeId !== s.id || t.turno !== turno) { continue; }
          trabajando++;
          const q = persona(t.agenteId);
          const enSuPuesto = q && q.sedeId === s.id && q.turno === turno;
          if (!enSuPuesto && t.cubreA === null) { sinTitular.push(t); }
        }
        let ausentesSinCubrir = 0;
        let pendientes = 0;
        for (const p of lista) {
          if (p.tipo !== 'TITULAR' || p.sedeId !== s.id || p.turno !== turno) { continue; }
          const t = turnoDe[p.id];
          const l = libreDelDia[p.id];
          if (t && t.sedeId === s.id && t.turno === turno) { continue; }   // trabaja en su puesto
          if (!t && !l) { pendientes++; continue; }                         // todavía sin programar ese día
          const c = cubreA[p.id];
          if (c) { cubiertos++; } else { ausentesSinCubrir++; libres++; }
          puestos.push(puesto(p, l ? libreExacto(l.tipo) : 'Trabaja en otro puesto ese día', c ? persona(c.agenteId) : null));
        }
        sinProgramar += pendientes;
        // Plazas sin titular: las que alguien ya cubre y las que siguen vacías.
        for (const t of sinTitular) { cubiertos++; puestos.push(puesto(null, 'Plaza sin titular', persona(t.agenteId))); }
        const vacias = pide(s, turno) - trabajando - pendientes - ausentesSinCubrir;
        for (let i = 0; i < vacias; i++) { libres++; puestos.push(puesto(null, 'Plaza sin titular', null)); }
      }
    }
    const disponibles = lista.filter(function (p) { return p.tipo === 'DESCANSERO' && !turnoDe[p.id] && !libreDelDia[p.id]; })
      .map(function (p) { return { id: p.id, nombre: p.nombre, zona: p.zona }; });
    if (!edita()) {
      // Quien solo mira (D136): nada se puede cambiar y el motivo de la ausencia va sin detalle.
      for (const p of puestos) {
        if (p.ausencia === 'Permiso' || p.ausencia === 'Descanso médico') { p.ausencia = 'Permiso o descanso médico'; }
        p.editable = false;
        p.puedeQuitar = false;
      }
    }
    return { fecha: f, feriado: estado.feriados[f] || null, puestos: puestos, disponibles: disponibles, libres: libres, cubiertos: cubiertos, sinProgramar: sinProgramar };
  }

  // ================================================================== la red
  let conRed = true;
  let demora = 0;            // red lenta: cada respuesta tarda esto (en milisegundos)
  let regla = null;          // qué pedidos se retienen hasta soltar(): null = ninguno; '' = todos
  const retenidos = [];      // los pedidos retenidos, en orden: al soltarlos siguen su camino
  const registro = [];       // cada pedido que llegó: { metodo, ruta, cuerpo, resultado }
  const forzadas = [];       // respuestas que se dan una vez en vez de la simulada: { regla, estado, datos }
  const fallas = [];         // errores del propio simulador (si aparece uno, la prueba falla)

  /* «regla» puede ser '' (todo), un método ('GET') o el comienzo de «MÉTODO /ruta». */
  function coincide(r, metodo, ruta) { return r === '' || (metodo + ' ' + ruta).indexOf(r) === 0; }
  function pausa(ms) { return new Promise(function (listo) { setTimeout(listo, ms); }); }

  function atender(metodo, url, cuerpo) {
    const ruta = url.pathname;
    try {
      if (metodo === 'GET' && ruta === '/api/v1/sesion/csrf') { return { estado: 200, datos: { ficha: FICHA } }; }
      if (metodo === 'GET' && ruta === '/api/v1/programacion/semana') { return { estado: 200, datos: semana(url.searchParams.get('desde')) }; }
      if (metodo === 'GET' && ruta === '/api/v1/programacion/descanseros') { return { estado: 200, datos: descanseros(url.searchParams.get('fecha')) }; }
      if (metodo === 'POST' && ruta === '/api/v1/programacion/dia') { return { estado: 200, datos: { mensaje: transaccion(function () { return cambiarDia(cuerpo); }) } }; }
      if (metodo === 'POST' && ruta === '/api/v1/programacion/semana/persona') { return { estado: 200, datos: transaccion(function () { return cambiarSemana(cuerpo); }) }; }
      return { estado: 404, datos: { mensaje: 'El simulador no tiene esta ruta: ' + metodo + ' ' + ruta } };
    } catch (e) {
      if (e.estadoHttp) { return { estado: e.estadoHttp, datos: { mensaje: e.message } }; }
      fallas.push(metodo + ' ' + ruta + ': ' + (e && e.stack || e));
      return { estado: 500, datos: { mensaje: 'Falla del simulador: ' + (e && e.message) } };
    }
  }

  async function fetchFalso(entrada, opciones) {
    const url = new URL(typeof entrada === 'string' ? entrada : entrada.url, location.href);
    if (url.origin !== location.origin || url.pathname.indexOf('/api/') !== 0) { return fetchReal(entrada, opciones); }
    const o = opciones || {};
    const metodo = (o.method || 'GET').toUpperCase();
    const ruta = url.pathname + url.search;
    const pedido = { metodo: metodo, ruta: ruta, cuerpo: o.body ? JSON.parse(o.body) : null, resultado: 'en camino' };
    registro.push(pedido);
    await pausa(demora);
    if (regla !== null && coincide(regla, metodo, ruta)) {
      pedido.resultado = 'retenido';
      await new Promise(function (seguir) { retenidos.push(seguir); });
    }
    // Sin red, «fetch» falla igual que en Chromium sin conexión.
    if (!conRed) { pedido.resultado = 'sin red'; throw new TypeError('Failed to fetch'); }
    let r;
    const i = forzadas.findIndex(function (x) { return coincide(x.regla, metodo, ruta); });
    if (i >= 0) { r = forzadas.splice(i, 1)[0]; }
    else if (metodo !== 'GET' && new Headers(o.headers).get('X-XSRF-TOKEN') !== FICHA) { r = { estado: 403, datos: { mensaje: 'Falta la ficha contra falsificación (X-XSRF-TOKEN).' } }; }
    else { r = atender(metodo, url, pedido.cuerpo); }
    pedido.resultado = r.estado;
    pedido.respuesta = r.datos === undefined ? null : r.datos;
    const conDatos = r.datos !== undefined;
    return new Response(conDatos ? JSON.stringify(r.datos) : null, { status: r.estado, headers: conDatos ? { 'Content-Type': 'application/json' } : {} });
  }
  window.fetch = fetchFalso;

  // ================================================================== para las pruebas
  /* Lo que tiene esa persona ese día, en corto como en SEMANA: 'D1', 'N1>2', 'X', 'P', 'RD', '' (sin
     programar); dos turnos van unidos con '+'. */
  function tiene(agenteId, f) {
    const turnos = turnosDe(agenteId, f).map(function (t) {
      return (t.tipo === 'RETEN' ? 'R' : '') + (t.turno === 'NOCTURNO' ? 'N' : 'D') + (t.sedeId ? t.sedeId : '') + (t.cubreA ? '>' + t.cubreA : '');
    });
    const l = libreDe(agenteId, f);
    return turnos.length ? turnos.join('+') : (l ? LETRA_LIBRE[l.tipo] : '');
  }

  return {
    /* Red lenta: los pedidos que coinciden («GET», «POST /api/v1/programacion/dia»…; sin nada, todos)
       esperan hasta soltar(). */
    retener: function (filtro) { regla = filtro || ''; },
    /* Deja seguir los retenidos, en orden (todos o los «n» primeros) y deja de retener. */
    soltar: function (n) { const cuantos = n === undefined ? retenidos.length : n; if (n === undefined) { regla = null; } retenidos.splice(0, cuantos).forEach(function (seguir) { seguir(); }); return cuantos; },
    retenidos: function () { return retenidos.length; },
    demora: function (ms) { demora = ms; },
    sinRed: function (si) { conRed = !si; },
    /* La próxima respuesta que coincide con «filtro» será esta (por ejemplo, un 500 sin detalle). */
    responder: function (filtro, estadoHttp, datos) { forzadas.push({ regla: filtro || '', estado: estadoHttp, datos: datos }); },
    pedidos: function (filtro) { return registro.filter(function (p) { return coincide(filtro || '', p.metodo, p.ruta); }).map(function (p) { return structuredClone(p); }); },
    permisos: function (lista) { permisos = lista.slice(); },
    tiene: tiene,
    datos: function () { return structuredClone(estado); },
    fallas: function () { return fallas.slice(); }
  };
})();
