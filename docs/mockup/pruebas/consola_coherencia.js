// Pruebas de coherencia entre programación, tablero, panel de servicios y tareo.
const { Component } = require('./cargar.js')(process.argv[2]);
let fallas=0, n=0; const ok=(c,m)=>{ n++; if(!c){ fallas++; console.log('FALLA:', m); } };
const nuevo=(rol)=>{ const c=new Component(); c.props.rol=rol||'ADMIN'; c.renderVals(); c.state=c.s; return c; };
const num=(t)=>parseInt(t.split(': ')[1],10);
const tablero=(c)=>{ const o=[]; for(const sd of c.s.sedes){ c.state=Object.assign({},c.s,{sel:sd.codigo,tab:'sedes',form:null}); for(const p of c.renderVals().d.puestos) o.push(Object.assign({sede:sd.codigo},p)); } return o; };
let c=nuevo(), v=c.renderVals();
// 1. identidad del panel
const sinCubrir=num(v.serv.leyenda[2].t); ok(v.serv.previsto+sinCubrir===v.serv.requerido,'previsto + sin cubrir = requerido: '+v.serv.previsto+'+'+sinCubrir);
ok(num(v.serv.leyenda[0].t)+num(v.serv.leyenda[1].t)===v.serv.previsto,'confirmados + programados = previsto');
// 2. tablero por defecto
let t=tablero(c); ok(t.length===70,'70 puestos de día'); ok(t.filter(p=>p.nota).length===8,'8 puestos cubiertos por descansero: '+t.filter(p=>p.nota).length);
const libres=t.filter(p=>/^Sin asignar/.test(p.agente)); ok(libres.length===2,'2 puestos sin asignar');
ok(libres.every(p=>!p.puedeValidar&&!p.puedeExcepcion&&!p.puedePedir&&p.puedeDoble&&p.aviso.indexOf('descansero')>0&&p.gps==='sin agente asignado'),'puesto sin asignar: no se valida, sí se cubre por contingencia');
ok(v.serv.filas[0].nota.indexOf('2 sin descansero')>0,'panel menciona los 2 de día sin descansero');
ok(v.serv.donde.filter(x=>x.t.indexOf('de día sin cubrir')>0).length===2,'lista de sedes: 2 con servicio de día sin cubrir');
// 3. un permiso hoy deja el puesto sin asignar y sube el faltante
const falta0=sinCubrir; const tit=c.s.personal.find(a=>a.tipo==='TITULAR'&&a.turno==='Diurno'&&(a.k+2)%7!==4&&a.sede==='S05');
c.state=Object.assign({},c.s,{prog:Object.assign({},c.s.prog,{[tit.dni+'|4']:{t:'P',sede:tit.sede}})}); v=c.renderVals();
ok(num(v.serv.leyenda[2].t)===falta0+1,'permiso hoy: falta '+num(v.serv.leyenda[2].t)+' (antes '+falta0+')');
t=tablero(c); ok(t.some(p=>p.agente.indexOf('hoy no trabaja '+tit.nombre)>0),'el tablero muestra el puesto sin asignar tras el permiso');
// 4. quitar un descansero de hoy deja libre su puesto
c=nuevo(); const k0=Object.keys(c.s.desc)[0]; const d2=Object.assign({},c.s.desc); delete d2[k0]; c.state=Object.assign({},c.s,{desc:d2}); v=c.renderVals();
ok(num(v.serv.leyenda[2].t)===falta0+1,'quitar descansero: falta +1'); ok(tablero(c).filter(p=>p.nota).length===7,'quedan 7 cubiertos por descansero');
// 5. cubrir un puesto sin asignar con doble turno lo cuenta como cubierto
c=nuevo(); const pl=c.renderVals(); let lib=tablero(c).find(p=>/^Sin asignar/.test(p.agente)); c.state=Object.assign({},c.s,{sel:lib.sede,tab:'sedes'});
const raw=c.s.puestos.filter(q=>q.sede===lib.sede); const idx=c.renderVals().d.puestos.findIndex(p=>/^Sin asignar/.test(p.agente));
c.state=Object.assign({},c.s,{puestos:c.s.puestos.map(q=>q.id===raw[idx].id?Object.assign({},q,{estado:'CUBIERTO_DOBLE_TURNO'}):q)}); v=c.renderVals();
ok(num(v.serv.leyenda[2].t)===falta0-1,'doble turno en puesto sin asignar: falta -1 ('+num(v.serv.leyenda[2].t)+')');
// 6. tareo: el doble turno de ejemplo se suma solo a la persona correcta
c=nuevo(); c.state=Object.assign({},c.s,{tab:'tareo',mes:'dic',asisSede:'TODAS'}); v=c.renderVals();
const conDT=v.asistencia.filter(f=>f.tot[8].t>0); ok(conDT.length===2,'2 personas con doble turno en diciembre: '+conDT.map(f=>f.nombre+'/'+f.sede).join(' ; '));
ok(conDT.every(f=>f.tot[9].t===f.tot[0].t+f.tot[8].t),'total de días = trabajó + dobles');
ok(conDT.some(f=>f.sede==='COMAS'&&f.turno==='Nocturno')&&conDT.some(f=>f.sede==='LINCE'&&f.turno==='Diurno'),'los dobles turnos caen en COMAS (nocturno) y LINCE (diurno)');
// 7. descansero que cubre hoy figura trabajando en el tareo; el titular, descansando
const hoyCol=(f)=>f.c[3].plano; // 4 de diciembre = cuarta columna
const descFila=v.asistencia.filter(f=>f.tipo==='Descansero'); ok(descFila.length===10,'10 descanseros en el tareo');
ok(descFila.filter(f=>/en curso|Aún no/.test(hoyCol(f))).length===8,'8 descanseros trabajando hoy: '+descFila.map(hoyCol).join(' | ').slice(0,200));
// 8. roles: supervisor solo su zona, sin panel
c=nuevo('SUPERVISOR (Zona Norte)'); v=c.renderVals(); ok(!v.verServ&&v.kpis.every(k=>k.label!=='Servicios del día'),'supervisor sin panel global');
c=nuevo('PANTALLA (televisor)'); v=c.renderVals(); ok(!v.verServ,'pantalla sin panel');
console.log(`coherencia: ${n} comprobaciones, ${fallas} fallas`); process.exit(fallas?1:0);
