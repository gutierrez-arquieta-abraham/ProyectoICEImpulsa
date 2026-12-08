# -------------------------------------------------------------------------
# main.py (tanque) - Medidor de nivel DTU con API local para la app Android
# Proyecto DTU / ICE Impulsa
#
# Sube al ESP32 del tanque: main.py, config.py, wifi.py, servidor_http.py, menu_wifi.py y nube.py (opcional)
#
# API (puerto 80):
#   GET  /api/estado   -> nivel, distancia, LEDs, alerta, silenciado, señal
#   POST /api/control  -> {"accion": "silenciar" | "reactivar" |
#                                     "probar_buzzer" | "probar_leds"}
# -------------------------------------------------------------------------
from machine import Pin, PWM, time_pulse_us
from time import sleep, sleep_us, ticks_ms, ticks_diff
from wifi import ConexionWiFi

try:
    import menu_wifi
except ImportError:
    menu_wifi = None
from servidor_http import ServidorHTTP

try:
    from nube import Nube
except ImportError:
    Nube = None

try:
    import config
except ImportError:
    raise SystemExit("Falta config.py: copia config_ejemplo.py como config.py y llena tus datos")


class Led:
    def __init__(self, numero_pin):
        self.pin = Pin(numero_pin, Pin.OUT)
        self.apagar()

    def prender(self):
        self.pin.on()

    def apagar(self):
        self.pin.off()


class Buzzer:
    def __init__(self, numero_pin):
        self.pin = PWM(Pin(numero_pin))
        self.pin.freq(2000)
        self.apagar()

    def prender(self):
        self.pin.duty_u16(32768)

    def apagar(self):
        self.pin.duty_u16(0)

    def cambiar_frecuencia(self, frecuencia):
        self.pin.freq(frecuencia)

    def sirena(self):
        self.cambiar_frecuencia(2000)
        self.prender()
        sleep(0.15)
        self.cambiar_frecuencia(1000)
        self.prender()
        sleep(0.15)
        self.cambiar_frecuencia(2000)


class SensorAgua:
    def __init__(self, pin_trig, pin_echo):
        self.trig = Pin(pin_trig, Pin.OUT)
        self.echo = Pin(pin_echo, Pin.IN)
        self.trig.off()

    def medir_distancia(self):
        self.trig.off()
        sleep_us(2)
        self.trig.on()
        sleep_us(10)
        self.trig.off()
        duracion = time_pulse_us(self.echo, 1, 30000)
        if duracion < 0:
            return -1
        return (duracion * 0.0343) / 2


def crear_nube(clave=None):
    """Cliente del servidor DTU, o None si no está configurado (todo lo local sigue igual).
    clave: la escrita en el menú de la terminal (solo RAM); si no, la de config.py."""
    clave = clave or getattr(config, "NUBE_CLAVE", "")
    if not clave or Nube is None:
        return None
    try:
        return Nube(config.NUBE_URL, config.NUBE_ID, clave,
                    getattr(config, "NUBE_INTERVALO_S", 60),
                    getattr(config, "NUBE_EXIGIR_CERTIFICADO", True))
    except Exception as e:
        print("Nube desactivada:", e)
        return None


