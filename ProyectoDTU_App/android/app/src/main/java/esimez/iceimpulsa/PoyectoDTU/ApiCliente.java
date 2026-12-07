package esimez.iceimpulsa.PoyectoDTU;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cliente HTTP mínimo para hablar con los ESP32 por Wi-Fi (y con el servidor DTU por HTTPS).
 * Las peticiones corren en un hilo aparte y la respuesta llega en el hilo principal.
 */
public final class ApiCliente {

    public interface Respuesta {
        void exito(JSONObject json);

        void error(String mensaje);
    }

    private static final ExecutorService HILOS = Executors.newFixedThreadPool(3);
    private static final Handler PRINCIPAL = new Handler(Looper.getMainLooper());
    private static final int TIMEOUT_MS = 2500;

    private ApiCliente() { }

    public static void get(String url, Respuesta respuesta) {
        ejecutar("GET", url, null, Collections.emptyMap(), respuesta);
    }

    /** GET con encabezados extra (p. ej. la firma del servidor DTU). */
    public static void get(String url, Map<String, String> encabezados, Respuesta respuesta) {
        ejecutar("GET", url, null, encabezados, respuesta);
    }

    public static void post(String url, JSONObject cuerpo, Respuesta respuesta) {
        ejecutar("POST", url, cuerpo == null ? new JSONObject() : cuerpo, Collections.emptyMap(), respuesta);
    }

    private static void ejecutar(String metodo, String url, JSONObject cuerpo, Map<String, String> encabezados,
                                 Respuesta respuesta) {
        HILOS.execute(() -> {
            HttpURLConnection conexion = null;
            try {
                conexion = (HttpURLConnection) new URL(url).openConnection();
                conexion.setRequestMethod(metodo);
                conexion.setConnectTimeout(TIMEOUT_MS);
                conexion.setReadTimeout(TIMEOUT_MS);
                conexion.setRequestProperty("Accept", "application/json");
                for (Map.Entry<String, String> h : encabezados.entrySet()) {
                    conexion.setRequestProperty(h.getKey(), h.getValue());
                }
                if (cuerpo != null) {
                    byte[] bytes = cuerpo.toString().getBytes(StandardCharsets.UTF_8);
                    conexion.setDoOutput(true);
                    conexion.setRequestProperty("Content-Type", "application/json");
                    conexion.setFixedLengthStreamingMode(bytes.length);
                    try (OutputStream os = conexion.getOutputStream()) {
                        os.write(bytes);
                    }
                }
                int codigo = conexion.getResponseCode();
                InputStream is = codigo < 400 ? conexion.getInputStream() : conexion.getErrorStream();
                String texto = leer(is);
                JSONObject json = texto.isEmpty() ? new JSONObject() : new JSONObject(texto);
                if (codigo < 400) {
                    PRINCIPAL.post(() -> respuesta.exito(json));
                } else {
                    String msg = json.optString("error", "HTTP " + codigo);
                    PRINCIPAL.post(() -> respuesta.error(msg));
                }
            } catch (IOException | JSONException e) {
                String msg = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
                PRINCIPAL.post(() -> respuesta.error(msg));
            } finally {
                if (conexion != null) conexion.disconnect();
            }
        });
    }

    private static String leer(InputStream is) throws IOException {
        if (is == null) return "";
        try (InputStream in = is) {
            ByteArrayOutputStream salida = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int n;
            while ((n = in.read(buffer)) != -1) salida.write(buffer, 0, n);
            return salida.toString(StandardCharsets.UTF_8.name());
        }
    }
}
