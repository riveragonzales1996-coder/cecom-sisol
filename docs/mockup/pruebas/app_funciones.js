// Pruebas de funciones de la app del agente (mockup).
const { Component } = require('./cargar.js')(process.argv[2]);
const H=[]; const ok=(c,m)=>{ if(!c) H.push(m); };
const c=new Component(); let v=c.renderVals();
v.ingresar(); ok(c.state.error&&c.state.pantalla==='ingreso','ingreso vacío'); v.setDni({target:{value:'4000a0137'}}); ok(c.state.dni==='40000137','dni filtra'); c.renderVals().setClave({target:{value:'x'}}); c.renderVals().ingresar(); ok(c.state.pantalla==='consent'&&c.state.clave==='','no va a consentimiento / clave queda en memoria');
c.renderVals().aceptar(); ok(c.state.pantalla==='consent','acepta sin leer'); c.renderVals().togLeido(); c.renderVals().aceptar(); ok(c.state.pantalla==='inicio','aceptar');
c.props={ubicacion:'Fuera de la geocerca (95 m)'}; c.renderVals().reportar(); v=c.renderVals(); ok(!c.state.llego&&v.verLlegada&&v.resTitulo.indexOf('No se pudo')===0,'fuera valida');
c.props={ubicacion:'Señal GPS débil (±85 m)'}; c.renderVals().reportar(); ok(!c.state.llego,'débil valida');
c.props={}; c.renderVals().reportar(); v=c.renderVals(); ok(c.state.llego&&!v.verLlegada,'dentro no valida');
ok(v.verEquipos&&!v.equiposHechos&&v.equipos.length===5,'no aparece el relevo de equipos'); v.confirmarEquipos(); ok(c.state.error&&!c.state.eqHecho,'confirma sin responder arma');
v.equipos[0].tog(); c.renderVals().equipos[2].tog(); c.renderVals().armaSi(); v=c.renderVals(); ok(v.armaEsSi&&v.armaItems.length===3,'arma sí no muestra opciones'); v.armaItems[0].tog(); c.renderVals().setEqComentario({target:{value:'  La radio tiene poca batería '}}); c.renderVals().confirmarEquipos(); v=c.renderVals(); ok(v.eqComentarioFinal==='La radio tiene poca batería','comentario');
ok(v.equiposHechos&&!v.verEquipos&&v.eqRecibido==='celular, radio'&&v.eqFalta==='linterna, cuaderno de ocurrencias, garret (detector de metales), correa, funda'&&v.eqArma==='sí, con munición','resumen equipos: '+v.eqRecibido+' | '+v.eqFalta+' | '+v.eqArma);
c.state.eqHecho=false; c.renderVals().armaNo(); c.renderVals().confirmarEquipos(); v=c.renderVals(); ok(v.eqArma==='no'&&v.eqFalta.indexOf('correa')<0,'arma no');
c.props={momento:'Ronda de pulso nocturno · 02:31',ubicacion:'Fuera de la geocerca (95 m)'}; v=c.renderVals(); ok(v.verPulso&&!v.verLlegada,'noche'); v.pulso(); ok(!c.state.pulsoOk,'pulso fuera aceptado'); c.props={momento:'Ronda de pulso nocturno · 02:31'}; c.renderVals().pulso(); ok(c.state.pulsoOk,'pulso');
c.renderVals().menu[2].ir(); if(!c.renderVals().esHoras) H.push('horas'); c.renderVals().menu[3].ir(); c.renderVals().enviarNovedad(); ok(c.state.novedades.length===0,'novedad vacía'); c.renderVals().setTexto({target:{value:'Puerta lateral sin candado'}}); c.renderVals().enviarNovedad(); ok(c.state.novedades.length===1,'novedad');
c.renderVals().irEmergencia(); v=c.renderVals(); ok(v.esEmergencia&&v.emPregunta,'emergencia'); v.enviarEmergencia(); ok(c.renderVals().emEnviada,'em enviada');
c.renderVals().menu[4].ir(); v=c.renderVals(); ok(v.esIngreso&&!v.conMenu&&c.state.consentido,'salir'); 

