package esimez.iceimpulsa.PoyectoDTU;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class RutaTest {

    @Test
    public void idaYVueltaJson() throws JSONException {
        Ruta r = new Ruta();
        r.nombre = "Prueba";
        r.riego = Ruta.RIEGO_CONTINUO;
        r.agregar(19.5040123, -99.1468456, 5);
        r.agregar(19.5041, -99.1469, 0);
        JSONObject json = r.aJson();
        assertEquals(1, json.getInt("version"));
        assertEquals(2, json.getJSONArray("puntos").length());
        assertEquals(1, json.getJSONArray("puntos").getJSONObject(0).getInt("id"));

        Ruta copia = Ruta.desdeJson(new JSONObject(json.toString()));
        assertEquals("Prueba", copia.nombre);
        assertEquals(Ruta.RIEGO_CONTINUO, copia.riego);
        assertEquals(2, copia.puntos().size());
        assertEquals(19.5040123, copia.puntos().get(0).lat, 1e-9);
        assertEquals(5, copia.puntos().get(0).riegoSegundos);
    }

    @Test
    public void distanciaConocida() {
        // 0.001° de latitud ≈ 111.2 m
        assertEquals(111.2, Ruta.distanciaM(19.0, -99.0, 19.001, -99.0), 0.5);
    }

    @Test
    public void rechazaRutaVaciaOFueraDeRango() {
        assertThrows(JSONException.class, () -> Ruta.desdeJson(new JSONObject("{\"puntos\":[]}")));
        assertThrows(JSONException.class, () ->
                Ruta.desdeJson(new JSONObject("{\"puntos\":[{\"lat\":95,\"lon\":0}]}")));
    }
}
