# -------------------------------------------------------------------------
# menu_wifi.py - Menú en la terminal (Thonny, por cable USB) para conectar el
# ESP32 a una red Wi-Fi escribiendo las credenciales en el momento.
# Proyecto DTU / ICE Impulsa
#
# - Las credenciales que escribes aquí viven SOLO en la RAM: no se guardan en
#   la memoria flash. Al reiniciar o desconectar la corriente se borran.
# - Al encender, el equipo espera unos segundos (MENU_ESPERA_S): si presionas
#   ENTER en la terminal de Thonny se abre el menú; si nadie escribe (equipo
#   sin computadora), sigue solo con lo que tenga config.py, o sin Wi-Fi.
# - Thonny muestra lo que escribes: la contraseña se ve en pantalla mientras la
#   tecleas (MicroPython no puede ocultarla). El programa nunca la imprime.
# -------------------------------------------------------------------------
import sys
import time
import network

try:
    import select
except ImportError:
    select = None

from wifi import ConexionWiFi

SEGURIDAD = {0: "abierta", 1: "WEP", 2: "WPA", 3: "WPA2", 4: "WPA/WPA2",
             5: "WPA2-Enterprise", 6: "WPA3", 7: "WPA2/WPA3"}
NO_COMPATIBLE = (5,)    # WPA2-Enterprise (usuario + contraseña institucional): MicroPython no lo soporta


def _hay_tecla(espera_s):
    """True si llega una línea por la terminal antes de espera_s segundos."""
    if select is None:
        return False
    p = select.poll()
    p.register(sys.stdin, select.POLLIN)
    fin = time.ticks_add(time.ticks_ms(), int(espera_s * 1000))
    ultimo = -1
    while time.ticks_diff(fin, time.ticks_ms()) > 0:
        restante = time.ticks_diff(fin, time.ticks_ms()) // 1000 + 1
        if restante != ultimo:
            print("  {} s...".format(restante))
            ultimo = restante
        if p.poll(200):
            sys.stdin.readline()        # consume el ENTER
            return True
    return False


def _leer(texto):
    try:
        return input(texto).strip()
    except (EOFError, KeyboardInterrupt):
        return ""


def revisar_internet():
    """'ok', 'portal' (la red pide iniciar sesión en una página) o 'sin_internet'."""
    import socket
    s = None
    try:
        direccion = socket.getaddrinfo("connectivitycheck.gstatic.com", 80)[0][-1]
        s = socket.socket()
        s.settimeout(6)
        s.connect(direccion)
        s.send(b"GET /generate_204 HTTP/1.0\r\nHost: connectivitycheck.gstatic.com\r\n\r\n")
        linea = s.recv(64).split(b"\r\n")[0]
        return "ok" if b" 204" in linea else "portal"
    except Exception:
        return "sin_internet"
    finally:
        if s:
            s.close()


def _buscar_redes():
    wlan = network.WLAN(network.STA_IF)
    wlan.active(True)
    print("\nBuscando redes de 2.4 GHz...")
    try:
        crudas = wlan.scan()
    except OSError as e:
        print("No se pudo buscar:", e)
        return []
    vistas = {}
    for ssid, _bssid, _canal, rssi, seg, _oculta in crudas:
        nombre = ssid.decode("utf-8", "ignore")
        if nombre and (nombre not in vistas or rssi > vistas[nombre][0]):
            vistas[nombre] = (rssi, seg)
    redes = sorted(vistas.items(), key=lambda r: -r[1][0])[:15]
    if not redes:
        print("No se encontró ninguna red. ¿Hay redes de 2.4 GHz cerca?")
    for i, (nombre, (rssi, seg)) in enumerate(redes, 1):
        nota = "  <- no compatible" if seg in NO_COMPATIBLE else ""
        print("  {:2d}) {:<28} {:>4} dBm  {}{}".format(i, nombre[:28], rssi, SEGURIDAD.get(seg, "tipo %d" % seg), nota))
    return [(n, s) for n, (_r, s) in redes]


