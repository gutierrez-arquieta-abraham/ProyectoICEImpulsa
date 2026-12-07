# -------------------------------------------------------------------------
# nube.py - Envía el estado del ESP32 al servidor del Proyecto DTU por HTTPS
# (https://geomb.duckdns.org/api/dtu/<id>), para consultarlo desde cualquier red.
# Proyecto DTU / ICE Impulsa
#
# Seguridad:
#  * Firma HMAC-SHA256 por dispositivo: la clave (NUBE_CLAVE en config.py) NUNCA
#    viaja por la red; el servidor rechaza firmas viejas (> 5 min) o repetidas.
#  * Verifica el certificado del servidor con las raíces de Let's Encrypt
#    (ISRG Root X1 y X2) incluidas aquí: si alguien suplanta el servidor en la
#    red, la conexión se corta. Requiere MicroPython >= 1.23 (ssl.SSLContext).
#  * Si falla la red o el servidor, NO afecta al equipo: se reintenta más tarde
#    y el control local (Wi-Fi en la misma red / Bluetooth) sigue igual.
#
# Firma:  hex(HMAC-SHA256(clave, METODO\nRUTA\nTS\nNONCE\nSHA256hex(cuerpo)))
# (igual que dtu_backend.py en el servidor y NubeDTU.java en la app)
# -------------------------------------------------------------------------
import socket
import ssl
import time
import os
import ujson
import hashlib
import ubinascii

try:
    import ntptime
except ImportError:
    ntptime = None

# Raíces públicas de Let's Encrypt (no son secretas). X1 vence en 2035, X2 en 2040.
ISRG_ROOT_X1 = b"""-----BEGIN CERTIFICATE-----
MIIFazCCA1OgAwIBAgIRAIIQz7DSQONZRGPgu2OCiwAwDQYJKoZIhvcNAQELBQAw
TzELMAkGA1UEBhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2Vh
cmNoIEdyb3VwMRUwEwYDVQQDEwxJU1JHIFJvb3QgWDEwHhcNMTUwNjA0MTEwNDM4
WhcNMzUwNjA0MTEwNDM4WjBPMQswCQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJu
ZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBY
MTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAK3oJHP0FDfzm54rVygc
h77ct984kIxuPOZXoHj3dcKi/vVqbvYATyjb3miGbESTtrFj/RQSa78f0uoxmyF+
0TM8ukj13Xnfs7j/EvEhmkvBioZxaUpmZmyPfjxwv60pIgbz5MDmgK7iS4+3mX6U
A5/TR5d8mUgjU+g4rk8Kb4Mu0UlXjIB0ttov0DiNewNwIRt18jA8+o+u3dpjq+sW
T8KOEUt+zwvo/7V3LvSye0rgTBIlDHCNAymg4VMk7BPZ7hm/ELNKjD+Jo2FR3qyH
B5T0Y3HsLuJvW5iB4YlcNHlsdu87kGJ55tukmi8mxdAQ4Q7e2RCOFvu396j3x+UC
B5iPNgiV5+I3lg02dZ77DnKxHZu8A/lJBdiB3QW0KtZB6awBdpUKD9jf1b0SHzUv
KBds0pjBqAlkd25HN7rOrFleaJ1/ctaJxQZBKT5ZPt0m9STJEadao0xAH0ahmbWn
OlFuhjuefXKnEgV4We0+UXgVCwOPjdAvBbI+e0ocS3MFEvzG6uBQE3xDk3SzynTn
jh8BCNAw1FtxNrQHusEwMFxIt4I7mKZ9YIqioymCzLq9gwQbooMDQaHWBfEbwrbw
qHyGO0aoSCqI3Haadr8faqU9GY/rOPNk3sgrDQoo//fb4hVC1CLQJ13hef4Y53CI
rU7m2Ys6xt0nUW7/vGT1M0NPAgMBAAGjQjBAMA4GA1UdDwEB/wQEAwIBBjAPBgNV
HRMBAf8EBTADAQH/MB0GA1UdDgQWBBR5tFnme7bl5AFzgAiIyBpY9umbbjANBgkq
hkiG9w0BAQsFAAOCAgEAVR9YqbyyqFDQDLHYGmkgJykIrGF1XIpu+ILlaS/V9lZL
ubhzEFnTIZd+50xx+7LSYK05qAvqFyFWhfFQDlnrzuBZ6brJFe+GnY+EgPbk6ZGQ
3BebYhtF8GaV0nxvwuo77x/Py9auJ/GpsMiu/X1+mvoiBOv/2X/qkSsisRcOj/KK
NFtY2PwByVS5uCbMiogziUwthDyC3+6WVwW6LLv3xLfHTjuCvjHIInNzktHCgKQ5
ORAzI4JMPJ+GslWYHb4phowim57iaztXOoJwTdwJx4nLCgdNbOhdjsnvzqvHu7Ur
TkXWStAmzOVyyghqpZXjFaH3pO3JLF+l+/+sKAIuvtd7u+Nxe5AW0wdeRlN8NwdC
jNPElpzVmbUq4JUagEiuTDkHzsxHpFKVK7q4+63SM1N95R1NbdWhscdCb+ZAJzVc
oyi3B43njTOQ5yOf+1CceWxG1bQVs5ZufpsMljq4Ui0/1lvh+wjChP4kqKOJ2qxq
4RgqsahDYVvTH9w7jXbyLeiNdd8XM2w9U/t7y0Ff/9yi0GE44Za4rF2LN9d11TPA
mRGunUHBcnWEvgJBQl9nJEiU0Zsnvgc/ubhPgXRR4Xq37Z0j4r7g1SgEEzwxA57d
emyPxgcYxn/eR44/KJ4EBs+lVDR3veyJm+kXQ99b21/+jh5Xos1AnX5iItreGCc=
-----END CERTIFICATE-----
"""

