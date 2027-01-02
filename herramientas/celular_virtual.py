#!/usr/bin/env python3
"""La app en un celular Android virtual, de punta a punta (D265).

La usa el «Filtro celular» de GitHub (.github/workflows/doble-filtro.yml). Trabaja con el sistema
recién instalado en esa misma máquina y con personas ficticias: nunca con el servidor real.

Lo que prueba, tocando la pantalla como lo haría un agente:
  1. Con la app que hoy tienen los agentes activa el celular, acepta el aviso y ve su turno.
  2. Instala la app nueva encima: sigue activado, sin pedir otro código.
  3. Falta más de media hora para su turno. Lejos de la sede toca «Reportar mi llegada» y el
     servidor no la valida; ya en la sede, la valida.
  4. Desde ese momento el celular envía su ubicación, también si cierra la app y la vuelve a abrir.
  5. El agente que sale se va antes de la hora: queda anotado quién lo relevó, no hay alerta y su
     celular deja de enviar.
  6. EMERGENCIA con señal: llega con lo que escribió y con su ubicación, la pantalla dice «Recibida»
     y el celular no suena (hallazgo 204). El agente ve cuando la atienden.
  7. EMERGENCIA sin señal, pulsada dos veces: al volver la señal llega una sola, como alarma nueva,
     con lo que escribió las dos veces (hallazgos 193 y 201).
  8. La alarma se oye con la app cerrada: sin permisos, con la batería sin restricciones y con
     «Alarmas y recordatorios»; y el botón de la batería abre los ajustes del celular (D286). La
     enciende la prueba: no espera a la hora de una ronda.
  9. Otro agente abre la app en pleno turno: sale «Empezar mi turno» y no se envía nada hasta que lo
     toca. Después, si se cierra la app, al abrirla sigue sola (D289).

Uso: celular_virtual.py <app de hoy.apk> <app nueva.apk>
Las capturas de pantalla quedan en la carpeta de la variable SALIDA.
"""

import http.cookiejar
import json
import os
import re
import secrets
import subprocess
import sys
import threading
import time
import traceback
import urllib.error
import urllib.request
import uuid
import xml.etree.ElementTree as ET
from datetime import datetime, timedelta, timezone
from pathlib import Path

SERVIDOR = "http://127.0.0.1:8080"
PAQUETE = "pe.cecom.agente.pruebas"
ACTIVIDAD = f"{PAQUETE}/pe.cecom.agente.MainActivity"
SERVICIO = f"{PAQUETE}/pe.cecom.agente.celular.ServicioTurno"
ALARMA = f"{PAQUETE}/pe.cecom.agente.celular.ServicioAlarma"
SEDE = "S18"  # de los datos ficticios: un solo agente por turno
OTRA_SEDE = "S17"  # de donde sale el agente que empieza su turno con el botón
LIMA = timezone(timedelta(hours=-5))
METROS_POR_GRADO = 111_195.0
SALIDA = Path(os.environ.get("SALIDA", "celular-virtual"))
EMPEZO = time.monotonic()


class Falla(Exception):
    """Algo no salió como debía."""


def decir(texto):
    print(f"[{time.monotonic() - EMPEZO:5.0f} s] {texto}", flush=True)


def exigir(condicion, texto):
    if not condicion:
        raise Falla(texto)
    decir("✔ " + texto)


def esperar_a(pregunta, segundos, texto, pausa=2.0):
    """Repite la pregunta hasta que responda algo cierto; falla si se acaba el tiempo."""
    fin = time.monotonic() + segundos
    while True:
        respuesta = pregunta()
        if respuesta:
            decir("✔ " + texto)
            return respuesta
        if time.monotonic() > fin:
            raise Falla(f"No pasó en {segundos} s: {texto}")
        time.sleep(pausa)


# ---------------------------------------------------------------------- base de datos y servidor


def sql(texto):
    r = subprocess.run(
        ["docker", "compose", "exec", "-T", "bd", "psql", "-U", "postgres", "-d", "cecom",
         "-v", "ON_ERROR_STOP=1", "-qAtX", "-f", "-"],
        input=texto, text=True, capture_output=True, timeout=60)
    if r.returncode != 0:
        raise Falla("La base respondió con un error: " + r.stderr.strip())
    return r.stdout.strip()


def sano():
    try:
        with urllib.request.urlopen(SERVIDOR + "/actuator/health", timeout=5) as r:
            return b'"UP"' in r.read()
    except OSError:
        return False


