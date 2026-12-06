package esimez.iceimpulsa.PoyectoDTU;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Ruta del carro de riego. Se guarda y se envía como objeto JSON
 * (formato descrito en docs/protocolo_json.md):
 *
 * {
 *   "version": 1, "nombre": "...", "creada": "2026-12-05T18:30:00",
 *   "velocidad": 60, "tolerancia_m": 3, "riego": "en_puntos",
 *   "puntos": [ {"id": 1, "lat": 19.5, "lon": -99.1, "riego_s": 5}, ... ]
 * }
 */
public class Ruta {

    public static final int VERSION = 1;
    public static final String RIEGO_EN_PUNTOS = "en_puntos";
    public static final String RIEGO_CONTINUO = "continuo";
    public static final String RIEGO_APAGADO = "apagado";

    public static class Punto {
        public final double lat;
        public final double lon;
        public int riegoSegundos;

        public Punto(double lat, double lon, int riegoSegundos) {
            this.lat = lat;
            this.lon = lon;
            this.riegoSegundos = riegoSegundos;
        }
    }

    public String nombre;
    public int velocidad = 60;          // % de PWM de los motores
    public double toleranciaM = 3.0;    // radio para dar un punto por alcanzado
    public String riego = RIEGO_EN_PUNTOS;
    private final List<Punto> puntos = new ArrayList<>();

    public Ruta() {
        nombre = "Ruta " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
    }

    public List<Punto> puntos() {
        return Collections.unmodifiableList(puntos);
    }

    public void agregar(double lat, double lon, int riegoSegundos) {
        puntos.add(new Punto(lat, lon, riegoSegundos));
    }

    public void quitarUltimo() {
        if (!puntos.isEmpty()) puntos.remove(puntos.size() - 1);
    }

    public void limpiar() {
        puntos.clear();
    }

    public boolean vacia() {
        return puntos.isEmpty();
    }

    /** Distancia total de la ruta en metros (fórmula de haversine). */
    public double longitudMetros() {
        double total = 0;
        for (int i = 1; i < puntos.size(); i++) {
            total += distanciaM(puntos.get(i - 1).lat, puntos.get(i - 1).lon, puntos.get(i).lat, puntos.get(i).lon);
        }
        return total;
    }

    public static double distanciaM(double lat1, double lon1, double lat2, double lon2) {
        double f1 = Math.toRadians(lat1), f2 = Math.toRadians(lat2);
        double df = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(df / 2) * Math.sin(df / 2)
                + Math.cos(f1) * Math.cos(f2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * 6371000.0 * Math.asin(Math.sqrt(a));
    }

    // ------------------------------------------------------------------
    public JSONObject aJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("version", VERSION);
        json.put("nombre", nombre);
        json.put("creada", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date()));
        json.put("velocidad", velocidad);
        json.put("tolerancia_m", toleranciaM);
        json.put("riego", riego);
        JSONArray arreglo = new JSONArray();
        for (int i = 0; i < puntos.size(); i++) {
            Punto p = puntos.get(i);
            JSONObject o = new JSONObject();
            o.put("id", i + 1);
            o.put("lat", redondear(p.lat));
            o.put("lon", redondear(p.lon));
            o.put("riego_s", p.riegoSegundos);
            arreglo.put(o);
        }
        json.put("puntos", arreglo);
        return json;
    }

    public static Ruta desdeJson(JSONObject json) throws JSONException {
        Ruta ruta = new Ruta();
        ruta.nombre = json.optString("nombre", ruta.nombre);
        ruta.velocidad = json.optInt("velocidad", 60);
        ruta.toleranciaM = json.optDouble("tolerancia_m", 3.0);
        ruta.riego = json.optString("riego", RIEGO_EN_PUNTOS);
        JSONArray arreglo = json.getJSONArray("puntos");
        for (int i = 0; i < arreglo.length(); i++) {
            JSONObject o = arreglo.getJSONObject(i);
            double lat = o.getDouble("lat"), lon = o.getDouble("lon");
            if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
                throw new JSONException("Punto " + (i + 1) + " fuera de rango");
            }
            ruta.agregar(lat, lon, o.optInt("riego_s", 0));
        }
        if (ruta.vacia()) throw new JSONException("La ruta no tiene puntos");
        return ruta;
    }

    private static double redondear(double grados) {
        return Math.round(grados * 1e7) / 1e7;     // ~1 cm, más que suficiente para GPS
    }
}
