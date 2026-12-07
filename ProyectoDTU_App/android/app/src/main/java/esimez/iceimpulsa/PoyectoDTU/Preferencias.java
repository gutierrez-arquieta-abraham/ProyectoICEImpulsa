package esimez.iceimpulsa.PoyectoDTU;

import android.content.Context;
import android.content.SharedPreferences;

/** Guarda las IP de los dos ESP32 (tanque y carro) y el modo de control del carro. */
public final class Preferencias {

    private static final String ARCHIVO = "dtu_preferencias";
    private static final String IP_TANQUE = "ip_tanque";
    private static final String IP_CARRO = "ip_carro";
    private static final String CARRO_BLE = "carro_ble";

    private Preferencias() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE);
    }

    public static String ipTanque(Context c) {
        return prefs(c).getString(IP_TANQUE, "192.168.1.50");
    }

    public static String ipCarro(Context c) {
        return prefs(c).getString(IP_CARRO, "192.168.1.51");
    }

    public static void guardar(Context c, String ipTanque, String ipCarro) {
        prefs(c).edit()
                .putString(IP_TANQUE, ipTanque.trim())
                .putString(IP_CARRO, ipCarro.trim())
                .apply();
    }

    public static boolean carroPorBluetooth(Context c) {
        return prefs(c).getBoolean(CARRO_BLE, false);
    }

    public static void guardarCarroPorBluetooth(Context c, boolean ble) {
        prefs(c).edit().putBoolean(CARRO_BLE, ble).apply();
    }

    /** Arma la URL base: acepta "192.168.1.50" o "192.168.1.50:8080". */
    public static String urlBase(String ip) {
        String limpia = ip.trim().replace("http://", "");
        if (limpia.endsWith("/")) limpia = limpia.substring(0, limpia.length() - 1);
        return "http://" + limpia;
    }
}