class ControladorAgua:
    def __init__(self, sensor, leds, buzzer, distancia_vacio, distancia_lleno, wifi=None, servidor=None,
                 nube=None):
        self.sensor = sensor
        self.leds = leds
        self.buzzer = buzzer
        self.distancia_vacio = distancia_vacio
        self.distancia_lleno = distancia_lleno
        self.wifi = wifi
        self.servidor = servidor
        self.nube = nube
        self.silenciado = False
        self.estado = {"distancia_cm": None, "nivel_porcentaje": None,
                       "leds_encendidos": 0, "alerta": "SIN_LECTURA"}
        if servidor is not None:
            servidor.ruta("GET", "/api/estado", self.api_estado)
            servidor.ruta("POST", "/api/control", self.api_control)

    # ---------------- lógica de medición ----------------
    def calcular_nivel(self, distancia):
        nivel = ((self.distancia_vacio - distancia) /
                 (self.distancia_vacio - self.distancia_lleno)) * 100
        return round(min(max(nivel, 0), 100), 2)

    def leds_para_nivel(self, nivel):
        return round((nivel * 9) / 100)     # round(): el 9.º LED sí enciende cerca del 100 %

    def actualizar_leds(self, nivel):
        cantidad = self.leds_para_nivel(nivel)
        for i in range(9):
            if i < cantidad:
                self.leds[i].prender()
            else:
                self.leds[i].apagar()

    def clasificar(self, nivel):
        if nivel <= 10:
            return "NIVEL_BAJO"
        if nivel >= 90:
            return "NIVEL_ALTO"
        return "NORMAL"

    def controlar_buzzer(self, alerta):
        if alerta == "NORMAL":
            self.silenciado = False         # al volver a la normalidad se rearma la alarma
            self.buzzer.apagar()
        elif self.silenciado:
            self.buzzer.apagar()
        elif alerta == "NIVEL_BAJO":
            self.buzzer.prender()
        else:
            self.buzzer.sirena()

    # ---------------- API para la app ----------------
    def api_estado(self, _datos):
        respuesta = {"dispositivo": "dtu_tanque",
                     "silenciado": self.silenciado,
                     "distancia_vacio_cm": self.distancia_vacio,
                     "distancia_lleno_cm": self.distancia_lleno,
                     "wifi_rssi": self.wifi.rssi() if self.wifi else None}
        respuesta.update(self.estado)
        return 200, respuesta

    def api_control(self, datos):
        accion = (datos or {}).get("accion")
        if accion == "silenciar":
            self.silenciado = True
            self.buzzer.apagar()
        elif accion == "reactivar":
            self.silenciado = False
        elif accion == "probar_buzzer":
            self.buzzer.prender()
            sleep(0.3)
            self.buzzer.apagar()
        elif accion == "probar_leds":
            for led in self.leds:
                led.prender()
                sleep(0.08)
            sleep(0.3)
            for led in self.leds:
                led.apagar()
        else:
            return 400, {"error": "acción desconocida", "acciones": ["silenciar", "reactivar", "probar_buzzer", "probar_leds"]}
        return 200, {"ok": True, "accion": accion, "silenciado": self.silenciado}

    # ---------------- ciclo principal ----------------
    def iniciar(self):
        while True:
            distancia = self.sensor.medir_distancia()
            if distancia >= 0:
                nivel = self.calcular_nivel(distancia)
                alerta = self.clasificar(nivel)
                self.actualizar_leds(nivel)
                self.controlar_buzzer(alerta)
                self.estado = {"distancia_cm": round(distancia, 2), "nivel_porcentaje": nivel,
                               "leds_encendidos": self.leds_para_nivel(nivel), "alerta": alerta}
                print("Distancia:", round(distancia, 1), "cm | Nivel:", nivel, "% |", alerta)
            else:
                self.buzzer.apagar()
                self.estado["alerta"] = "ERROR_SENSOR"
                print("Error de lectura del sensor")

            # Atiende a la app varias veces por ciclo para responder rápido
            for _ in range(4):
                if self.servidor is not None:
                    self.servidor.atender()
                sleep(0.05)
            if self.wifi is not None:
                conectado = self.wifi.asegurar_conexion()
                if self.nube is not None:
                    # Cada NUBE_INTERVALO_S, y de inmediato si cambió la alerta
                    cambio = self.estado.get("alerta") != getattr(self, "_alerta_enviada", None)
                    if self.nube.quizas_enviar(lambda: self.api_estado(None)[1], conectado, forzar=cambio):
                        self._alerta_enviada = self.estado.get("alerta")


if __name__ == "__main__":
    leds = [Led(p) for p in (21, 19, 18, 5, 17, 16, 4, 2, 15)]
    buzzer = Buzzer(25)
    sensor = SensorAgua(23, 22)

    # Menú por la terminal de Thonny (cable USB): credenciales solo en RAM.
    # Si nadie escribe en MENU_ESPERA_S segundos, se usa config.py.
    eleccion = menu_wifi.preguntar(config, "dtu-tanque", pedir_clave_nube=True) if menu_wifi else None
    wifi = None
    servidor = None
    if eleccion is None:
        if getattr(config, "SSID", ""):
            wifi = ConexionWiFi(config.SSID, getattr(config, "PASSWORD", ""), nombre_equipo="dtu-tanque")
    elif eleccion["usar_wifi"]:
        wifi = eleccion["wifi"]
    if wifi is not None and wifi.conectar():
        servidor = ServidorHTTP(80)
        print("En la app, IP del tanque:", wifi.ip())
    clave_nube = eleccion["nube_clave"] if eleccion else None

    medidor = ControladorAgua(sensor, leds, buzzer,
                              distancia_vacio=config.DISTANCIA_VACIO,
                              distancia_lleno=config.DISTANCIA_LLENO,
                              wifi=wifi, servidor=servidor,
                              nube=crear_nube(clave_nube) if wifi is not None else None)
    medidor.iniciar()
