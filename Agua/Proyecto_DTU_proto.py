from machine import Pin, PWM, time_pulse_us
from time import sleep, sleep_us, ticks_ms, ticks_diff
import network
import urequests
import ujson

# Credenciales en un archivo aparte (config.py) para no compartirlas con el código
try:
    from config import SSID, PASSWORD, URL_SERVIDOR
except ImportError:
    SSID = "Totalplay-2.4G-33e0"
    PASSWORD = "CAMBIA_ESTA_CONTRASENA"
    URL_SERVIDOR = "http://192.168.1.100:5000/api/nivel-agua"


# ==========================================
# CLASE LED
# ==========================================
class Led:
    def __init__(self, numero_pin):
        self.pin = Pin(numero_pin, Pin.OUT)
        self.apagar()

    def prender(self):
        self.pin.on()

    def apagar(self):
        self.pin.off()

    def parpadear(self, veces=5, tiempo=0.2):
        for _ in range(veces):
            self.prender()
            sleep(tiempo)
            self.apagar()
            sleep(tiempo)


# ==========================================
# CLASE BUZZER
# ==========================================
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


# ==========================================
# CLASE SENSOR DE AGUA
# ==========================================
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


# ==========================================
# CLASE CONEXION WIFI Y JSON
# ==========================================
class ComunicacionWiFi:
    # Texto para cada estado que reporta wlan.status()
    ESTADOS = {
        network.STAT_IDLE: "inactivo",
        network.STAT_CONNECTING: "conectando",
        network.STAT_WRONG_PASSWORD: "contraseña incorrecta",
        network.STAT_NO_AP_FOUND: "no se encontró la red (¿es de 2.4 GHz y está cerca?)",
        network.STAT_GOT_IP: "conectado",
    }

    def __init__(self, ssid, password, url_destino, timeout_s=15, reintentos=3):
        self.ssid = ssid
        self.password = password
        self.url_destino = url_destino
        self.timeout_s = timeout_s
        self.reintentos = reintentos
        self.wlan = network.WLAN(network.STA_IF)
        self.ultimo_intento = 0

    def _reiniciar_interfaz(self):
        """Apaga y vuelve a encender el Wi-Fi. Evita el error
        'Wifi Internal State Error' que aparece tras un soft reboot,
        cuando el ESP32 se quedó a medio conectar en la ejecución anterior."""
        try:
            self.wlan.disconnect()
        except OSError:
            pass
        self.wlan.active(False)
        sleep(1)
        self.wlan.active(True)
        sleep(1)
        # Desactiva el ahorro de energía del radio: la conexión es más estable
        try:
            self.wlan.config(pm=self.wlan.PM_NONE)
        except (AttributeError, ValueError):
            pass

    def conectar(self):
        if self.wlan.active() and self.wlan.isconnected():
            return True

        for intento in range(1, self.reintentos + 1):
            print("Conectando a Wi-Fi: {} (intento {}/{})".format(self.ssid, intento, self.reintentos))
            self._reiniciar_interfaz()

            try:
                self.wlan.connect(self.ssid, self.password)
            except OSError as e:
                print("Error al iniciar la conexión:", e)
                sleep(2)
                continue

            inicio = ticks_ms()
            while ticks_diff(ticks_ms(), inicio) < self.timeout_s * 1000:
                estado = self.wlan.status()
                if self.wlan.isconnected():
                    ip, mascara, gateway, dns = self.wlan.ifconfig()
                    print("Conectado! IP:", ip, "| Gateway:", gateway, "| Señal:", self.wlan.status("rssi"), "dBm")
                    return True
                if estado in (network.STAT_WRONG_PASSWORD, network.STAT_NO_AP_FOUND):
                    break   # no tiene caso seguir esperando
                sleep(0.5)

            print("No se pudo conectar:", self.ESTADOS.get(self.wlan.status(), self.wlan.status()))
            if self.wlan.status() == network.STAT_WRONG_PASSWORD:
                return False    # reintentar con la misma contraseña no sirve
            sleep(2 * intento)  # espera un poco más en cada intento

        print("Sin Wi-Fi: el medidor sigue funcionando sin enviar datos")
        return False

    def asegurar_conexion(self, cada_s=30):
        """Reconecta si se perdió la red, sin intentarlo más de una vez cada 'cada_s'
        segundos para no frenar la lectura del sensor."""
        if self.wlan.isconnected():
            return True
        ahora = ticks_ms()
        if self.ultimo_intento and ticks_diff(ahora, self.ultimo_intento) < cada_s * 1000:
            return False
        self.ultimo_intento = ahora
        return self.conectar()

    def enviar_json(self, payload):
        if not self.asegurar_conexion():
            return False

        respuesta = None
        try:
            headers = {"Content-Type": "application/json"}
            cuerpo = ujson.dumps(payload)
            try:
                respuesta = urequests.post(self.url_destino, data=cuerpo, headers=headers, timeout=5)
            except TypeError:   # versiones de urequests sin parámetro timeout
                respuesta = urequests.post(self.url_destino, data=cuerpo, headers=headers)
            print("HTTP Status:", respuesta.status_code)
            return 200 <= respuesta.status_code < 300
        except Exception as e:
            print("Error al enviar JSON:", e)
            return False
        finally:
            if respuesta is not None:
                respuesta.close()


