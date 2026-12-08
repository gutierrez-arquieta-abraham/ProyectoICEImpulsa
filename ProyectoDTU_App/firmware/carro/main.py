# -------------------------------------------------------------------------
# main.py (carro) - Coche de riego: control remoto por Wi-Fi o Bluetooth (BLE)
# y seguimiento de rutas recibidas como objetos JSON desde la app Android.
# Proyecto DTU / ICE Impulsa
#
# Sube al ESP32 del carro: main.py, config.py, wifi.py, servidor_http.py, ble_uart.py, menu_wifi.py y nube.py
#
# Hardware supuesto (cambia los pines en config.py):
#   - Puente H L298N para dos motores DC (tracción diferencial)
#   - GPS NEO-6M/M8N por UART
#   - Brújula QMC5883L (GY-271) por I2C
#   - Relevador para la bomba de riego
#
# API (puerto 80):
#   GET  /api/estado          -> modo, GPS, rumbo, avance de la ruta, riego
#   POST /api/mover           -> {"direccion": "adelante|atras|izquierda|derecha|alto", "velocidad": 0-100}
#   POST /api/riego           -> {"encendido": true|false}
#   POST /api/claxon          -> {"encendido": true|false}
#   GET  /api/ruta            -> ruta guardada (JSON)
#   POST /api/ruta            -> guarda una ruta (ver docs/protocolo_json.md)
#   POST /api/ruta/iniciar    -> empieza a seguir la ruta desde el primer punto
#   POST /api/ruta/detener    -> detiene el seguimiento
#
# Bluetooth LE (servicio UART, nombre "Carrito_ESP32"), un carácter por orden:
#   f adelante · b atrás · l izquierda · r derecha · s alto
#   0-9, q  velocidad (0, 75, 100, 125, 150, 175, 200, 215, 230, 245, 255 de 255)
#   W bomba encendida · w bomba apagada   (también p / o)
#   V claxon encendido · v claxon apagado
#   e estado ahora
# Mientras hay un teléfono conectado, el carro manda cada BLE_INTERVALO_S el JSON
# de /api/estado en una línea que empieza con "{" y termina en "\n" (los ecos de
# las órdenes siguen siendo un solo carácter).
# (mismo protocolo que Carro/main.py del equipo y las apps tipo "BT RC Car")
# Por BLE la orden se mantiene hasta recibir "s" o hasta que se desconecta el teléfono.
# -------------------------------------------------------------------------
from machine import Pin, PWM, UART, I2C
from time import sleep, ticks_ms, ticks_diff
import math
import ujson
from wifi import ConexionWiFi

try:
    import menu_wifi
except ImportError:
    menu_wifi = None
from servidor_http import ServidorHTTP

try:
    from ble_uart import BLEUART
except ImportError:
    BLEUART = None

try:
    from nube import Nube
except ImportError:
    Nube = None

try:
    import config
except ImportError:
    raise SystemExit("Falta config.py: copia config_ejemplo.py como config.py y llena tus datos")

ARCHIVO_RUTA = "ruta.json"

# Tabla de velocidades del control BLE (escala 0-255 del Carrito_ESP32)
VELOCIDADES_BLE = {"0": 0, "1": 75, "2": 100, "3": 125, "4": 150, "5": 175,
                   "6": 200, "7": 215, "8": 230, "9": 245, "q": 255}
DIRECCIONES_BLE = {"f": "adelante", "b": "atras", "l": "izquierda", "r": "derecha", "s": "alto"}


# =========================================================================
# ACTUADORES
# =========================================================================
class Motor:
    def __init__(self, pin_en, pin_a, pin_b, invertido=False):
        self.en = PWM(Pin(pin_en), freq=1000)
        self.a = Pin(pin_a, Pin.OUT)
        self.b = Pin(pin_b, Pin.OUT)
        self.invertido = invertido
        self.mover(0)

    def mover(self, velocidad):
        """velocidad de -100 (reversa) a 100 (adelante)."""
        velocidad = max(-100, min(100, velocidad))
        if self.invertido:
            velocidad = -velocidad
        self.a.value(1 if velocidad > 0 else 0)
        self.b.value(1 if velocidad < 0 else 0)
        self.en.duty_u16(int(abs(velocidad) * 65535 / 100))


