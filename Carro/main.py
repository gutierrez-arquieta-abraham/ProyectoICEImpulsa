import bluetooth
import time
from machine import Pin, PWM
from micropython import const

# --- Pines de motores (Canal A y Canal B) ---
ena = PWM(Pin(25), freq=1000)
in1 = Pin(26, Pin.OUT)
in2 = Pin(27, Pin.OUT)

in3 = Pin(14, Pin.OUT)
in4 = Pin(12, Pin.OUT)
enb = PWM(Pin(13), freq=1000)

# --- Pines de claxon y riego ---
claxon = Pin(4, Pin.OUT)
riego = Pin(16, Pin.OUT)

claxon.value(0)
riego.value(0)

# Velocidad PWM en 10 bits (0 - 1023)
velocidad = 780  # Equivale aprox. a 200/255


def set_pwm(duty):
    ena.duty(duty)
    enb.duty(duty)


def detener():
    in1.value(0)
    in2.value(0)
    in3.value(0)
    in4.value(0)
    set_pwm(0)


def adelante():
    in1.value(1)
    in2.value(0)
    in3.value(1)
    in4.value(0)
    set_pwm(velocidad)


def atras():
    in1.value(0)
    in2.value(1)
    in3.value(0)
    in4.value(1)
    set_pwm(velocidad)


def izquierda():
    in1.value(0)
    in2.value(1)
    in3.value(1)
    in4.value(0)
    set_pwm(velocidad)


def derecha():
    in1.value(1)
    in2.value(0)
    in3.value(0)
    in4.value(1)
    set_pwm(velocidad)


def procesar_comando(cmd):
    global velocidad
    if cmd in ("F", "f"):
        adelante()
    elif cmd in ("B", "b"):
        atras()
    elif cmd in ("L", "l"):
        izquierda()
    elif cmd in ("R", "r"):
        derecha()
    elif cmd in ("S", "s"):
        detener()
    elif cmd == "V":
        claxon.value(1)
    elif cmd == "v":
        claxon.value(0)
    elif cmd == "W":
        riego.value(1)
    elif cmd == "w":
        riego.value(0)
    elif cmd in "0123456789q":
        niveles = {
            "0": 0, "1": 290, "2": 390, "3": 490, "4": 590,
            "5": 685, "6": 780, "7": 840, "8": 900, "9": 960, "q": 1023
        }
        velocidad = niveles[cmd]


# --- Configuración BLE UART ---
_IRQ_CENTRAL_CONNECT = const(1)
_IRQ_CENTRAL_DISCONNECT = const(2)
_IRQ_GATTS_WRITE = const(3)

_UART_UUID = bluetooth.UUID("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
_UART_RX_UUID = bluetooth.UUID("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
_UART_TX_UUID = bluetooth.UUID("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")

_UART_SERVICE = (
    _UART_UUID,
    (
        (_UART_TX_UUID, bluetooth.FLAG_NOTIFY),
        (_UART_RX_UUID, bluetooth.FLAG_WRITE),
    ),
)


class BLEUART:
    def __init__(self, ble, name="Carrito_ESP32_BLE"):
        self._ble = ble
        self._ble.active(True)
        self._ble.irq(self._irq)
        ((self._tx_handle, self._rx_handle),) = self._ble.gatts_register_services((_UART_SERVICE,))
        self._connections = set()
        self._payload = self._advertising_payload(name=name, services=[_UART_UUID])
        self._advertise()

    def _irq(self, event, data):
        if event == _IRQ_CENTRAL_CONNECT:
            conn_handle, _, _ = data
            self._connections.add(conn_handle)
            print("Dispositivo conectado")
        elif event == _IRQ_CENTRAL_DISCONNECT:
            conn_handle, _, _ = data
            self._connections.discard(conn_handle)
            print("Dispositivo desconectado")
            detener()
            self._advertise()
        elif event == _IRQ_GATTS_WRITE:
            conn_handle, value_handle = data
            if value_handle == self._rx_handle:
                raw = self._ble.gatts_read(self._rx_handle)
                for b in raw:
                    cmd = chr(b)
                    print("Comando recibido:", cmd)
                    procesar_comando(cmd)

    def _advertise(self):
        self._ble.gap_advertise(100, adv_data=self._payload)
        print("Anunciando BLE UART...")

    @staticmethod
    def _advertising_payload(name=None, services=None):
        payload = bytearray()
        payload += bytearray((2, 0x01, 0x06))  # LE General Discoverable + BR/EDR not supported
        if name:
            encoded = name.encode("utf-8")
            payload += bytearray((len(encoded) + 1, 0x09)) + encoded
        if services:
            for uuid in services:
                b = bytes(uuid)
                if len(b) == 16:
                    payload += bytearray((len(b) + 1, 0x07)) + b
        return payload


detener()
ble = bluetooth.BLE()
uart = BLEUART(ble)

while True:
    time.sleep(0.1)
