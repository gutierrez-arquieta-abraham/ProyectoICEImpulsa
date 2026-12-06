# Copia este archivo como config.py en el ESP32 del tanque y llena tus datos.
# config.py NO se sube a GitHub (está en .gitignore).
SSID = "NOMBRE_DE_TU_RED_2.4GHz"
PASSWORD = "CONTRASENA_DE_TU_RED"

# Calibración del tanque (cm medidos desde el sensor hasta el agua)
DISTANCIA_VACIO = 200
DISTANCIA_LLENO = 15     # > 2 cm por la zona ciega del HC-SR04