class Traccion:
    def __init__(self, izquierdo, derecho):
        self.izq = izquierdo
        self.der = derecho

    def aplicar(self, vel_izq, vel_der):
        self.izq.mover(vel_izq)
        self.der.mover(vel_der)

    def alto(self):
        self.aplicar(0, 0)

    def direccion(self, nombre, velocidad):
        v = velocidad
        tabla = {"adelante": (v, v), "atras": (-v, -v),
                 "izquierda": (-v, v), "derecha": (v, -v), "alto": (0, 0)}
        if nombre not in tabla:
            return False
        self.aplicar(*tabla[nombre])
        return True


class Salida:
    """Relevador o actuador de encendido/apagado (bomba de riego, claxon)."""
    def __init__(self, pin, activo_en_alto=True):
        self.pin = Pin(pin, Pin.OUT)
        self.activo_en_alto = activo_en_alto
        self.encendida = False
        self.apagar()

    def encender(self):
        self.pin.value(1 if self.activo_en_alto else 0)
        self.encendida = True

    def apagar(self):
        self.pin.value(0 if self.activo_en_alto else 1)
        self.encendida = False


Bomba = Salida


# =========================================================================
# SENSORES
# =========================================================================
class GPS:
    """Lee frases NMEA ($GPRMC/$GNRMC y $GPGGA/$GNGGA) sin bloquear."""

    def __init__(self, uart_id, rx, tx, baudios=9600):
        self.uart = UART(uart_id, baudrate=baudios, rx=rx, tx=tx)
        self.buffer = b""
        self.lat = None
        self.lon = None
        self.fix = False
        self.satelites = 0
        self.ultimo_fix = 0

    @staticmethod
    def _grados(valor, hemisferio):
        if not valor:
            return None
        punto = valor.index(".")
        grados = float(valor[:punto - 2]) + float(valor[punto - 2:]) / 60
        return -grados if hemisferio in ("S", "W") else grados

    def actualizar(self):
        n = self.uart.any()
        if n:
            self.buffer += self.uart.read(n)
        while b"\n" in self.buffer:
            linea, self.buffer = self.buffer.split(b"\n", 1)
            try:
                self._procesar(linea.decode().strip())
            except Exception:
                pass    # frase incompleta o corrupta
        if len(self.buffer) > 512:
            self.buffer = b""
        if self.fix and ticks_diff(ticks_ms(), self.ultimo_fix) > 3000:
            self.fix = False    # más de 3 s sin posición válida

    def _procesar(self, frase):
        campos = frase.split("*")[0].split(",")
        tipo = campos[0][3:]
        if tipo == "RMC" and len(campos) > 6:
            if campos[2] == "A":
                self.lat = self._grados(campos[3], campos[4])
                self.lon = self._grados(campos[5], campos[6])
                self.fix = True
                self.ultimo_fix = ticks_ms()
            else:
                self.fix = False
        elif tipo == "GGA" and len(campos) > 7:
            self.satelites = int(campos[7] or 0)


class Brujula:
    """QMC5883L (GY-271). Regresa el rumbo en grados (0 = norte, 90 = este)."""
    DIRECCION = 0x0D

    def __init__(self, i2c, offset_x=0, offset_y=0, declinacion=0.0, giro=0.0):
        self.i2c = i2c
        self.offset_x = offset_x
        self.offset_y = offset_y
        self.declinacion = declinacion
        self.giro = giro    # corrige cómo quedó montado el módulo en el carro
        self.disponible = False
        try:
            self.i2c.writeto_mem(self.DIRECCION, 0x0B, b"\x01")
            self.i2c.writeto_mem(self.DIRECCION, 0x09, b"\x1D")   # continuo, 200 Hz, 8 G, OSR 512
            self.disponible = True
        except OSError:
            print("Brújula QMC5883L no encontrada en I2C")

    @staticmethod
    def _int16(lo, hi):
        v = lo | (hi << 8)
        return v - 65536 if v > 32767 else v

    def rumbo(self):
        if not self.disponible:
            return None
        try:
            d = self.i2c.readfrom_mem(self.DIRECCION, 0x00, 6)
        except OSError:
            return None
        x = self._int16(d[0], d[1]) - self.offset_x
        y = self._int16(d[2], d[3]) - self.offset_y
        angulo = math.degrees(math.atan2(y, x)) + self.declinacion + self.giro
        return angulo % 360