class Consola:
    """El administrador, por las mismas rutas que usa la consola."""

    def __init__(self):
        galletas = urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
        self.abridor = urllib.request.build_opener(galletas)

    def pedir(self, ruta, cuerpo):
        with self.abridor.open(SERVIDOR + "/api/v1/sesion/csrf", timeout=20) as r:
            ficha = json.load(r)["ficha"]
        pedido = urllib.request.Request(
            SERVIDOR + ruta, data=json.dumps(cuerpo).encode(), method="POST",
            headers={"Content-Type": "application/json", "X-XSRF-TOKEN": ficha})
        try:
            with self.abridor.open(pedido, timeout=30) as r:
                return json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            raise Falla(f"{ruta} respondió {e.code}: {e.read().decode(errors='replace')}") from e

    def entrar(self):
        env = dict(linea.split("=", 1) for linea in Path(".env").read_text().splitlines()
                   if "=" in linea and not linea.startswith("#"))
        usuario, temporal = env["CECOM_ADMIN_USUARIO"], env["CECOM_ADMIN_CLAVE_INICIAL"]
        self.pedir("/api/v1/sesion/ingresar", {"usuario": usuario, "clave": temporal})
        nueva = "Aa1-" + secrets.token_urlsafe(15)
        self.pedir("/api/v1/sesion/clave", {"actual": temporal, "nueva": nueva})

    def codigo(self, dni):
        agente = sql(f"SELECT id FROM agente WHERE dni = '{dni}'")
        return self.pedir(f"/api/v1/personal/agentes/{agente}/app/codigo", {})["codigo"]


class OtroCelular:
    """El celular del agente que sale: habla con el servidor igual que la app, sin pantalla."""

    def __init__(self, dni, codigo):
        self.secreto = None
        celular = {"modelo": "Celular de prueba", "android": "13", "app": "0.6.9"}
        self.secreto = self.pedir(
            "POST", "/activar", {"dni": dni, "codigo": codigo, "celular": celular})["secreto"]
        version = self.pedir("GET", "/inicio")["aviso"]["version"]
        self.pedir("POST", "/consentimiento", {"version": version, "aceptado": True})
        self.secuencia = 0

    def pedir(self, metodo, ruta, cuerpo=None):
        cabeceras = {"Content-Type": "application/json"}
        if self.secreto:
            cabeceras["Authorization"] = "Bearer " + self.secreto
        datos = None if cuerpo is None else json.dumps(cuerpo).encode()
        pedido = urllib.request.Request(
            SERVIDOR + "/api/app/v1" + ruta, data=datos, method=metodo, headers=cabeceras)
        try:
            with urllib.request.urlopen(pedido, timeout=30) as r:
                return json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            raise Falla(f"{ruta} respondió {e.code}: {e.read().decode(errors='replace')}") from e

    def enviar(self, latitud, longitud):
        """Envía una ubicación y devuelve lo que el servidor le contesta sobre el envío."""
        self.secuencia += 1
        ahora = datetime.now(timezone.utc)
        hora = ahora.isoformat(timespec="milliseconds").replace("+00:00", "Z")
        lectura = {
            "uuid": str(uuid.uuid4()), "latitud": round(latitud, 6), "longitud": round(longitud, 6),
            "precision": 8.0, "bateria": 80, "horaCelular": hora, "edadMs": 0,
            "secuencia": self.secuencia, "simulada": False, "proveedor": "gps"}
        return self.pedir("POST", "/lecturas", {"lecturas": [lectura]})["recibido"]


# ---------------------------------------------------------------------- el celular virtual


def adb(*partes, segundos=60, obligatorio=True):
    r = subprocess.run(["adb", *partes], text=True, capture_output=True, timeout=segundos,
                       encoding="utf-8", errors="replace")
    if obligatorio and r.returncode != 0:
        raise Falla(f"adb {' '.join(partes)}: {r.stderr.strip() or r.stdout.strip()}")
    return r.stdout


class Nodo:
    def __init__(self, elemento, pulsable, habilitado):
        self.texto = elemento.get("text") or ""
        self.clase = elemento.get("class") or ""
        self.pulsable = pulsable
        self.habilitado = habilitado
        lados = [int(n) for n in re.findall(r"-?\d+", elemento.get("bounds") or "")]
        self.x1, self.y1, self.x2, self.y2 = lados if len(lados) == 4 else (0, 0, 0, 0)

    @property
    def centro(self):
        return (self.x1 + self.x2) // 2, (self.y1 + self.y2) // 2

    @property
    def visible(self):
        return self.x2 - self.x1 > 2 and self.y2 - self.y1 > 2


class Gps(threading.Thread):
    """Dónde está el celular virtual: se repite cada segundo, como un GPS de verdad."""

    def __init__(self, latitud, longitud):
        super().__init__(daemon=True)
        self.punto = (latitud, longitud)

    def run(self):
        while True:
            latitud, longitud = self.punto
            subprocess.run(["adb", "emu", "geo", "fix", f"{longitud:.6f}", f"{latitud:.6f}"],
                           capture_output=True, check=False)
            time.sleep(1)