def _elegir_red():
    """Devuelve (ssid, seguridad) o None para volver al menú."""
    redes = _buscar_redes()
    if not redes:
        return None
    op = _leer("Número de la red (ENTER = volver): ")
    if not op.isdigit() or not 1 <= int(op) <= len(redes):
        return None
    return redes[int(op) - 1]


def _probar(ssid, password, nombre_equipo):
    wifi = ConexionWiFi(ssid, password, nombre_equipo=nombre_equipo, reintentos=1)
    if wifi.wlan.isconnected():
        wifi.wlan.disconnect()          # tras un reinicio suave puede seguir en la red anterior
    if not wifi.conectar():
        return None
    estado = revisar_internet()
    if estado == "ok":
        print("Internet: OK")
    elif estado == "portal":
        print("Aviso: la red pide iniciar sesión en una página (portal cautivo).")
        print("El ESP32 no puede llenarla: la red local funciona, pero NO el servidor DTU.")
    else:
        print("Aviso: conectado a la red, pero sin salida a internet.")
    return wifi


def preguntar(config, nombre_equipo, pedir_clave_nube=False):
    """Menú de arranque. Devuelve un dict con lo elegido o None si nadie escribió.

    dict: {"ssid", "password", "usar_wifi", "nube_clave", "wifi"}
      usar_wifi False -> sin Wi-Fi (solo Bluetooth / funciones locales)
      wifi            -> la ConexionWiFi ya conectada (o None)
      nube_clave      -> clave del servidor escrita aquí (None = usar config.py)
    """
    if not getattr(config, "MENU_WIFI", True):
        return None
    espera = getattr(config, "MENU_ESPERA_S", 5)
    print("\n=== {} ===".format(nombre_equipo))
    print("Presiona ENTER en la terminal para elegir la red Wi-Fi (no se guarda en la memoria).")
    if not _hay_tecla(espera):
        print("Sin respuesta: se usa config.py.\n")
        return None

    nube_clave = None
    while True:
        print("\n--- Conexión Wi-Fi ---")
        print("  1) Buscar redes")
        print("  2) Escribir el nombre de la red (red oculta)")
        if getattr(config, "SSID", ""):
            print("  3) Usar la red de config.py ({})".format(config.SSID))
        print("  4) Seguir sin Wi-Fi (solo Bluetooth / local)")
        op = _leer("Opción: ")

        if op == "1":
            elegida = _elegir_red()
            if elegida is None:
                continue
            ssid, seg = elegida
            if seg in NO_COMPATIBLE:
                print("Esa red usa WPA2-Enterprise (usuario y contraseña institucional).")
                print("MicroPython no la soporta: usa el hotspot del celular u otra red.")
                continue
            password = "" if seg == 0 else _leer("Contraseña de '{}': ".format(ssid))
        elif op == "2":
            ssid = _leer("Nombre exacto de la red: ")
            if not ssid:
                continue
            password = _leer("Contraseña (ENTER si es abierta): ")
        elif op == "3" and getattr(config, "SSID", ""):
            ssid, password = config.SSID, getattr(config, "PASSWORD", "")
        elif op == "4":
            return {"ssid": "", "password": "", "usar_wifi": False, "nube_clave": None, "wifi": None}
        else:
            continue

        wifi = _probar(ssid, password, nombre_equipo)
        if wifi is None:
            if _leer("No se conectó. ¿Intentar con otra red? (s/n): ").lower() != "n":
                continue
            return {"ssid": "", "password": "", "usar_wifi": False, "nube_clave": None, "wifi": None}

        if pedir_clave_nube:
            dada = _leer("Clave del servidor DTU (ENTER = usar config.py / no usar servidor): ")
            nube_clave = dada or None
        print("Listo. Estas credenciales se borran al reiniciar el equipo.\n")
        return {"ssid": ssid, "password": password, "usar_wifi": True,
                "nube_clave": nube_clave, "wifi": wifi}