ISRG_ROOT_X2 = b"""-----BEGIN CERTIFICATE-----
MIICGzCCAaGgAwIBAgIQQdKd0XLq7qeAwSxs6S+HUjAKBggqhkjOPQQDAzBPMQsw
CQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2gg
R3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBYMjAeFw0yMDA5MDQwMDAwMDBaFw00
MDA5MTcxNjAwMDBaME8xCzAJBgNVBAYTAlVTMSkwJwYDVQQKEyBJbnRlcm5ldCBT
ZWN1cml0eSBSZXNlYXJjaCBHcm91cDEVMBMGA1UEAxMMSVNSRyBSb290IFgyMHYw
EAYHKoZIzj0CAQYFK4EEACIDYgAEzZvVn4CDCuwJSvMWSj5cz3es3mcFDR0HttwW
+1qLFNvicWDEukWVEYmO6gbf9yoWHKS5xcUy4APgHoIYOIvXRdgKam7mAHf7AlF9
ItgKbppbd9/w+kHsOdx1ymgHDB/qo0IwQDAOBgNVHQ8BAf8EBAMCAQYwDwYDVR0T
AQH/BAUwAwEB/zAdBgNVHQ4EFgQUfEKWrt5LSDv6kviejM9ti6lyN5UwCgYIKoZI
zj0EAwMDaAAwZQIwe3lORlCEwkSHRhtFcP9Ymd70/aTSVaYgLXTWNLxBo1BfASdW
tL4ndQavEi51mI38AjEAi/V3bNTIZargCyzuFJ0nN6T5U6VR5CmD1/iQMVtCnwr1
/q4AaOeMSQ+2b1tbFfLn
-----END CERTIFICATE-----
"""

# MicroPython en ESP32 cuenta desde el 2000-01-01; el servidor desde 1970-01-01
_OFFSET_EPOCH = 946684800 if time.gmtime(0)[0] == 2000 else 0


def _hex(b):
    return ubinascii.hexlify(b).decode()


def _sha256(datos):
    return hashlib.sha256(datos).digest()


def hmac_sha256(clave, mensaje):
    """HMAC-SHA256 (RFC 2104); MicroPython no trae el módulo hmac."""
    bloque = 64
    if len(clave) > bloque:
        clave = _sha256(clave)
    clave = clave + b"\x00" * (bloque - len(clave))
    ipad = bytes(c ^ 0x36 for c in clave)
    opad = bytes(c ^ 0x5C for c in clave)
    return _sha256(opad + _sha256(ipad + mensaje))


def firmar(clave, metodo, ruta, ts, nonce, cuerpo):
    mensaje = "\n".join([metodo.upper(), ruta, str(ts), nonce, _hex(_sha256(cuerpo))])
    return _hex(hmac_sha256(clave, mensaje.encode()))


