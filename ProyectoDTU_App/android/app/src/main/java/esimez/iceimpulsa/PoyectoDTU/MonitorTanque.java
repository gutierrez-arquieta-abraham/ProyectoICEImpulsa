package esimez.iceimpulsa.PoyectoDTU;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Consulta GET /api/estado del tanque cada 2 s mientras la app está abierta,
 * avisa a las pantallas suscritas y guarda una lectura en el historial cada 10 s.
 */
public final class MonitorTanque {

    public interface Oyente {
        void estado(JSONObject estado);

        void sinConexion(String motivo);
    }

    private static final long PERIODO_MS = 2000;
    private static final long GUARDAR_CADA_MS = 10000;
    private static final long REINTENTAR_LOCAL_MS = 30000;

    private static MonitorTanque instancia;

    private final Context contexto;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Oyente> oyentes = new ArrayList<>();
    private boolean activo;
    private boolean esperando;
    private long usarServidorHasta;
    private long ultimoGuardado;
    private JSONObject ultimoEstado;

    public static synchronized MonitorTanque get(Context c) {
        if (instancia == null) instancia = new MonitorTanque(c.getApplicationContext());
        return instancia;
    }

    private MonitorTanque(Context c) {
        contexto = c;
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
        if (ultimoEstado != null) o.estado(ultimoEstado);
    }

    public void desuscribir(Oyente o) {
        oyentes.remove(o);
    }

    public String urlBase() {
        return Preferencias.urlBase(Preferencias.ipTanque(contexto));
    }

    private void consultar() {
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