class Celular:
    def __init__(self):
        medidas = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1]
        self.ancho, self.alto = int(medidas[0]), int(medidas[1])
        self.capturas = 0
        # Se escribe como con un teclado aparte: el de la pantalla taparía los botones.
        adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")

    def nodos(self):
        """Lo que se ve ahora en la pantalla."""
        for _ in range(10):
            xml = adb("shell", "rm -f /sdcard/p.xml; uiautomator dump /sdcard/p.xml >/dev/null 2>&1;"
                      " cat /sdcard/p.xml", obligatorio=False)
            inicio = xml.find("<hierarchy")
            if inicio >= 0:
                try:
                    raiz = ET.fromstring(xml[inicio:])
                except ET.ParseError:
                    raiz = None
                if raiz is not None:
                    return self._recorrer(raiz)
            time.sleep(1)
        raise Falla("No se pudo leer la pantalla del celular virtual")

    def _recorrer(self, raiz):
        lista = []

        def bajar(elemento, pulsable, habilitado):
            if elemento.get("clickable") == "true":
                pulsable, habilitado = True, elemento.get("enabled") == "true"
            lista.append(Nodo(elemento, pulsable, habilitado))
            for hijo in elemento:
                bajar(hijo, pulsable, habilitado)

        bajar(raiz, False, False)
        return [n for n in lista if n.visible]

    def deslizar(self, abajo=True):
        desde, hasta = (0.72, 0.34) if abajo else (0.34, 0.72)
        x = str(self.ancho // 2)
        adb("shell", "input", "swipe", x, str(int(self.alto * desde)), x,
            str(int(self.alto * hasta)), "350")

    def hallar(self, texto, segundos=40, pulsable=False):
        """Busca un texto exacto, bajando y subiendo por la pantalla si hace falta."""
        fin = time.monotonic() + segundos
        abajo, antes = True, None
        while True:
            vistos = self.nodos()
            for n in vistos:
                if n.texto == texto and (not pulsable or (n.pulsable and n.habilitado)):
                    return n
            if time.monotonic() > fin:
                que = "el botón" if pulsable else "el texto"
                raise Falla(f"No apareció {que} «{texto}» en {segundos} s")
            ahora = [(n.texto, n.y1) for n in vistos]
            if ahora == antes:  # llegó al final: vuelve a buscar hacia el otro lado
                abajo = not abajo
            antes = ahora
            self.deslizar(abajo)

    def tocar(self, texto, segundos=40):
        n = self.hallar(texto, segundos, pulsable=True)
        x, y = n.centro
        adb("shell", "input", "tap", str(x), str(y))
        decir(f"  toca «{texto}»")

    def aparece(self, texto, segundos):
        """Si el texto llega a verse, sin mover la pantalla."""
        fin = time.monotonic() + segundos
        while time.monotonic() < fin:
            if any(n.texto == texto for n in self.nodos()):
                return True
        return False

    def todo(self):
        """Todos los textos de la pantalla, de arriba abajo."""
        for _ in range(12):
            antes = [(n.texto, n.y1) for n in self.nodos()]
            self.deslizar(abajo=False)
            if antes == [(n.texto, n.y1) for n in self.nodos()]:
                break
        textos, antes = [], None
        for _ in range(15):
            vistos = self.nodos()
            textos += [n.texto for n in vistos if n.texto and n.texto not in textos]
            ahora = [(n.texto, n.y1) for n in vistos]
            if ahora == antes:
                break
            antes = ahora
            self.deslizar()
        return textos

    def escribir(self, orden, texto):
        """Escribe en un casillero y comprueba que quedó completo."""

        def casillero():
            campos = [n for n in self.nodos() if n.clase == "android.widget.EditText"]
            if len(campos) <= orden:
                raise Falla(f"La pantalla no tiene el casillero {orden + 1}")
            return campos[orden]

        x, y = casillero().centro
        adb("shell", "input", "tap", str(x), str(y))
        adb("shell", "input", "text", texto)
        esperado = re.sub(r"\W", "", texto).upper()
        esperar_a(lambda: esperado in re.sub(r"\W", "", casillero().texto).upper(), 20,
                  f"El casillero {orden + 1} quedó completo", pausa=1.0)

    def captura(self, nombre):
        self.capturas += 1
        archivo = SALIDA / f"{self.capturas:02d}-{nombre}.png"
        with archivo.open("wb") as f:
            subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, check=False, timeout=60)

    def instalar(self, apk, encima):
        salida = adb("install", *(["-r"] if encima else []), "-g", apk, segundos=180)
        if "Success" not in salida:
            raise Falla("No se instaló la app: " + salida.strip())

    def version(self):
        datos = adb("shell", "dumpsys", "package", PAQUETE)
        numero = int(re.search(r"versionCode=(\d+)", datos).group(1))
        return numero, re.search(r"versionName=(\S+)", datos).group(1)

    def abrir(self):
        adb("shell", "am", "start", "-W", "-n", ACTIVIDAD)

    def cerrar(self):
        adb("shell", "am", "force-stop", PAQUETE)

    def enviando(self):
        """Si el envío de la ubicación está funcionando en primer plano."""
        return "isForeground=true" in adb("shell", "dumpsys", "activity", "services", SERVICIO)

    def caidas(self):
        registro = adb("logcat", "-b", "crash", "-d", obligatorio=False)
        registro += "\n".join(
            linea for linea in adb("logcat", "-d", obligatorio=False).splitlines()
            if "ANR in " + PAQUETE in linea)
        return registro if "pe.cecom.agente" in registro else ""