class Nube:
    def __init__(self, url, id_dispositivo, clave, intervalo_s=60, exigir_certificado=True):
        # url: "https://geomb.duckdns.org"
        if not url.startswith("https://"):
            raise ValueError("NUBE_URL debe empezar con https://")
        anfitrion = url[8:].split("/")[0]
        self.host, _, puerto = anfitrion.partition(":")
        self.puerto = int(puerto or 443)
        self.id = id_dispositivo
        self.clave = clave.encode() if isinstance(clave, str) else clave
        self.intervalo_ms = int(intervalo_s * 1000)
        self.exigir_certificado = exigir_certificado
        self.ultimo_envio = None
        self.espera_ms = 0
        self.hora_ok = False
        self.ultimo_error = None
        self.enviados = 0

    # ---------------- hora (para la firma) ----------------
    def sincronizar_hora(self):
        if ntptime is None:
            return False
        try:
            ntptime.settime()
            self.hora_ok = True
        except Exception as e:
            self.ultimo_error = "NTP: %s" % e
        return self.hora_ok

    def ahora(self):
        return int(time.time()) + _OFFSET_EPOCH

    # ---------------- TLS ----------------
    def _envolver(self, sock):
        if hasattr(ssl, "SSLContext"):
            ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
            ctx.verify_mode = ssl.CERT_REQUIRED
            ctx.load_verify_locations(cadata=ISRG_ROOT_X1)
            ctx.load_verify_locations(cadata=ISRG_ROOT_X2)
            return ctx.wrap_socket(sock, server_hostname=self.host)
        if self.exigir_certificado:
            raise OSError("este MicroPython no verifica certificados; actualiza a >= 1.23 "
                          "o pon NUBE_EXIGIR_CERTIFICADO = False (solo para pruebas)")
        return ssl.wrap_socket(sock, server_hostname=self.host)   # sin verificar (pruebas)

    def peticion(self, metodo, ruta, cuerpo=b""):
        """Hace la petición firmada. Devuelve (código HTTP, dict|None)."""
        if not self.hora_ok and not self.sincronizar_hora():
            raise OSError("sin hora NTP; no se puede firmar")
        ts = self.ahora()
        nonce = _hex(os.urandom(8))
        firma = firmar(self.clave, metodo, ruta, ts, nonce, cuerpo)
        encabezados = ("%s %s HTTP/1.0\r\nHost: %s\r\nUser-Agent: dtu-esp32\r\n"
                       "Content-Type: application/json\r\nContent-Length: %d\r\n"
                       "X-DTU-Id: %s\r\nX-DTU-Ts: %d\r\nX-DTU-Nonce: %s\r\nX-DTU-Firma: %s\r\n"
                       "Connection: close\r\n\r\n") % (
            metodo, ruta, self.host, len(cuerpo), self.id, ts, nonce, firma)
        direccion = socket.getaddrinfo(self.host, self.puerto, 0, socket.SOCK_STREAM)[0][-1]
        s = socket.socket()
        s.settimeout(10)
        try:
            s.connect(direccion)
            s = self._envolver(s)
            s.write(encabezados.encode())
            if cuerpo:
                s.write(cuerpo)
            respuesta = b""
            while len(respuesta) < 4096:
                trozo = s.read(512)
                if not trozo:
                    break
                respuesta += trozo
        finally:
            s.close()
        linea, _, resto = respuesta.partition(b"\r\n")
        try:
            codigo = int(linea.split()[1])
        except (IndexError, ValueError):
            return 0, None
        cuerpo_resp = resto.partition(b"\r\n\r\n")[2]
        try:
            return codigo, ujson.loads(cuerpo_resp)
        except ValueError:
            return codigo, None

    # ---------------- envío periódico ----------------
    def toca_enviar(self, ahora_ms):
        if self.ultimo_envio is None:
            return True
        return time.ticks_diff(ahora_ms, self.ultimo_envio) >= self.intervalo_ms + self.espera_ms

    def quizas_enviar(self, obtener_datos, wifi_conectado=True, forzar=False):
        """Llamar en el ciclo principal. Envía cada intervalo_s; nunca lanza excepciones."""
        ahora_ms = time.ticks_ms()
        if not wifi_conectado or not (forzar or self.toca_enviar(ahora_ms)):
            return False
        self.ultimo_envio = ahora_ms
        try:
            cuerpo = ujson.dumps(obtener_datos()).encode()
            codigo, resp = self.peticion("POST", "/api/dtu/" + self.id, cuerpo)
            if codigo == 200:
                self.espera_ms = 0
                self.enviados += 1
                self.ultimo_error = None
                return True
            if codigo == 401:
                self.hora_ok = False          # puede ser reloj desfasado: re-sincroniza NTP
            self.ultimo_error = "HTTP %d %s" % (codigo, (resp or {}).get("error", ""))
        except Exception as e:
            self.ultimo_error = str(e)
        # Falla: espera creciente (hasta 10 min extra) para no trabar al equipo
        self.espera_ms = min(600000, max(30000, self.espera_ms * 2))
        print("Nube:", self.ultimo_error)
        return False
