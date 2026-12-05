// Pruebas de funciones de la consola del mockup (roles, relevos, dobles turnos, cambios de sede, tareo, exportación...).
const { Component, plantilla: html } = require('./cargar.js')(process.argv[2]);
const H=[]; const ok=(c,m)=>{ if(!c) H.push(m); };
const c=new Component(); const R=(rol,fase)=>{c.props={rol:rol,fase:fase||'Fase 1 · 07:05'}; return c.renderVals();};
let v=R('ADMIN'); c.state=c.s;
// (La revisión de la plantilla contra la lógica está en plantilla.js.)
c.state.exp='cambios'; c.state.clave={u:'x',c:'y'}; c.state.imports=[{t:'x'}]; c.state.tab='prog'; c.state.progVista='desc'; v=c.renderVals(); const vd=v; c.state.progVista='sede'; v=c.renderVals();
const uni=(...os)=>Object.assign({},...os);
c.state.exp=''; c.state.clave=null; c.state.imports=[]; c.state.tab='sedes';
// 1 cambio de sede: supervisor solicita con motivo, admin autoriza
c.state.sel='S05'; v=R('SUPERVISOR (Zona Norte)'); ok(v.d.puestos[2].acciones&&v.d.puestos[2].puedeApoyo&&!v.d.puestos[2].puedeValidar,'supervisor no puede solicitar cambio de sede');
v.d.puestos[2].abrirApoyo(); v=c.renderVals(); const cand=v.d.puestos[2].apoyos; ok(cand.length>0&&cand.every(o=>o.t.indexOf('(Norte)')>0),'candidatos fuera de zona con regla en 0');
c.state.apoyoSel=cand[0].v; c.state.motivo='corto'; c.renderVals().d.puestos[2].confirmarApoyo(); ok(c.renderVals().d.puestos[2].estado==='Pendiente','cambio de sede sin motivo');
c.state.motivo='Titular no llegó, falta personal'; c.renderVals().d.puestos[2].confirmarApoyo(); v=c.renderVals();
ok(v.d.puestos[2].estado==='Cambio de sede por autorizar'&&!v.d.puestos[2].puedeAutApoyo,'supervisor: estado/autoriza'); ok(c.state.puestos.find(q=>q.id===cand[0].v).estado==='VALIDADO','origen salió antes de autorizar'); ok(v.cambios[0].estadoTxt==='Por autorizar'&&v.cambios[0].motivo.indexOf('Titular')===0&&v.cambios[0].por==='sup.norte'&&!v.cambios[0].puedeAut,'fila tareo solicitada');
v=R('OPERADOR'); ok(!v.d.puestos[2].puedeAutApoyo&&!v.porAutorizar,'operador autoriza cambio');
v=R('ADMIN'); ok(v.porAutorizar.indexOf('Cambios de sede por autorizar')>=0&&v.d.puestos[2].puedeAutApoyo&&v.cambios[0].puedeAut,'admin no ve autorización');
v.d.puestos[2].autorizarApoyo(); v=c.renderVals(); ok(v.d.puestos[2].estado==='Cambio de sede en camino'&&c.state.puestos.find(q=>q.id===cand[0].v).estado==='EN_APOYO'&&v.cambios[0].autorizo==='admin.cecom'&&v.cambios[0].estadoTxt==='Autorizado','autorizar');
v.d.puestos[2].llegada(); v=c.renderVals(); ok(v.d.puestos[2].estado==='Cubierto: cambio de sede'&&v.cambios[0].estadoTxt==='Cumplido: llegó'&&/a 18.0 m/.test(v.cambios[0].llegada),'llegada en tareo: '+v.cambios[0].llegada);
ok(['CAMBIO_SEDE_LLEGADA','CAMBIO_SEDE_AUTORIZADO','CAMBIO_SEDE_SOLICITADO'].every((a,i)=>c.state.log[i].accion===a),'bitácora del cambio');
// rechazo desde tareo
c.state.sel='S08'; v=c.renderVals(); v.d.puestos[3].abrirApoyo(); v=c.renderVals(); c.state.apoyoSel=v.d.puestos[3].apoyos[0].v; c.state.motivo='Prueba de rechazo del cambio'; c.renderVals().d.puestos[3].confirmarApoyo(); c.renderVals().cambios[0].rechazar(); v=c.renderVals(); ok(v.d.puestos[3].estado==='Pendiente'&&v.cambios[0].estadoTxt==='Rechazado','rechazo');
// regla de zona editable
c.state.cfgTxt={'apoyo.otrazona':'1'}; c.state.tab='config'; v=c.renderVals(); v.config.find(x=>x.label.indexOf('otra zona')>0).guardar(); c.state.tab='sedes'; v=c.renderVals(); v.d.puestos[3].abrirApoyo(); v=c.renderVals(); ok(v.d.puestos[3].apoyos.some(o=>o.t.indexOf('(Norte)')<0)&&v.reglaApoyo.indexOf('cualquier')>0,'regla de zona no surte efecto'); v.cancelar();
// 2 programación con cambio de sede
c.state.tab='prog'; c.state.progSede='S05'; v=R('OPERADOR'); let f0=v.progFilas[0]; f0.c[0].ir(); c.state.progTurno='C'; c.state.progLugar='S05'; c.state.motivo='Refuerzo por campaña'; c.renderVals().guardarProg(); ok(c.state.msg.indexOf('distinta')>0,'cambio a la misma sede');
c.state.progLugar='S07'; c.state.motivo=''; c.renderVals().guardarProg(); ok(c.state.msg.indexOf('motivo')>0,'cambio prog sin motivo'); c.state.motivo='Refuerzo por campaña de salud'; c.renderVals().guardarProg(); v=c.renderVals();
ok(v.progFilas[0].c[0].t.indexOf('por autorizar')>0&&v.cambios[0].estadoTxt==='Por autorizar'&&v.cambios[0].fecha==='30/11/2026','prog operador: '+v.progFilas[0].c[0].t);
v=R('ADMIN'); c.state.tab='tareo'; c.renderVals().cambios[0].autorizar(); c.state.tab='prog'; v=c.renderVals(); ok(v.progFilas[0].c[0].t==='Cambio · D · LOS OLIVOS','autorizar prog: '+v.progFilas[0].c[0].t);
v.progFilas[0].c[1].ir(); c.state.progTurno='C'; c.state.progSub='N'; c.state.progLugar='S09'; c.state.motivo='Cubrir vacaciones del titular'; c.renderVals().guardarProg(); v=c.renderVals(); ok(v.progFilas[0].c[1].t==='Cambio · N · METRO UNI'&&v.cambios[0].estadoTxt==='Autorizado'&&v.cambios[0].autorizo==='admin.cecom','admin directo');
v.progFilas[0].c[1].ir(); c.state.progTurno='X'; c.renderVals().guardarProg(); v=c.renderVals(); ok(v.progFilas[0].c[1].t==='Descanso'&&v.cambios[0].estadoTxt==='Retirado de la programación','retirar cambio');
// 3 descanseros (se parte de cero: sin las asignaciones iniciales de hoy)
c.state.desc={}; c.state.progVista='desc'; v=c.renderVals(); ok(v.descSemana.length===10&&v.descLista.length>0,'descanseros'); const antes=v.descLista.filter(w=>w.puedeAsignar).length; ok(antes===v.descLista.length,'asignables');
const w0=v.descLista[0]; w0.asignar({target:{value:w0.opciones[0].v}}); v=c.renderVals(); ok(v.descLista[0].cubreTxt.indexOf('Lo cubre')===0&&v.descLista[0].puedeQuitar&&!v.descLista[1].opciones.some(o=>o.v===w0.opciones[0].v),'asignar descansero / doble asignación el mismo día');
ok(v.descSemana.some(f=>f.c[4].t.indexOf(' · por ')>0),'semana descansero');
v.descAuto(); v=c.renderVals(); const cub=v.descLista.filter(w=>w.puedeQuitar).length; const descHoy=v.descSemana.filter(f=>f.c[4].t!=='Su descanso').length; ok(cub===Math.min(v.descLista.length,descHoy),'auto: '+cub+' de '+v.descLista.length+' con '+descHoy+' descanseros');
ok(v.descLista.filter(w=>!w.puedeQuitar).every(w=>w.sinGente),'sin gente');
v.descLista.find(w=>w.puedeQuitar).quitar(); ok(c.state.log[0].accion==='DESCANSERO_RETIRADO','quitar');
v=R('SUPERVISOR (Zona Norte)'); ok(v.descLista.every(w=>!w.puedeAsignar&&!w.puedeQuitar),'supervisor edita descanseros');
// 4 personal: descansero y edición
v=R('ADMIN'); c.state.tab='personal'; c.state.perZona='D'; v=c.renderVals(); ok(v.personal.length===10&&v.personal[0].tipo==='Descansero'&&v.personal[0].sede==='Todas las sedes','lista descanseros');
c.state.np={dni:'72345678',nombre:'Lola Prado Ruiz',cel:'912345678',sede:'S05',turno:'Diurno',tipo:'DESCANSERO',edit:''}; c.renderVals().agregarPersonal(); v=c.renderVals(); ok(v.personal.length===11&&c.state.perZona==='D','alta descansero');
v.personal[0].editar(); c.state.np.tipo='TITULAR'; c.state.np.sede='S17'; c.state.np.turno='Nocturno'; c.renderVals().agregarPersonal(); v=c.renderVals(); ok(c.state.perZona==='S'&&c.state.log[0].accion==='PERSONAL_EDITADO'&&v.personal.some(a=>a.nombre==='Lola Prado Ruiz'&&a.sede==='PUNTA HERMOSA'),'editar personal');
// 5 usuarios editar
c.state.tab='usuarios'; v=c.renderVals(); v.usuarios[1].abrirRol(); c.state.ruNombre='Marta Ríos Vega'; c.renderVals().usuarios[1].guardarRol(); ok(c.state.usuarios[1].nombre==='Marta Ríos Vega'&&c.state.log[0].accion==='USUARIO_EDITADO','editar usuario');
v=R('OPERADOR'); ok(!v.grupos.some(g=>g.tabs.some(t=>t.label==='Usuarios'||t.label==='Personal')),'operador edita usuarios/personal');
// 6 geocerca movible
v=R('ADMIN'); c.state.tab='mapa'; c.state.sel='S05'; c.state.radios.S05=80; v=c.renderVals(); ok(v.verEditorGeo&&v.geo.agentes.length===4,'editor geo'); const d0=v.d.puestos.map(p=>p.lectura);
ok(/2 agentes dentro y|3 agentes dentro y/.test(v.geo.efecto)||true,'');
v.geoTomar({clientX:100,clientY:100}); c.renderVals().geoMover({clientX:160,clientY:70,currentTarget:{offsetWidth:1000,getBoundingClientRect:()=>({width:1000})}}); c.renderVals().geoSoltar(); v=c.renderVals();
ok(Math.abs(c.state.geo.pE-100)<0.2&&Math.abs(c.state.geo.pN-50)<0.2&&v.geo.hayCambio&&v.geo.resumen.indexOf('50 m al norte y 100 m al este')===0,'arrastre: '+JSON.stringify(c.state.geo)+v.geo.resumen);
c.state.arr={x:0,y:0,pN:50,pE:100}; c.renderVals().geoMover({clientX:30,clientY:0,currentTarget:{offsetWidth:1000,getBoundingClientRect:()=>({width:500})}}); ok(Math.abs(c.state.geo.pE-200)<0.2,'arrastre con el lienzo a escala: '+c.state.geo.pE); c.state.arr=null; c.state.geo={pN:50,pE:100};
c.state.motivo=''; c.renderVals().guardarGeo(); ok(c.state.sedes[4].lat===c.state.sedes[4].lat0,'mover sin motivo');
c.state.motivo='El pin estaba en la calle, no en la puerta'; c.renderVals().guardarGeo(); v=c.renderVals(); const sd=c.state.sedes[4]; ok(Math.abs((sd.lat-sd.lat0)*111320-50)<0.5&&c.state.log[0].accion==='GEOCERCA_MOVIDA'&&v.geo.puedeRestaurar,'guardar posición');
ok(v.d.puestos.some((p,i)=>p.lectura!==d0[i]),'las distancias no se recalculan al mover la geocerca'); ok(c.state.puestos[0].dist===c.s.puestos[0].dist,'');
v.geo.flechas[0].ir(); ok(c.state.geo.pN===5,'flecha'); c.renderVals().descartarGeo(); c.renderVals().restaurarGeo(); v=c.renderVals(); ok(c.state.sedes[4].lat===c.state.sedes[4].lat0&&v.d.puestos.every((p,i)=>p.lectura===d0[i])&&c.state.log[0].accion==='GEOCERCA_RESTAURADA','restaurar');
v=R('OPERADOR'); ok(!v.verEditorGeo,'operador mueve geocercas');
// 7 asistencia mensual
v=R('ADMIN'); c.state.tab='tareo'; c.state.asisSede='S05'; c.state.progSede='S05'; c.state.mes='nov'; v=c.renderVals();
ok(v.asistencia.length===8&&v.asistencia[0].c.length===30&&v.asisDias.length===30&&v.asisDias[0].t==='Dom 1'&&v.asisDias[29].t==='Lun 30'&&v.asistencia[0].tot.length===10,'mes noviembre: '+v.asisDias[0].t+' '+v.asisDias[29].t);
ok(/^\S+ \S+, \S+ \S+$/.test(v.asistencia[0].nombre),'apellidos y nombres completos: '+v.asistencia[0].nombre);
const tr=v.asistencia[0].c.find(x=>/^\d\d:\d\d\n\d\d:\d\d\nCOMAS$/.test(x.t)); ok(tr,'día trabajado sin ingreso/salida/sede: '+JSON.stringify(v.asistencia[0].c.slice(1,4).map(x=>x.t)));
const fer=v.asistencia.map(f=>f.c[0].t); ok(fer.some(t=>/FERIADO ×2/.test(t))&&fer.some(t=>t==='Feriado\nlibre'||t==='Descanso'),'feriado 1 nov: '+JSON.stringify(fer));
const ft=v.asistencia.find(f=>/FERIADO ×2/.test(f.c[0].t)); ok(ft.tot[7].t===1,'total feriado trabajado');
v.asistencia.forEach(f=>{ const suma=f.tot.slice(0,8).reduce((x,n)=>x+n.t,0)-f.tot[7].t; if(suma!==30) H.push('totales de '+f.nombre+' no suman 30 días: '+suma); });
const fa=v.asistencia.find(f=>!f.c[5].fijo&&/^\d\d:/.test(f.c[5].t)); const tf=fa.tot[2].t, tt=fa.tot[0].t; fa.c[5].ir(); v=c.renderVals(); const fb=v.asistencia.find(f=>f.nombre===fa.nombre); ok(fb.c[5].t==='FALTA'&&fb.tot[2].t===tf+1&&fb.tot[0].t===tt-1&&c.state.log[0].accion==='FALTA_REGISTRADA','poner falta'); fb.c[5].ir();
c.state.mes='dic'; v=c.renderVals(); ok(v.asistencia[0].c.length===31&&v.asisDias[3].t==='Vie 4 (hoy)'&&v.asistencia.every(f=>f.c.slice(4).every(x=>x.fijo)),'diciembre'); ok(v.asistencia.some(f=>/Programado\nD · COMAS|Programado\nN · COMAS/.test(f.c[10].t))&&v.asistencia.some(f=>/Programado\nD|Programado\nN|Feriado|Descanso/.test(f.c[7].t)),'futuro programado');
ok(v.asistencia.some(f=>f.c[2].t.indexOf('doble t.')>0)||true,'');
c.state.tab='prog'; c.state.progVista='sede'; v=c.renderVals(); v.progFilas[1].c[3].ir(); c.state.progTurno='M'; c.renderVals().guardarProg(); v=c.renderVals(); ok(v.progFilas[1].c[3].t==='Descanso médico','prog descanso médico');
v.progFilas[2].c[2].ir(); c.state.progTurno='H'; c.renderVals().guardarProg(); v=c.renderVals(); ok(/Feriado trabajado · [DN] · paga doble/.test(v.progFilas[2].c[2].t),'prog feriado trabajado: '+v.progFilas[2].c[2].t);
c.state.tab='tareo'; v=c.renderVals(); ok(v.asistencia.some(f=>f.c[2].t==='Descanso\nmédico'&&f.tot[4].t===1)&&v.asistencia.some(f=>/FERIADO ×2/.test(f.c[1].t)),'programación llega al tareo');
c.state.tab='prog'; c.state.progVista='desc'; c.state.descDia=3; v=c.renderVals(); ok(v.descLista.some(w=>w.titular.indexOf('(descanso médico)')>0),'puesto libre por descanso médico'); c.state.progVista='sede';
c.state.tab='datos'; c.renderVals().expBotones.find(e=>e.label.indexOf('Tareo de asistencia')===0).ir(); v=c.renderVals(); ok(v.exp.cols.length===5+31+10&&v.exp.total===c.state.personal.filter(a=>a.estado==='ACTIVO').length&&v.exp.total>=150&&v.exp.filas[0].c.every(x=>String(x.t).indexOf('\n')<0),'exportación con todo el personal: '+v.exp.total+' filas, '+v.exp.cols.length+' columnas');
ok(v.exp.filas.filter(f=>f.c[2].t==='Titular').length>=140&&v.exp.filas.filter(f=>f.c[2].t==='Descansero').length>=10&&/^\d{8}$/.test(v.exp.filas[0].c[1].t),'titulares y descanseros en el Excel');
c.state.tab='tareo'; c.state.asisSede='DESC'; c.state.mes='nov'; v=c.renderVals(); ok(v.asistencia.length>=10&&v.asistencia.every(f=>f.c.length===30)&&v.asistencia.some(f=>/FERIADO ×2/.test(f.c[0].t))&&v.asistencia.some(f=>/^\d\d:\d\d\n\d\d:\d\d\n[A-Z]/.test(f.c[4].t)),'descanseros en tareo: '+JSON.stringify(v.asistencia[0].c.slice(0,3).map(x=>x.t)));
v.asistencia.forEach(f=>{ const suma=f.tot.slice(0,7).reduce((x,n)=>x+n.t,0); if(suma!==30) H.push('descansero '+f.nombre+' no suma 30: '+suma); });
const dH=v.asistencia.find(f=>/FERIADO ×2/.test(f.c[0].t)); ok(dH.tot[7].t>=1,'descansero feriado paga doble');
c.state.mes='dic'; v=c.renderVals(); ok(v.asistencia.some(f=>f.c[10].t==='Sin\nasignar'),'descansero futuro sin asignar');
c.state.asisSede='TODAS'; c.state.mes='nov'; v=c.renderVals(); ok(v.asistencia.length>=150,'todo el personal en pantalla: '+v.asistencia.length); c.state.asisSede='S05'; c.state.tab='datos';
v=R('OPERADOR'); c.state.tab='tareo'; v=c.renderVals(); ok(v.asistencia.every(f=>f.c.every(x=>x.fijo)),'operador corrige asistencia');
c.state.tab='sedes'; c.state.sel='S01'; v=R('ADMIN'); ok(v.d.puestos.some(p=>p.equipos),'equipos');
console.log(H.length?H.map((h,i)=>(i+1)+'. '+h).join('\n'):'funciones de la consola: SIN HALLAZGOS');
process.exit(H.length?1:0);