# ---------------------------------------------------------------------- la prueba


def dni_de(sede, turno):
    """El primer agente de ese turno en esa sede, de los datos ficticios."""
    return f"7{sede[1:]}{'1' if turno == 'DIURNO' else '2'}0100"


def programar(dni, sede, turno, inicio):
    """La orden que le pone ese turno a ese agente."""
    return f"""
        INSERT INTO asignacion (agente_id, tipo, sede_id, zona_id, fecha_operativa, turno,
                                inicio, fin)
        SELECT ag.id, 'TITULAR', s.id, s.zona_id, DATE '{inicio:%Y-%m-%d}', '{turno}',
               TIMESTAMPTZ '{inicio.isoformat()}',
               TIMESTAMPTZ '{(inicio + timedelta(hours=12)).isoformat()}'
          FROM agente ag, sede s WHERE ag.dni = '{dni}' AND s.codigo = '{sede}';"""


def preparar():
    """El cambio de turno queda entre 30 y 45 minutos más adelante, con un agente en cada turno.

    Devuelve quién entra, quién sale y los dos turnos: el de ahora y el que viene, con su hora.
    """
    en_media_hora = datetime.now(LIMA) + timedelta(minutes=30)
    cambio = en_media_hora.replace(second=0, microsecond=0)
    cambio += timedelta(minutes=(-cambio.minute) % 15 or 15)
    de_dia = cambio.hour < 12
    diurno = cambio if de_dia else cambio - timedelta(hours=12)
    nocturno = diurno + timedelta(hours=12)
    # El horario de los turnos no se puede cambiar para hoy: aquí sí, porque es un sistema de
    # usar y tirar, creado para esta prueba.
    sql(f"""
        BEGIN;
        ALTER TABLE horario_turno DISABLE TRIGGER horario_turno_reglas_trg;
        UPDATE horario_turno SET inicio_diurno = '{diurno:%H:%M}', inicio_nocturno = '{nocturno:%H:%M}';
        ALTER TABLE horario_turno ENABLE TRIGGER horario_turno_reglas_trg;
        COMMIT;""")
    subprocess.run(["docker", "compose", "restart", "app"], check=True, capture_output=True)
    esperar_a(sano, 180, f"El sistema está encendido y el cambio de turno es a las {cambio:%H:%M}")

    entra, sale = ("DIURNO", "NOCTURNO") if de_dia else ("NOCTURNO", "DIURNO")
    dni = {turno: dni_de(SEDE, turno) for turno in ("DIURNO", "NOCTURNO")}
    empezo = cambio - timedelta(hours=12)

    # Quien sale está en su puesto desde que empezó su turno. Quien entra solo está programado:
    # su puesto lo crea el sistema (D264).
    sql("BEGIN;" + programar(dni[sale], SEDE, sale, empezo) + f"""
        INSERT INTO relevo (asignacion_id, sede_id, fecha_operativa, turno, estado, validado_por,
                            validado_en, fase_al_validar)
        SELECT a.id, a.sede_id, a.fecha_operativa, a.turno, 'VALIDADO',
               (SELECT min(id) FROM usuario WHERE rol_id = 1), a.inicio, 1
          FROM asignacion a JOIN agente ag ON ag.id = a.agente_id WHERE ag.dni = '{dni[sale]}';
        """ + programar(dni[entra], SEDE, entra, cambio) + "COMMIT;")
    return dni[entra], dni[sale], [(sale, empezo), (entra, cambio)]


