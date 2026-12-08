package esimez.iceimpulsa.PoyectoDTU;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Estado del tanque para las pantallas, de la mejor fuente disponible:
 *  1. Bluetooth (DTU_Tanque): el ESP32 lo manda solo cada 2 s, sin necesidad de Wi-Fi.
 *  2. Wi-Fi local: GET /api/estado cada 2 s.
 *  3. Servidor DTU, si no se alcanza el ESP32 (solo lectura, dato con retraso).
 * Guarda una lectura en el historial cada 10 s (las del servidor no, porque son viejas).
 */
public final class MonitorTanque {

    public interface Oyente {
        void estado(JSONObject estado);

        void sinConexion(String motivo);

        /** Cambios de la conexión Bluetooth con el tanque. */
        default void bluetooth(BleDTU.Estado estado, String detalle) { }
    }

    private static final long PERIODO_MS = 2000;
    private static final long GUARDAR_CADA_MS = 10000;
    private static final long REINTENTAR_LOCAL_MS = 30000;
    private static final long BLE_VIGENTE_MS = 8000;      // sin líneas BLE en 8 s -> vuelve a la red

    private static MonitorTanque instancia;

    private final Context contexto;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Oyente> oyentes = new ArrayList<>();
    private boolean activo;
    private boolean esperando;
    private long usarServidorHasta;
    private long ultimoGuardado;
    private JSONObject ultimoEstado;
    private final BleDTU ble;
    private long ultimoBle;
    private BleDTU.Estado estadoBle = BleDTU.Estado.DESCONECTADO;
    private String detalleBle = "";

    public static synchronized MonitorTanque get(Context c) {
        if (instancia == null) instancia = new MonitorTanque(c.getApplicationContext());
        return instancia;
    }

    private MonitorTanque(Context c) {
        contexto = c;
        ble = BleDTU.tanque(c);
        ble.setOyente(new BleDTU.Oyente() {
            @Override
            public void estado(BleDTU.Estado estado, String detalle) {
                estadoBle = estado;
                detalleBle = detalle;
                if (estado == BleDTU.Estado.CONECTADO) ble.enviar('e');     // pide el estado ya
                if (estado == BleDTU.Estado.DESCONECTADO) ultimoBle = 0;
                for (Oyente o : new ArrayList<>(oyentes)) o.bluetooth(estado, detalle);
            }

            @Override
            public void eco(char comando) { }

            @Override
            public void lineaJson(JSONObject json) {
                ultimoBle = System.currentTimeMillis();
                entregar(json);
            }
        });
    }

    public BleDTU bluetooth() {
        return ble;
    }

    private boolean bleVigente() {
        return ble.conectado() && System.currentTimeMillis() - ultimoBle < BLE_VIGENTE_MS;
    }

    /** Manda una acción (silenciar, reactivar, probar_buzzer, probar_leds) por Bluetooth si hay conexión. */
    public boolean controlPorBluetooth(String accion) {
        if (!ble.conectado()) return false;
        char c;
        switch (accion) {
            case "silenciar": c = 'm'; break;
            case "reactivar": c = 'r'; break;
            case "probar_buzzer": c = 'b'; break;
            case "probar_leds": c = 'l'; break;
            default: return false;
        }
        return ble.enviar(c);
    }

    private final Runnable ciclo = new Runnable() {
        @Override
        public void run() {
            if (!activo) return;
            consultar();
            handler.postDelayed(this, PERIODO_MS);
        }
    };

    public void iniciar() {
        if (activo) return;
        activo = true;
        handler.post(ciclo);
    }

    public void detener() {
        activo = false;
        handler.removeCallbacks(ciclo);
    }

    public void suscribir(Oyente o) {
        if (!oyentes.contains(o)) oyentes.add(o);
        o.bluetooth(estadoBle, detalleBle);
        if (ultimoEstado != null) o.estado(ultimoEstado);
    }

    public void desuscribir(Oyente o) {
        oyentes.remove(o);
    }

    public String urlBase() {
        return Preferencias.urlBase(Preferencias.ipTanque(contexto));
    }

    private void consultar() {
        if (bleVigente()) return;   // el tanque ya manda su estado solo por Bluetooth
        if (esperando) return;      // no encimar peticiones si el ESP32 tarda
        esperando = true;
        // Si hace poco no se alcanzó al ESP32 en la red local, se va directo al servidor
        // y cada 30 s se vuelve a intentar la red local.
        if (NubeDTU.disponible() && System.currentTimeMillis() < usarServidorHasta) {
            consultarServidor("sin red local");
            return;
        }
        ApiCliente.get(urlBase() + "/api/estado", new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) {
                usarServidorHasta = 0;
                if (bleVigente()) {             // llegó Bluetooth mientras se esperaba la red
                    esperando = false;
                    return;
                }
                entregar(json);
            }

            @Override
            public void error(String mensaje) {
                if (NubeDTU.disponible()) {
                    usarServidorHasta = System.currentTimeMillis() + REINTENTAR_LOCAL_MS;
                    consultarServidor(mensaje);
                } else {
                    fallo(mensaje);
                }
            }
        });
    }

    /** Fuera de la red del ESP32: última lectura que el tanque mandó al servidor DTU. */
    private void consultarServidor(String motivoLocal) {
        NubeDTU.ultimo("tanque", new ApiCliente.Respuesta() {
            @Override
            public void exito(JSONObject json) {
                if (bleVigente()) {
                    esperando = false;
                    return;
                }
                entregar(json);
            }

            @Override
            public void error(String mensaje) {
                fallo(motivoLocal + " · servidor: " + mensaje);
            }
        });
    }

    private void entregar(JSONObject json) {
        esperando = false;
        ultimoEstado = json;
        if (!json.optBoolean("_via_servidor")) guardarSiToca(json);
        for (Oyente o : new ArrayList<>(oyentes)) o.estado(json);
    }

    private void fallo(String mensaje) {
        esperando = false;
        if (bleVigente()) return;
        for (Oyente o : new ArrayList<>(oyentes)) o.sinConexion(mensaje);
    }

    private void guardarSiToca(JSONObject json) {
        long ahora = System.currentTimeMillis();
        if (ahora - ultimoGuardado < GUARDAR_CADA_MS || json.isNull("nivel_porcentaje")) return;
        ultimoGuardado = ahora;
        BaseDatos.get(contexto).guardar(json.optDouble("distancia_cm", -1),
                json.optDouble("nivel_porcentaje"), json.optString("alerta"));
    }
}
