# -------------------------------------------------------------------------
# wifi.py - Conexión Wi-Fi robusta para ESP32 (MicroPython)
# Proyecto DTU / ICE Impulsa
# -------------------------------------------------------------------------
import network
from time import sleep, ticks_ms, ticks_diff


class ConexionWiFi:
    ESTADOS = {
        network.STAT_IDLE: "inactivo",
        network.STAT_CONNECTING: "conectando",
        network.STAT_WRONG_PASSWORD: "contraseña incorrecta",
        network.STAT_NO_AP_FOUND: "no se encontró la red (¿es de 2.4 GHz y está cerca?)",
        network.STAT_GOT_IP: "conectado",
    }

    def __init__(self, ssid, password, nombre_equipo="esp32", timeout_s=15, reintentos=3):
        self.ssid = ssid
        self.password = password
        self.nombre_equipo = nombre_equipo
        self.timeout_s = timeout_s
        self.reintentos = reintentos
        self.wlan = network.WLAN(network.STA_IF)
        self.ultimo_intento = 0

    def _reiniciar_interfaz(self):
        # Apagar y encender evita "Wifi Internal State Error" tras un soft reboot
        try:
            self.wlan.disconnect()
        except OSError:
            pass
        self.wlan.active(False)
        sleep(1)
        self.wlan.active(True)
        sleep(1)
        try:
            self.wlan.config(pm=self.wlan.PM_NONE)      # sin ahorro de energía: más estable
        except (AttributeError, ValueError):
            pass
        try:
            network.hostname(self.nombre_equipo)
        except (AttributeError, ValueError, OSError):
            pass

    def conectar(self):
        if self.wlan.active() and self.wlan.isconnected():
            return True
        for intento in range(1, self.reintentos + 1):
            print("Conectando a Wi-Fi: {} (intento {}/{})".format(self.ssid, intento, self.reintentos))
            self._reiniciar_interfaz()
            try:
                self.wlan.connect(self.ssid, self.password or None)   # None = red abierta
            except OSError as e:
                print("Error al iniciar la conexión:", e)
                sleep(2)
                continue
            inicio = ticks_ms()
            while ticks_diff(ticks_ms(), inicio) < self.timeout_s * 1000:
                if self.wlan.isconnected():
                    ip, _, gateway, _ = self.wlan.ifconfig()
                    print("Conectado! IP:", ip, "| Gateway:", gateway, "| Señal:", self.rssi(), "dBm")
                    return True
                if self.wlan.status() in (network.STAT_WRONG_PASSWORD, network.STAT_NO_AP_FOUND):
                    break
                sleep(0.5)
            print("No se pudo conectar:", self.ESTADOS.get(self.wlan.status(), self.wlan.status()))
            if self.wlan.status() == network.STAT_WRONG_PASSWORD:
                return False
            sleep(2 * intento)
        print("Sin Wi-Fi: el equipo sigue funcionando sin red")
        return False

    def asegurar_conexion(self, cada_s=30):
        if self.wlan.isconnected():
            return True
        ahora = ticks_ms()
        if self.ultimo_intento and ticks_diff(ahora, self.ultimo_intento) < cada_s * 1000:
            return False
        self.ultimo_intento = ahora
        return self.conectar()

    def ip(self):
        return self.wlan.ifconfig()[0] if self.wlan.isconnected() else None

    def rssi(self):
        try:
            return self.wlan.status("rssi")
        except Exception:
            return None