def puesto(dni):
    """Cómo está su puesto y cuántos segundos antes de su turno quedó validado."""
    fila = sql(f"""
        SELECT r.estado, coalesce(extract(epoch FROM a.inicio - r.validado_en)::int, 0)
          FROM relevo r JOIN asignacion a ON a.id = r.asignacion_id
          JOIN agente ag ON ag.id = a.agente_id WHERE ag.dni = '{dni}'""")
    if not fila:
        return None
    estado, segundos = fila.split("|")
    return estado, int(segundos)


def ubicaciones(dni):
    """Cuántas ubicaciones suyas tiene el servidor."""
    return int(sql(f"""
        SELECT count(*) FROM lectura_ubicacion l JOIN agente ag ON ag.id = l.agente_id
         WHERE ag.dni = '{dni}'"""))


def emergencias(dni):
    """Sus emergencias en el servidor: avisos recibidos, alarmas y el texto de la que suena."""
    fila = sql(f"""
        SELECT (SELECT count(*) FROM novedad n WHERE n.agente_id = ag.id AND n.tipo = 'EMERGENCIA'),
               (SELECT count(*) FROM alerta al WHERE al.agente_id = ag.id AND al.tipo = 'EMERGENCIA'),
               coalesce((SELECT al.detalle FROM alerta al
                          WHERE al.agente_id = ag.id AND al.tipo = 'EMERGENCIA' AND al.fin IS NULL
                          ORDER BY al.inicio DESC LIMIT 1), '')
          FROM agente ag WHERE ag.dni = '{dni}'""")
    avisos, alarmas, texto = fila.split("|", 2)
    return int(avisos), int(alarmas), texto.lower()


def modo_avion(encendido):
    """Deja al celular virtual sin Wi-Fi ni datos, o se los devuelve."""
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable" if encendido else "disable")
    for red in ("wifi", "data"):
        adb("shell", "svc", red, "disable" if encendido else "enable", obligatorio=False)


def avisos_del_celular():
    """Los avisos (notificaciones) que hay ahora en el celular virtual."""
    return adb("shell", "dumpsys", "notification", "--noredact", obligatorio=False)


# Así empieza el aviso con sonido «Tu emergencia llegó» (sin la tilde, por si el registro la cambia).
AVISO_LLEGO = "Tu emergencia lleg"


def probar_emergencia(c, consola, dni, punto):
    """La emergencia de punta a punta, con señal y sin señal (hallazgos 193, 201 y 204)."""
    decir("--- EMERGENCIA con señal")
    c.tocar("EMERGENCIA")
    c.hallar("Estás en tu turno: va con tu ubicación de este momento.", 30)
    decir("✔ Con la llegada ya marcada, la emergencia va con su ubicación sin preguntarle")
    c.escribir(0, "Asalto")
    c.tocar("Enviar emergencia")
    exigir(c.aparece("Recibida", 60), "La pantalla dice «Recibida»")
    esperar_a(lambda: any(n.texto.startswith("Tu ubicación se envió") for n in c.nodos()), 90,
              "La pantalla dice que su ubicación se envió")
    c.captura("emergencia-recibida")
    exigir(emergencias(dni) == (1, 1, "asalto"),
           "El servidor tiene una sola alarma, con lo que escribió")
    fila = sql(f"""
        SELECT eu.latitud, eu.longitud, eu.en_turno FROM emergencia_ubicacion eu
          JOIN novedad n ON n.id = eu.novedad_id JOIN agente ag ON ag.id = n.agente_id
         WHERE ag.dni = '{dni}' ORDER BY eu.hora_toma DESC LIMIT 1""")
    exigir(bool(fila), "Su ubicación llegó con la emergencia")
    latitud, longitud, en_turno = fila.split("|")
    metros = max(abs(float(latitud) - punto[0]), abs(float(longitud) - punto[1])) * METROS_POR_GRADO
    exigir(metros < 100 and en_turno == "t",
           f"Es donde está el celular (a {metros:.0f} m) y cuenta como de su turno")
    time.sleep(10)
    avisos = avisos_del_celular()
    exigir(PAQUETE in avisos, "Se pueden leer los avisos del celular")
    exigir(AVISO_LLEGO not in avisos,
           "Con la pantalla de la emergencia abierta, el celular no suena ni avisa (hallazgo 204)")

    alerta = sql(f"""
        SELECT al.id FROM alerta al JOIN agente ag ON ag.id = al.agente_id
         WHERE ag.dni = '{dni}' AND al.tipo = 'EMERGENCIA' AND al.fin IS NULL""")
    consola.pedir(f"/api/v1/emergencias/{alerta}/atender", {"nota": "Prueba del filtro: atendida"})
    exigir(c.aparece("Atendida", 90), "El agente ve en su pantalla que la atendieron (D205)")

    # Enseguida, sin esperar: la pantalla de la emergencia nueva no debe decir «Atendida» por la
    # que el centro de control acaba de atender (hallazgo 206).
    decir("--- EMERGENCIA sin señal, pulsada dos veces")
    c.tocar("Volver al inicio")
    modo_avion(True)
    try:
        time.sleep(8)
        for texto in ("Primera", "Segunda"):
            c.tocar("EMERGENCIA")
            c.escribir(0, texto)
            c.tocar("Enviar emergencia")
            exigir(c.aparece("Sin señal: se sigue intentando", 60),
                   f"Sin señal, la emergencia «{texto}» queda guardada y se sigue intentando")
            if texto == "Primera":
                c.tocar("Volver al inicio")
        c.captura("emergencia-sin-senal")
        exigir(emergencias(dni)[:2] == (1, 1), "Mientras no hay señal, al servidor no le llega nada")
    finally:
        modo_avion(False)
    llego = esperar_a(lambda: emergencias(dni)[2], 240,
                      "Al volver la señal suena una alarma nueva en el servidor", pausa=3.0)
    exigir(re.fullmatch(r"segunda · pulsó también a las \d\d:\d\d · primera", llego) is not None,
           f"Lleva lo que escribió las dos veces: «{llego}»")
    exigir(emergencias(dni)[:2] == (2, 2), "Las dos pulsaciones llegaron como una sola emergencia")
    exigir(c.aparece("Recibida", 60), "Y la pantalla pasa a «Recibida»")
    c.captura("emergencia-al-volver-la-senal")
    time.sleep(10)
    exigir(AVISO_LLEGO not in avisos_del_celular(),
           "Tampoco suena al volver la señal, porque la pantalla ya se lo muestra")


