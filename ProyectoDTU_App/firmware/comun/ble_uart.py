# -------------------------------------------------------------------------
# ble_uart.py - Servicio BLE tipo UART (Nordic UART Service) para MicroPython.
# Proyecto DTU / ICE Impulsa
#
# Basado en el control BLE del "Carrito_ESP32":
#   Servicio  6E400001-B5A3-F393-E0A9-E50E24DCCA9E
#   RX (app -> ESP32, write)   6E400002-...
#   TX (ESP32 -> app, notify)  6E400003-...
#
# Diferencia con el código original: la interrupción (IRQ) solo guarda los
# bytes recibidos en una cola; el programa principal los procesa con
# leer_comandos(). Así los motores no se tocan dentro de la IRQ y no chocan
# con el seguimiento de rutas.
# -------------------------------------------------------------------------
import bluetooth
from micropython import const

_IRQ_CENTRAL_CONNECT = const(1)
_IRQ_CENTRAL_DISCONNECT = const(2)
_IRQ_GATTS_WRITE = const(3)

_UART_UUID = bluetooth.UUID("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
_UART_TX = (bluetooth.UUID("6E400003-B5A3-F393-E0A9-E50E24DCCA9E"), bluetooth.FLAG_NOTIFY)
_UART_RX = (bluetooth.UUID("6E400002-B5A3-F393-E0A9-E50E24DCCA9E"),
            bluetooth.FLAG_WRITE | bluetooth.FLAG_WRITE_NO_RESPONSE)
_UART_SERVICE = (_UART_UUID, (_UART_TX, _UART_RX))

MAX_COLA = 64


def _payload_anuncio(nombre):
    payload = bytearray((2, 0x01, 0x06))       # Flags: general discoverable, sin BR/EDR
    n = nombre.encode("utf-8")
    payload += bytearray((len(n) + 1, 0x09)) + n
    return payload


class BLEUART:
    def __init__(self, nombre="Carrito_ESP32", al_desconectar=None):
        self._ble = bluetooth.BLE()
        self._ble.active(True)
        self._ble.irq(self._irq)
        ((self._tx, self._rx),) = self._ble.gatts_register_services((_UART_SERVICE,))
        self._ble.gatts_set_buffer(self._rx, 64, True)
        self._conexiones = set()
        self._cola = bytearray()
        self._payload = _payload_anuncio(nombre)
        self._al_desconectar = al_desconectar
        self.nombre = nombre
        self._anunciar()

    @property
    def conectado(self):
        return len(self._conexiones) > 0

    def _anunciar(self):
        self._ble.gap_advertise(100_000, adv_data=self._payload)

    def _irq(self, evento, datos):
        if evento == _IRQ_CENTRAL_CONNECT:
            conn, _, _ = datos
            self._conexiones.add(conn)
            print("BLE: dispositivo conectado")
        elif evento == _IRQ_CENTRAL_DISCONNECT:
            conn, _, _ = datos
            self._conexiones.discard(conn)
            print("BLE: dispositivo desconectado")
            if self._al_desconectar:
                self._al_desconectar()          # p. ej. frenar el carro
            self._anunciar()
        elif evento == _IRQ_GATTS_WRITE:
            _, handle = datos
            if handle == self._rx:
                datos_rx = self._ble.gatts_read(self._rx)
                if len(self._cola) + len(datos_rx) <= MAX_COLA:
                    self._cola += datos_rx

    def leer_comandos(self):
        """Devuelve los caracteres recibidos desde la última llamada."""
        if not self._cola:
            return ""
        datos, self._cola = self._cola, bytearray()
        return datos.decode("utf-8", "ignore")

    def enviar(self, texto):
        """Notifica texto a la app conectada (máx. ~20 bytes por paquete)."""
        for conn in self._conexiones:
            try:
                self._ble.gatts_notify(conn, self._tx, texto)
            except OSError:
                pass
