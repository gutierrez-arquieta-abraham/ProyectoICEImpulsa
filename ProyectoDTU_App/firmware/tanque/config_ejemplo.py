# Copia este archivo como config.py en el ESP32 del tanque y llena tus datos.
# config.py NO se sube a GitHub (está en .gitignore).
# Red Wi-Fi fija (opcional). Déjala vacía si prefieres escribirla cada vez en el
# menú de la terminal de Thonny: así la contraseña no queda guardada en el ESP32.
SSID = "NOMBRE_DE_TU_RED_2.4GHz"
PASSWORD = "CONTRASENA_DE_TU_RED"

# Menú de arranque por la terminal (cable USB + Thonny): ENTER en los primeros
# MENU_ESPERA_S segundos para elegir red y escribir credenciales (solo RAM).
MENU_WIFI = True
MENU_ESPERA_S = 5

# Bluetooth LE: la app ve el tanque sin Wi-Fi (Tanque > Conectar por Bluetooth)
USAR_BLE = True
BLE_NOMBRE = "DTU_Tanque"
BLE_INTERVALO_S = 2       # cada cuántos segundos se manda el estado al teléfono

# Calibración del tanque (cm medidos desde el sensor hasta el agua)
DISTANCIA_VACIO = 200
DISTANCIA_LLENO = 15     # > 2 cm por la zona ciega del HC-SR04

# --- Servidor del Proyecto DTU (consulta desde cualquier red) ---
# Deja NUBE_CLAVE vacía para no usar el servidor: el control local sigue igual.
# La clave la imprime deploy_backend.sh al final (DTU_CLAVE_TANQUE). NO la subas a GitHub.
NUBE_URL = "https://geomb.duckdns.org"
NUBE_ID = "tanque"
NUBE_CLAVE = ""
NUBE_INTERVALO_S = 60          # cada cuántos segundos se manda el estado
NUBE_EXIGIR_CERTIFICADO = True   # verifica el certificado del servidor (MicroPython >= 1.23)
