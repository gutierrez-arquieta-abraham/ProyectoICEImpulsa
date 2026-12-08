package esimez.iceimpulsa.PoyectoDTU;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Lo que manda el ESP32 por Bluetooth se une bien aunque llegue en trozos de 20 bytes. */
public class EnsambladorLineasTest {

    private final List<String> lineas = new ArrayList<>();
    private final StringBuilder ecos = new StringBuilder();
    private final EnsambladorLineas e = new EnsambladorLineas(new EnsambladorLineas.Salida() {
        @Override
        public void eco(char c) {
            ecos.append(c);
        }

        @Override
        public void linea(String texto) {
            lineas.add(texto);
        }
    });

    private void enTrozos(byte[] datos, int tam) {
        for (int i = 0; i < datos.length; i += tam) {
            byte[] t = new byte[Math.min(tam, datos.length - i)];
            System.arraycopy(datos, i, t, 0, t.length);
            e.agregar(t);
        }
    }

    @Test
    public void uneLineaPartidaConAcentos() {
        String json = "{\"mensaje\":\"Navegación sin señal\",\"nivel_porcentaje\":58.2}";
        enTrozos((json + "\n").getBytes(StandardCharsets.UTF_8), 20);   // corta en medio de "ó" y "ñ"
        assertEquals(1, lineas.size());
        assertEquals(json, lineas.get(0));
    }

    @Test
    public void separaEcosDeLineas() {
        enTrozos("fs{\"a\":1}\nW{\"b\":2}\n".getBytes(StandardCharsets.UTF_8), 3);
        assertEquals("fsW", ecos.toString());
        assertEquals(2, lineas.size());
        assertEquals("{\"b\":2}", lineas.get(1));
    }

    @Test
    public void reiniciarDescartaLineaIncompleta() {
        e.agregar("{\"incompleta\":".getBytes(StandardCharsets.UTF_8));
        e.reiniciar();
        e.agregar("{\"ok\":true}\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, lineas.size());
        assertEquals("{\"ok\":true}", lineas.get(0));
    }
}