# =========================================================================
# NAVEGACIÓN
# =========================================================================
RADIO_TIERRA = 6371000.0


def distancia_m(lat1, lon1, lat2, lon2):
    f1, f2 = math.radians(lat1), math.radians(lat2)
    df = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(df / 2) ** 2 + math.cos(f1) * math.cos(f2) * math.sin(dl / 2) ** 2
    return 2 * RADIO_TIERRA * math.asin(math.sqrt(a))


def rumbo_hacia(lat1, lon1, lat2, lon2):
    f1, f2 = math.radians(lat1), math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(f2)
    x = math.cos(f1) * math.sin(f2) - math.sin(f1) * math.cos(f2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def validar_ruta(ruta):
    if not isinstance(ruta, dict):
        return "la ruta debe ser un objeto JSON"
    puntos = ruta.get("puntos")
    if not isinstance(puntos, list) or not puntos:
        return "la ruta no tiene puntos"
    for i, p in enumerate(puntos):
        try:
            lat, lon = float(p["lat"]), float(p["lon"])
        except (KeyError, TypeError, ValueError):
            return "punto {} sin lat/lon válidos".format(i + 1)
        if not (-90 <= lat <= 90 and -180 <= lon <= 180):
            return "punto {} fuera de rango".format(i + 1)
    if ruta.get("riego", "en_puntos") not in ("en_puntos", "continuo", "apagado"):
        return "modo de riego inválido"
    return None


class Navegador:
    def __init__(self, traccion, bomba, gps, brujula):
        self.traccion = traccion
        self.bomba = bomba
        self.gps = gps
        self.brujula = brujula
        self.ruta = None
        self.indice = 0
        self.activo = False
        self.regando_hasta = 0
        self.mensaje = "sin ruta"
        self.dist_siguiente = None

    def cargar(self, ruta):
        self.detener()
        self.ruta = ruta
        self.indice = 0
        self.mensaje = "ruta cargada ({} puntos)".format(len(ruta["puntos"]))

    def iniciar(self):
        if not self.ruta:
            return "no hay ruta cargada"
        self.indice = 0
        self.activo = True
        self.regando_hasta = 0
        if self.ruta.get("riego") == "continuo":
            self.bomba.encender()
        self.mensaje = "siguiendo ruta"
        return None

    def detener(self, mensaje="detenido"):
        self.activo = False
        self.regando_hasta = 0
        self.traccion.alto()
        self.bomba.apagar()
        self.mensaje = mensaje

    def paso(self):
        """Se llama en cada vuelta del ciclo principal."""
        if not self.activo:
            return
        ruta = self.ruta
        # Riego en un punto: el carro espera detenido sin bloquear el ciclo
        if self.regando_hasta:
            if ticks_diff(self.regando_hasta, ticks_ms()) > 0:
                return
            self.regando_hasta = 0
            self.bomba.apagar()
            self._siguiente_punto()
            return
        if not self.gps.fix or self.gps.lat is None:
            self.traccion.alto()
            self.mensaje = "esperando señal GPS"
            return
        rumbo = self.brujula.rumbo()
        if rumbo is None:
            self.detener("brújula sin lectura")
            return

        punto = ruta["puntos"][self.indice]
        self.dist_siguiente = distancia_m(self.gps.lat, self.gps.lon, punto["lat"], punto["lon"])
        if self.dist_siguiente <= ruta.get("tolerancia_m", 3):
            self.traccion.alto()
            segundos = punto.get("riego_s", 0)
            if ruta.get("riego", "en_puntos") == "en_puntos" and segundos > 0:
                self.bomba.encender()
                self.regando_hasta = ticks_ms() + int(segundos * 1000)
                self.mensaje = "regando en punto {}".format(self.indice + 1)
            else:
                self._siguiente_punto()
            return

        objetivo = rumbo_hacia(self.gps.lat, self.gps.lon, punto["lat"], punto["lon"])
        error = (objetivo - rumbo + 540) % 360 - 180        # -180..180, positivo = girar a la derecha
        base = ruta.get("velocidad", 60)
        if abs(error) > 50:
            giro = max(35, base // 2)
            self.traccion.aplicar(giro if error > 0 else -giro, -giro if error > 0 else giro)
        else:
            correccion = error * config.GANANCIA_GIRO
            self.traccion.aplicar(base + correccion, base - correccion)
        self.mensaje = "hacia punto {} ({:.1f} m)".format(self.indice + 1, self.dist_siguiente)

    def _siguiente_punto(self):
        self.indice += 1
        if self.indice >= len(self.ruta["puntos"]):
            self.detener("ruta terminada")


# =========================================================================
# CONTROLADOR (API para la app)
# =========================================================================
class ControladorCarro:
    TIEMPO_HOMBRE_MUERTO_MS = 1000      # sin órdenes de la app por 1 s -> se detiene

    def __init__(self, traccion, bomba, gps, brujula, navegador, wifi=None, servidor=None, ble=None,
                 claxon=None, nube=None):
        self.traccion = traccion
        self.bomba = bomba
        self.gps = gps
        self.brujula = brujula
        self.nav = navegador
        self.wifi = wifi
        self.servidor = servidor
        self.ble = ble
        self.claxon = claxon
        self.nube = nube
        self.ultima_orden_manual = 0
        self.en_manual = False
        self.manual_ble = False          # por BLE no aplica el hombre muerto (protocolo f/b/l/r/s)
        self.ultimo_estado_ble = 0
        self.estado_ble_cada_ms = int(getattr(config, "BLE_INTERVALO_S", 2) * 1000)
        self.pedir_estado_ble = False
        self.vel_ble = getattr(config, "VELOCIDAD_INICIAL", 200)   # 0-255
        self.dir_ble = "alto"
        self._cargar_ruta_guardada()
        if servidor is not None:
            servidor.ruta("GET", "/api/estado", self.api_estado)
            servidor.ruta("POST", "/api/mover", self.api_mover)
            servidor.ruta("POST", "/api/riego", self.api_riego)
            servidor.ruta("POST", "/api/claxon", self.api_claxon)
            servidor.ruta("GET", "/api/ruta", self.api_obtener_ruta)
            servidor.ruta("POST", "/api/ruta", self.api_guardar_ruta)
            servidor.ruta("POST", "/api/ruta/iniciar", self.api_iniciar)
            servidor.ruta("POST", "/api/ruta/detener", self.api_detener)

    def _cargar_ruta_guardada(self):
        try:
            with open(ARCHIVO_RUTA) as f:
                ruta = ujson.load(f)
            if validar_ruta(ruta) is None:
                self.nav.cargar(ruta)
                print("Ruta guardada cargada:", ruta.get("nombre"))
        except (OSError, ValueError):
            pass

    # ---------------- endpoints ----------------
    def api_estado(self, _):
        if self.nav.activo:
            modo = "ruta"
        elif self.en_manual:
            modo = "manual"
        else:
            modo = "detenido"
        rumbo = self.brujula.rumbo()
        return 200, {
            "dispositivo": "dtu_carro",
            "modo": modo,
            "mensaje": self.nav.mensaje,
            "gps": {"fix": self.gps.fix, "lat": self.gps.lat, "lon": self.gps.lon,
                    "satelites": self.gps.satelites},
            "rumbo": None if rumbo is None else round(rumbo, 1),
            "ruta": {"nombre": self.nav.ruta.get("nombre") if self.nav.ruta else None,
                     "punto_actual": self.nav.indice + 1 if self.nav.ruta else 0,
                     "total_puntos": len(self.nav.ruta["puntos"]) if self.nav.ruta else 0,
                     "distancia_siguiente_m": None if self.nav.dist_siguiente is None
                     else round(self.nav.dist_siguiente, 1)},
            "riego": self.bomba.encendida,
            "wifi_rssi": self.wifi.rssi() if self.wifi else None,
            "ble_conectado": bool(self.ble and self.ble.conectado),
        }

    def api_mover(self, datos):
        datos = datos or {}
        if self.nav.activo:
            self.nav.detener("control manual")      # tomar el control detiene la ruta
        velocidad = int(datos.get("velocidad", 70))
        if not self.traccion.direccion(datos.get("direccion"), velocidad):
            return 400, {"error": "dirección inválida"}
        self.en_manual = datos.get("direccion") != "alto"
        self.manual_ble = False
        self.ultima_orden_manual = ticks_ms()
        return 200, {"ok": True}

    def api_riego(self, datos):
        if (datos or {}).get("encendido"):
            self.bomba.encender()
        else:
            self.bomba.apagar()
        return 200, {"ok": True, "riego": self.bomba.encendida}

    def api_claxon(self, datos):
        if self.claxon is None:
            return 404, {"error": "sin claxon (PIN_CLAXON en config.py)"}
        if (datos or {}).get("encendido"):
            self.claxon.encender()
        else:
            self.claxon.apagar()
        return 200, {"ok": True, "claxon": self.claxon.encendida}

    def api_obtener_ruta(self, _):
        if not self.nav.ruta:
            return 404, {"error": "no hay ruta guardada"}
        return 200, self.nav.ruta

    def api_guardar_ruta(self, ruta):
        error = validar_ruta(ruta)
        if error:
            return 400, {"error": error}
        with open(ARCHIVO_RUTA, "w") as f:
            ujson.dump(ruta, f)
        self.nav.cargar(ruta)
        return 200, {"ok": True, "puntos": len(ruta["puntos"])}

    def api_iniciar(self, _):
        self.en_manual = False
        error = self.nav.iniciar()
        if error:
            return 400, {"error": error}
        return 200, {"ok": True}

    def api_detener(self, _):
        self.nav.detener()
        self.en_manual = False
        return 200, {"ok": True}

    # ---------------- Bluetooth LE ----------------
    def procesar_ble(self, cmd):
        # V/v y W/w distinguen mayúsculas (encender/apagar); el resto no.
        if cmd in ("e", "E"):
            self.pedir_estado_ble = True
            return
        if cmd in ("W", "p", "P"):
            self.bomba.encender()
        elif cmd in ("w", "o", "O"):
            self.bomba.apagar()
        elif cmd in ("V", "v"):
            if self.claxon is not None:
                self.claxon.encender() if cmd == "V" else self.claxon.apagar()
        else:
            self._mover_ble(cmd.lower())
            return
        self.ble.enviar(cmd)

    def _mover_ble(self, c):
        if c in DIRECCIONES_BLE:
            if self.nav.activo:
                self.nav.detener("control manual (BLE)")
            self.dir_ble = DIRECCIONES_BLE[c]
            self._aplicar_ble()
        elif c in VELOCIDADES_BLE:
            self.vel_ble = VELOCIDADES_BLE[c]
            if self.dir_ble != "alto":
                self._aplicar_ble()        # cambia la velocidad sin soltar la flecha
        else:
            return                          # ignora \r, \n y caracteres desconocidos
        self.ble.enviar(c)                  # eco: confirma la orden a la app

    def _aplicar_ble(self):
        self.traccion.direccion(self.dir_ble, self.vel_ble * 100 // 255)
        self.en_manual = self.dir_ble != "alto"
        self.manual_ble = self.en_manual

    def _estado_por_ble(self):
        if not self.ble.conectado:
            return
        if not self.pedir_estado_ble and ticks_diff(ticks_ms(), self.ultimo_estado_ble) < self.estado_ble_cada_ms:
            return
        self.pedir_estado_ble = False
        self.ultimo_estado_ble = ticks_ms()
        try:
            self.ble.enviar_linea(ujson.dumps(self.api_estado(None)[1]))
        except Exception as e:
            print("BLE:", e)

    def frenar_ble(self):
        """Se llama al desconectarse el teléfono: el carro no sigue solo."""
        if self.claxon is not None:
            self.claxon.apagar()
        if self.manual_ble:
            self.dir_ble = "alto"
            self.traccion.alto()
            self.en_manual = self.manual_ble = False

    # ---------------- servidor DTU ----------------
    def _enviar_nube(self):
        """Manda el estado al servidor cada NUBE_INTERVALO_S. El envío por HTTPS tarda 1-3 s,
        así que nunca se hace mientras se maneja a mano; en ruta se frena el carro durante el
        envío y Navegador.paso() lo reanuda solo en la siguiente vuelta del ciclo."""
        if self.nube is None or self.wifi is None or self.en_manual:
            return
        if not self.nube.toca_enviar(ticks_ms()):
            return
        if self.nav.activo:
            self.traccion.alto()
        self.nube.quizas_enviar(lambda: self.api_estado(None)[1], self.wifi.wlan.isconnected())

    # ---------------- ciclo principal ----------------
    def iniciar(self):
        while True:
            self.gps.actualizar()
            if self.servidor is not None:
                self.servidor.atender()
            if self.ble is not None:
                for cmd in self.ble.leer_comandos():
                    self.procesar_ble(cmd)
                self._estado_por_ble()
            # Hombre muerto: la app repite la orden mientras se mantiene presionado el botón
            if self.en_manual and not self.manual_ble and ticks_diff(ticks_ms(), self.ultima_orden_manual) > self.TIEMPO_HOMBRE_MUERTO_MS:
                self.traccion.alto()
                self.en_manual = False
            self.nav.paso()
            if self.wifi is not None and not self.nav.activo:
                self.wifi.asegurar_conexion()
            self._enviar_nube()
            sleep(0.05)


if __name__ == "__main__":
    traccion = Traccion(
        Motor(config.MOTOR_IZQ_EN, config.MOTOR_IZQ_IN1, config.MOTOR_IZQ_IN2, config.MOTOR_IZQ_INVERTIDO),
        Motor(config.MOTOR_DER_EN, config.MOTOR_DER_IN3, config.MOTOR_DER_IN4, config.MOTOR_DER_INVERTIDO))
    bomba = Salida(config.PIN_BOMBA, config.BOMBA_ACTIVA_EN_ALTO)
    claxon = None
    if getattr(config, "PIN_CLAXON", None) is not None:
        claxon = Salida(config.PIN_CLAXON, getattr(config, "CLAXON_ACTIVO_EN_ALTO", True))
    gps = GPS(config.GPS_UART, config.GPS_RX, config.GPS_TX, config.GPS_BAUDIOS)
    brujula = Brujula(I2C(0, sda=Pin(config.I2C_SDA), scl=Pin(config.I2C_SCL), freq=400000),
                      config.BRUJULA_OFFSET_X, config.BRUJULA_OFFSET_Y,
                      config.DECLINACION, config.BRUJULA_GIRO)
    navegador = Navegador(traccion, bomba, gps, brujula)

    wifi = None
    servidor = None
    clave_nube = getattr(config, "NUBE_CLAVE", "")
    if getattr(config, "USAR_WIFI", True):
        # Menú por la terminal de Thonny (cable USB): credenciales solo en RAM.
        # Si nadie escribe en MENU_ESPERA_S segundos, se usa config.py.
        eleccion = menu_wifi.preguntar(config, "dtu-carro", pedir_clave_nube=True) if menu_wifi else None
        if eleccion is None:
            if getattr(config, "SSID", ""):
                wifi = ConexionWiFi(config.SSID, getattr(config, "PASSWORD", ""), nombre_equipo="dtu-carro")
        else:
            wifi = eleccion["wifi"] if eleccion["usar_wifi"] else None
            clave_nube = eleccion["nube_clave"] or clave_nube
        if wifi is not None and wifi.conectar():
            servidor = ServidorHTTP(80)
            print("En la app, IP del carro:", wifi.ip())

    nube = None
    if wifi is not None and clave_nube and Nube is not None:
        try:
            nube = Nube(config.NUBE_URL, config.NUBE_ID, clave_nube,
                        getattr(config, "NUBE_INTERVALO_S", 30),
                        getattr(config, "NUBE_EXIGIR_CERTIFICADO", True))
        except Exception as e:
            print("Nube desactivada:", e)
    carro = ControladorCarro(traccion, bomba, gps, brujula, navegador, wifi, servidor, claxon=claxon,
                             nube=nube)
    if getattr(config, "USAR_BLE", True) and BLEUART is not None:
        nombre = getattr(config, "BLE_NOMBRE", "Carrito_ESP32")
        carro.ble = BLEUART(nombre, al_desconectar=carro.frenar_ble)
        print("BLE listo. Conecta a '%s'." % nombre)
    carro.iniciar()