# ==========================================
# CLASE CONTROLADOR DE AGUA
# ==========================================
class ControladorAgua:
    def __init__(self, sensor, leds, buzzer, distancia_vacio, distancia_lleno, com_wifi=None):
        self.sensor = sensor
        self.leds = leds
        self.buzzer = buzzer
        self.distancia_vacio = distancia_vacio
        self.distancia_lleno = distancia_lleno
        self.com_wifi = com_wifi

    def calcular_nivel(self, distancia):
        nivel = ((self.distancia_vacio - distancia) /
                 (self.distancia_vacio - self.distancia_lleno)) * 100
        if nivel < 0:
            nivel = 0
        if nivel > 100:
            nivel = 100
        return round(nivel, 2)

    def leds_para_nivel(self, nivel):
        # round() en lugar de int(): con int() el 9.º LED solo enciende con 100 % exacto
        return round((nivel * 9) / 100)

    def actualizar_leds(self, nivel):
        cantidad_leds = self.leds_para_nivel(nivel)
        for i in range(9):
            if i < cantidad_leds:
                self.leds[i].prender()
            else:
                self.leds[i].apagar()

    def controlar_buzzer(self, nivel):
        if nivel <= 10:
            self.buzzer.prender()
        elif nivel >= 90:
            self.buzzer.sirena()
        else:
            self.buzzer.apagar()

    def construir_json(self, distancia, nivel, leds_activos, estado_alerta):
        return {
            "dispositivo": "esp32_medidor_agua",
            "distancia_cm": round(distancia, 2),
            "nivel_porcentaje": nivel,
            "leds_encendidos": leds_activos,
            "alerta": estado_alerta
        }

    def iniciar(self, intervalo_envio=2.0):
        ultimo_envio = 0

        while True:
            distancia = self.sensor.medir_distancia()

            if distancia >= 0:
                nivel = self.calcular_nivel(distancia)
                leds_activos = self.leds_para_nivel(nivel)

                self.actualizar_leds(nivel)
                self.controlar_buzzer(nivel)

                if nivel <= 10:
                    alerta = "NIVEL_BAJO"
                elif nivel >= 90:
                    alerta = "NIVEL_ALTO"
                else:
                    alerta = "NORMAL"

                print("Distancia:", distancia, "cm | Nivel:", nivel, "%")

                if self.com_wifi is not None:
                    # Envía cada 'intervalo_envio' segundos para no saturar la red
                    ahora = ticks_ms()
                    if ultimo_envio == 0 or ticks_diff(ahora, ultimo_envio) >= int(intervalo_envio * 1000):
                        datos = self.construir_json(distancia, nivel, leds_activos, alerta)
                        self.com_wifi.enviar_json(datos)
                        ultimo_envio = ahora
            else:
                self.buzzer.apagar()
                print("Error de lectura del sensor")

            sleep(0.2)


if __name__ == "__main__":
    leds = [
        Led(21), Led(19), Led(18), Led(5), Led(17),
        Led(16), Led(4), Led(2), Led(15)
    ]
    buzzer = Buzzer(25)
    sensor = SensorAgua(23, 22)

    # Ajusta DISTANCIA_LLENO > 0 (ej. 15 cm) porque el sensor ultrasónico tiene zona ciega (~2 cm)
    DISTANCIA_VACIO = 200
    DISTANCIA_LLENO = 15

    wifi = ComunicacionWiFi(SSID, PASSWORD, URL_SERVIDOR)
    wifi.conectar()     # si falla, el medidor arranca igual y reintenta después

    medidor = ControladorAgua(
        sensor=sensor,
        leds=leds,
        buzzer=buzzer,
        distancia_vacio=DISTANCIA_VACIO,
        distancia_lleno=DISTANCIA_LLENO,
        com_wifi=wifi
    )
    medidor.iniciar(intervalo_envio=2.0)
