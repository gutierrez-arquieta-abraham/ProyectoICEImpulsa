# -------------------------------------------------------------------------
# servidor_http.py - Servidor HTTP mínimo y no bloqueante para MicroPython
# Proyecto DTU / ICE Impulsa
#
# Permite que la app Android consulte el estado (GET) y mande órdenes (POST)
# en formato JSON por Wi-Fi, sin detener el ciclo principal del ESP32:
# en cada vuelta del ciclo se llama a atender(), que regresa de inmediato
# si no hay ninguna petición esperando.
# -------------------------------------------------------------------------
import socket
import ujson

MAX_CUERPO = 16384      # bytes máximos aceptados en el cuerpo (rutas largas)

TEXTOS = {200: "OK", 400: "Bad Request", 404: "Not Found",
          405: "Method Not Allowed", 413: "Payload Too Large", 500: "Internal Server Error"}


class ServidorHTTP:
    def __init__(self, puerto=80):
        self.rutas = {}
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.sock.bind(("0.0.0.0", puerto))
        self.sock.listen(2)
        self.sock.setblocking(False)
        print("Servidor HTTP escuchando en el puerto", puerto)

    def ruta(self, metodo, camino, funcion):
        """Registra una función que recibe el cuerpo JSON (dict o None)
        y regresa (codigo_http, dict_respuesta)."""
        self.rutas[(metodo, camino)] = funcion

    # ---------------------------------------------------------------
    def atender(self):
        try:
            cliente, _ = self.sock.accept()
        except OSError:
            return      # no hay peticiones pendientes
        try:
            cliente.settimeout(3)
            metodo, camino, cuerpo = self._leer_peticion(cliente)
            if metodo == "OPTIONS":
                self._responder(cliente, 200, {})
                return
            funcion = self.rutas.get((metodo, camino))
            if funcion is None:
                existe = any(c == camino for (_, c) in self.rutas)
                self._responder(cliente, 405 if existe else 404, {"error": "ruta no disponible"})
                return
            datos = None
            if cuerpo:
                try:
                    datos = ujson.loads(cuerpo)
                except ValueError:
                    self._responder(cliente, 400, {"error": "JSON inválido"})
                    return
            codigo, respuesta = funcion(datos)
            self._responder(cliente, codigo, respuesta)
        except ValueError as e:
            self._responder(cliente, 413 if "grande" in str(e) else 400, {"error": str(e)})
        except Exception as e:
            print("Error HTTP:", e)
            try:
                self._responder(cliente, 500, {"error": str(e)})
            except Exception:
                pass
        finally:
            cliente.close()

    # ---------------------------------------------------------------
    def _leer_peticion(self, cliente):
        datos = b""
        while b"\r\n\r\n" not in datos:
            parte = cliente.recv(512)
            if not parte:
                break
            datos += parte
            if len(datos) > 4096:
                raise ValueError("encabezados demasiado grandes")
        encabezado, _, cuerpo = datos.partition(b"\r\n\r\n")
        lineas = encabezado.decode().split("\r\n")
        metodo, camino, _ = lineas[0].split(" ", 2)
        camino = camino.split("?")[0]
        largo = 0
        for linea in lineas[1:]:
            if linea.lower().startswith("content-length:"):
                largo = int(linea.split(":", 1)[1].strip())
        if largo > MAX_CUERPO:
            raise ValueError("cuerpo demasiado grande")
        while len(cuerpo) < largo:
            parte = cliente.recv(min(1024, largo - len(cuerpo)))
            if not parte:
                break
            cuerpo += parte
        return metodo, camino, cuerpo.decode() if cuerpo else ""

    def _responder(self, cliente, codigo, dic):
        cuerpo = ujson.dumps(dic)
        encabezado = ("HTTP/1.1 {} {}\r\n"
                      "Content-Type: application/json\r\n"
                      "Access-Control-Allow-Origin: *\r\n"
                      "Access-Control-Allow-Headers: Content-Type\r\n"
                      "Content-Length: {}\r\n"
                      "Connection: close\r\n\r\n").format(codigo, TEXTOS.get(codigo, ""), len(cuerpo))
        cliente.sendall(encabezado.encode() + cuerpo.encode())
