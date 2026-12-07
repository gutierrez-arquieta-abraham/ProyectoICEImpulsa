package esimez.iceimpulsa.PoyectoDTU;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Consulta el servidor del Proyecto DTU (https://geomb.duckdns.org/api/dtu/...) para ver el
 * tanque y el carro desde cualquier red, cuando el teléfono no alcanza al ESP32 por Wi-Fi local.
 *
 * Cada petición va firmada con HMAC-SHA256 usando la clave de solo lectura DTU_CLAVE_APP
 * (local.properties → BuildConfig); la clave no viaja por la red. La conexión es HTTPS y Android
 * valida el certificado de Let's Encrypt del servidor con sus raíces de confianza.
 *
 * Firma: hex(HMAC-SHA256(clave, METODO\nRUTA\nTS\nNONCE\nSHA256hex(cuerpo))) — igual que
 * dtu_backend.py (servidor) y firmware/comun/nube.py (ESP32).
 */
public final class NubeDTU {

    public static final String ID_APP = "app";
    private static final SecureRandom AZAR = new SecureRandom();

    private NubeDTU() { }

    /** true si la app se compiló con DTU_CLAVE_APP en local.properties. */
    public static boolean disponible() {
        return BuildConfig.DTU_CLAVE_APP.length() >= 32 && BuildConfig.DTU_NUBE_URL.startsWith("https://");
    }

    /** Última lectura que mandó el ESP32 indicado ("tanque" o "carro"). */
    public static void ultimo(String dispositivo, ApiCliente.Respuesta respuesta) {
        if (!disponible()) {
            respuesta.error("servidor DTU no configurado");
            return;
        }
        String ruta = "/api/dtu/" + dispositivo + "/ultimo";
        ApiCliente.get(BuildConfig.DTU_NUBE_URL + ruta, encabezados("GET", ruta, new byte[0]),
                new ApiCliente.Respuesta() {
                    @Override
                    public void exito(JSONObject json) {
                        JSONObject datos = json.optJSONObject("datos");
                        if (datos == null) {
                            respuesta.error("respuesta sin datos");
                            return;
                        }
                        try {
                            // Marca para que la pantalla sepa que el dato viene del servidor y su edad
                            datos.put("_via_servidor", true);
                            datos.put("_edad_s", json.optLong("edad_s"));
                        } catch (JSONException ignorada) {
                            // no pasa con claves fijas
                        }
                        respuesta.exito(datos);
                    }

                    @Override
                    public void error(String mensaje) {
                        respuesta.error(mensaje);
                    }
                });
    }

    static Map<String, String> encabezados(String metodo, String ruta, byte[] cuerpo) {
        long ts = System.currentTimeMillis() / 1000L;
        byte[] n = new byte[8];
        AZAR.nextBytes(n);
        String nonce = hex(n);
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-DTU-Id", ID_APP);
        h.put("X-DTU-Ts", String.valueOf(ts));
        h.put("X-DTU-Nonce", nonce);
        h.put("X-DTU-Firma", firmar(BuildConfig.DTU_CLAVE_APP.getBytes(StandardCharsets.UTF_8),
                metodo, ruta, ts, nonce, cuerpo));
        return h;
    }

    static String firmar(byte[] clave, String metodo, String ruta, long ts, String nonce, byte[] cuerpo) {
        try {
            String mensaje = metodo.toUpperCase() + "\n" + ruta + "\n" + ts + "\n" + nonce + "\n"
                    + hex(MessageDigest.getInstance("SHA-256").digest(cuerpo));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(clave, "HmacSHA256"));
            return hex(mac.doFinal(mensaje.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | java.security.InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** Texto corto para la pantalla: "vía servidor · hace 40 s". */
    public static String etiqueta(JSONObject e) {
        long s = e.optLong("_edad_s");
        String edad = s < 90 ? s + " s" : s < 5400 ? (s / 60) + " min" : (s / 3600) + " h";
        return "Vía servidor (fuera de tu red) · dato de hace " + edad;
    }
}