// --- ocurrencia con fotos (D58) ---
{ const k=new Component(); k.renderVals(); k.state=Object.assign({},k.s,{pantalla:'inicio'}); let w=k.renderVals(); w.irOcurrencia(); w=k.renderVals(); ok(k.state.pantalla==='novedad'&&w.fotosTxt==='0 de 3'&&w.puedeFoto,'abre ocurrencia');
  w.tomarFoto(); k.renderVals().tomarFoto(); k.renderVals().tomarFoto(); w=k.renderVals(); ok(w.fotos.length===3&&!w.puedeFoto,'máximo 3 fotos'); w.fotos[1].quitar(); ok(k.renderVals().fotos.length===2,'quitar foto');
  k.renderVals().enviarNovedad(); ok(/ocurrencia/.test(k.state.error),'no envía sin texto'); k.state.texto='Puerta lateral forzada'; k.renderVals().enviarNovedad(); w=k.renderVals(); ok(w.novedades.length===1&&w.novedades[0].fotos==='2 fotos'&&w.fotos.length===0,'envía con 2 fotos'); }
// --- confirmación de asistencia 2 horas antes (D62, D63) ---
{ const k=new Component(); k.props.momento='2 horas antes del turno · 05:00'; k.renderVals(); k.state=Object.assign({},k.s,{pantalla:'inicio'}); let w=k.renderVals();
  ok(w.hora==='05:00'&&w.verAsist&&w.asistPregunta&&!w.verLlegada&&!w.verPulso&&!w.verReporte,'pide confirmar asistencia'); w.sonar();
  w.asistNoIr(); w=k.renderVals(); ok(w.asistForm,'pide motivo'); w.asistEnviarNo(); ok(/motivo/.test(k.state.error),'no avisa sin motivo'); k.state.asistMotivo='Estoy con fiebre'; k.renderVals().asistEnviarNo(); w=k.renderVals(); ok(w.estadoTxt==='Avisaste que no irás'&&w.asistHecha&&!w.verAsist,'aviso de que no irá');
  w.asistCambiar(); k.renderVals().asistSi(); w=k.renderVals(); ok(w.estadoTxt==='Asistencia confirmada','confirma asistencia'); }
// --- reporte periódico de día (D61) ---
{ const k=new Component(); k.props.momento='Reporte del turno diurno · 10:00'; k.renderVals(); k.state=Object.assign({},k.s,{pantalla:'inicio'}); let w=k.renderVals(); ok(w.hora==='10:00'&&w.verReporte&&!w.verLlegada&&!w.verAsist,'reporte de las 10:00 abierto');
  k.props.ubicacion='Fuera de la geocerca (95 m)'; k.renderVals().enviarReporte(); ok(k.renderVals().resTitulo==='Reporte rechazado'&&!k.state.repOk,'reporte fuera de geocerca se rechaza');
  k.props.ubicacion='Señal GPS débil (±85 m)'; k.renderVals().enviarReporte(); ok(!k.state.repOk,'reporte con señal débil no vale');
  k.props.ubicacion='Dentro de la geocerca (18 m)'; k.renderVals().enviarReporte(); w=k.renderVals(); ok(k.state.repOk&&!w.verReporte&&/13:00/.test(w.pulsoInfo),'reporte aceptado'); }
// --- instrucciones por pantalla (D64) ---
{ const k=new Component(); k.renderVals(); k.state=k.s; k.renderVals().verAyuda(); for (const p of ['ingreso','consent','inicio','semana','horas','novedad','emergencia']) { k.state=Object.assign({},k.s,{pantalla:p}); const w=k.renderVals(); ok(w.ayudaAbierta&&w.ayudaPasos.length>0,'ayuda en '+p); } }
console.log(H.length?H.map((h,i)=>(i+1)+'. '+h).join('\n'):'funciones de la app: SIN HALLAZGOS');
process.exit(H.length?1:0);