# Con qué tipo de servicio suena la alarma (logica/TipoAlarma.kt).
DE_ALARMA, CORTO = 1024, 2048


def alarma():
    """Con qué tipo de servicio está la alarma ahora mismo (0: ninguno) y si de verdad se oye.

    No basta con que el servicio esté encendido: Android tiene que tener un sonido de alarma de la app
    en marcha y sin silenciar.
    """
    servicio = adb("shell", "dumpsys", "activity", "services", ALARMA)
    tipo = re.search(r"isForeground=true.*?types=(?:0x)?([0-9A-Fa-f]+)", servicio)
    uid = re.search(r"\b(?:userId|uid|appId)=(\d+)", adb("shell", "dumpsys", "package", PAQUETE)).group(1)
    lineas = [linea for linea in adb("shell", "dumpsys", "audio").splitlines()
              if f"u/pid:{uid}/" in linea and "state:started" in linea and "USAGE_ALARM" in linea]
    muda = re.compile(r"mutedState:\S*(master|streamVolume|streamMute|appOps|clientVolume)")
    return int(tipo.group(1), 16) if tipo else 0, any(not muda.search(linea) for linea in lineas)


def con_la_app_cerrada(c, tipo, texto):
    """La alarma sin ninguna pantalla de la app ni el envío del turno.

    La enciende la prueba, no su hora: comprueba que Android acepte ese tipo de servicio y que se oiga
    con la app cerrada, no que la alarma programada llegue a tiempo.
    """
    c.cerrar()
    adb("shell", "su", "0", "am", "start-foreground-service", "-n", ALARMA,
        "--es", "titulo", "Prueba", "--el", "duracion", "30000")
    esperar_a(lambda: alarma() == (tipo, True), 15, texto, pausa=0.5)
    time.sleep(15)
    exigir(alarma() == (tipo, True), "A los 15 segundos sigue sonando")
    esperar_a(lambda: alarma() == (0, False), 40, "Y se calla sola al terminar su tiempo", pausa=1.0)


def probar_alarma(c):
    """La alarma y el ajuste de batería, con lo que exige Google Play (D286)."""
    decir("--- La alarma, sin «Alarmas y recordatorios» ni la batería sin restricciones")
    adb("shell", "appops", "set", PAQUETE, "SCHEDULE_EXACT_ALARM", "deny")
    adb("shell", "cmd", "deviceidle", "whitelist", f"-{PAQUETE}")
    con_la_app_cerrada(c, CORTO, "Se oye, con el servicio corto")

    decir("--- La alarma, con la batería sin restricciones")
    c.abrir()
    c.tocar("Revisión del celular", 90)
    c.hallar("Abrir los ajustes de batería", 60)
    c.captura("revision-bateria")
    c.tocar("Abrir los ajustes de batería")
    esperar_a(lambda: "com.android.settings" in "".join(
        linea for linea in adb("shell", "dumpsys", "activity", "activities").splitlines()
        if "ResumedActivity" in linea), 20, "El botón de la batería abre los ajustes del celular")
    c.captura("ajustes-de-bateria")
    # Lo que haría el agente en esa pantalla.
    adb("shell", "cmd", "deviceidle", "whitelist", f"+{PAQUETE}")
    adb("shell", "input", "keyevent", "BACK")
    c.hallar("Android no cerrará la app para ahorrar batería.", 60)
    decir("✔ Al volver, la revisión ya da por lista la batería")
    c.tocar("Probar la alarma (5 segundos)")
    esperar_a(lambda: alarma() == (DE_ALARMA, True), 5, "Se oye con la app a la vista", pausa=0.2)
    con_la_app_cerrada(c, DE_ALARMA, "Se oye, con el tipo de las alarmas")

    decir("--- La alarma, solo con «Alarmas y recordatorios»")
    adb("shell", "cmd", "deviceidle", "whitelist", f"-{PAQUETE}")
    adb("shell", "appops", "set", PAQUETE, "SCHEDULE_EXACT_ALARM", "allow")
    con_la_app_cerrada(c, DE_ALARMA, "Se oye, con el tipo de las alarmas")


def activar(c, dni, codigo, su_turno="Tu próximo turno"):
    c.abrir()
    c.hallar("Activar este celular", 90)
    c.escribir(0, dni)
    c.escribir(1, codigo)
    c.tocar("Activar este celular")
    c.hallar("Uso de tu ubicación", 60)
    c.tocar("He leído y entiendo este aviso", 90)
    c.tocar("Acepto")
    c.hallar("Revisión del celular", 60)
    c.tocar("Continuar", 90)
    c.hallar(su_turno, 60)


def probar_empezar_turno(c, consola, app_nueva, turnos):
    """Quien abre la app en su turno lo empieza él: hasta que lo toca no se envía nada (D289)."""
    decir("--- Otro agente abre la app en pleno turno")
    turno, inicio = [t for t in turnos if t[1] <= datetime.now(LIMA)][-1]
    dni = dni_de(OTRA_SEDE, turno)
    sql(programar(dni, OTRA_SEDE, turno, inicio))
    # Como en un celular nuevo: sin nada del agente anterior.
    adb("uninstall", PAQUETE)
    c.instalar(app_nueva, encima=False)
    activar(c, dni, consola.codigo(dni), "Tu turno de ahora")
    c.hallar("Empezar mi turno", 60)
    c.captura("empezar-mi-turno")
    time.sleep(10)
    exigir(not c.enviando(), "Con la app abierta en su turno, el envío no empieza solo")
    c.cerrar()
    c.abrir()
    c.hallar("Empezar mi turno", 90)
    exigir(not c.enviando() and ubicaciones(dni) == 0, "Al abrirla otra vez, tampoco")
    c.tocar("Empezar mi turno")
    esperar_a(c.enviando, 30, "Al tocar «Empezar mi turno» empieza el envío")
    esperar_a(lambda: ubicaciones(dni) > 0, 200, "El servidor recibe su ubicación")
    exigir("Empezar mi turno" not in c.todo(), "Ya empezado, el botón desaparece")
    c.captura("turno-empezado")
    c.cerrar()
    recibidas = ubicaciones(dni)
    c.abrir()
    esperar_a(c.enviando, 60, "Si se cerró la app, al abrirla sigue sola, sin volver a tocarlo")
    esperar_a(lambda: ubicaciones(dni) > recibidas, 200, "Y el servidor la sigue recibiendo")


def probar(c, app_de_hoy, app_nueva):
    entra, sale, turnos = preparar()
    latitud, longitud = (
        float(n) for n in sql(f"SELECT latitud, longitud FROM sede WHERE codigo = '{SEDE}'").split("|"))

    def al_norte(metros):
        return latitud + metros / METROS_POR_GRADO, longitud

    consola = Consola()
    consola.entrar()
    esperar_a(lambda: puesto(entra), 90, "El servidor creó solo el puesto del turno que viene (D264)")
    otro = OtroCelular(sale, consola.codigo(sale))
    exigir(otro.enviar(latitud, longitud)["seguir"] is True,
           "El agente que sale está en su puesto y su celular envía su ubicación")

    decir("--- La app que hoy tienen los agentes")
    gps = Gps(*al_norte(300))
    gps.start()
    c.instalar(app_de_hoy, encima=False)
    antes = c.version()
    activar(c, entra, consola.codigo(entra))
    textos = c.todo()
    c.captura("app-de-hoy")
    exigir("Tu próximo turno" in textos, f"La app {antes[1]} funciona con el servidor nuevo")
    exigir("Reportar mi llegada" not in textos, f"La app {antes[1]} todavía no ofrece marcar tan temprano")

    decir("--- La app nueva, instalada encima")
    c.instalar(app_nueva, encima=True)
    ahora = c.version()
    exigir(ahora[0] > antes[0], f"Se actualizó de {antes[1]} a {ahora[1]}")
    c.abrir()
    c.hallar("¿Ya llegaste a tu puesto?", 90)
    decir("✔ Sigue activado después de actualizar y ya ofrece marcar la llegada")
    c.captura("app-nueva-una-hora-antes")
    exigir(not c.enviando(), "Antes de marcar no se envía su ubicación (regla 8)")

    decir("--- Marca a 300 metros de la sede")
    c.tocar("Reportar mi llegada")
    c.hallar("Todavía estás fuera de la zona de la sede", 90)
    c.captura("lejos-de-la-sede")
    exigir(puesto(entra)[0] == "PENDIENTE", "Lejos de la sede, el servidor no valida la llegada")
    exigir(not c.enviando(), "Y su ubicación no se sigue enviando")

    decir("--- Marca en la sede")
    gps.punto = al_norte(5)
    time.sleep(3)
    # A los pocos segundos, como quien se acercó y vuelve a tocar: Android todavía tiene guardada la
    # ubicación de antes, y la app no debe usarla (hallazgo 200).
    c.tocar("Intentar de nuevo", 60)
    exigir(c.aparece("Llegada validada", 40), "Al volver a tocar vale dónde está en ese momento")
    recibidas = ubicaciones(entra)
    c.captura("llegada-validada")
    estado, antes_de_hora = puesto(entra)
    exigir(estado == "VALIDADO" and antes_de_hora > 600,
           f"La llegada quedó validada {antes_de_hora // 60} minutos antes del turno")
    c.tocar("Volver al inicio")
    c.hallar("Tu llegada está registrada.", 60)
    exigir("Reportar mi llegada" not in c.todo(), "Ya registrada la llegada, el botón desaparece")
    c.captura("inicio-ya-relevado")
    esperar_a(c.enviando, 30, "El celular empezó a enviar su ubicación")
    esperar_a(lambda: ubicaciones(entra) > recibidas, 200, "El servidor recibe su ubicación")

    decir("--- Cierra la app y la vuelve a abrir")
    c.cerrar()
    recibidas = ubicaciones(entra)
    c.abrir()
    esperar_a(c.enviando, 60, "Al abrirla, vuelve a enviar su ubicación")
    esperar_a(lambda: ubicaciones(entra) > recibidas, 200, "El servidor la recibe otra vez")

    decir("--- El agente que sale se va antes de la hora")
    otro.enviar(*al_norte(400))
    time.sleep(2)
    exigir(otro.enviar(*al_norte(410))["seguir"] is False,
           "El celular de quien ya fue relevado deja de enviar")
    relevo = sql(f"""
        SELECT ent.dni FROM salida_por_relevo s JOIN agente ag ON ag.id = s.agente_id
          JOIN relevo r ON r.id = s.entrante_id JOIN asignacion a ON a.id = r.asignacion_id
          JOIN agente ent ON ent.id = a.agente_id WHERE ag.dni = '{sale}'""")
    exigir(relevo == entra, "Quedó anotado quién lo relevó")
    alertas = sql(f"""
        SELECT count(*) FROM alerta al JOIN agente ag ON ag.id = al.agente_id
         WHERE ag.dni IN ('{sale}', '{entra}') AND al.tipo = 'FUERA_GEOCERCA'""")
    exigir(alertas == "0", "No hubo ninguna alerta por irse")

    probar_emergencia(c, consola, entra, gps.punto)
    probar_alarma(c)
    probar_empezar_turno(c, consola, app_nueva, turnos)
    exigir(not c.caidas(), "La app no se cerró sola en ningún momento")


def main():
    SALIDA.mkdir(parents=True, exist_ok=True)
    c = Celular()
    try:
        probar(c, sys.argv[1], sys.argv[2])
    except Exception as e:  # cualquier falla se muestra con lo que había en la pantalla
        if not isinstance(e, Falla):
            traceback.print_exc()
        print(f"::error::{type(e).__name__}: {e}", flush=True)
        c.captura("al-fallar")
        try:
            print("En la pantalla:", [n.texto for n in c.nodos() if n.texto], flush=True)
        except Falla:
            print("La pantalla no se pudo leer", flush=True)
        print(c.caidas() or "Sin caídas de la app en el registro", flush=True)
        sys.exit(1)
    decir("Todo en orden")


if __name__ == "__main__":
    main()
