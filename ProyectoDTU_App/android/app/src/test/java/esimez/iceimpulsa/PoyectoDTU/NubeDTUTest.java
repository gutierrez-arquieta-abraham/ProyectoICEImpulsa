package esimez.iceimpulsa.PoyectoDTU;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

/** La firma de la app debe ser idéntica a la del servidor (dtu_backend.py) y del ESP32 (nube.py). */
public class NubeDTUTest {

    @Test
    public void firmaCoincideConServidorYEsp32() {
        String f = NubeDTU.firmar("kkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkk".getBytes(StandardCharsets.UTF_8),
                "POST", "/api/dtu/tanque", 1796600000L, "0011223344556677",
                "{\"a\":1}".getBytes(StandardCharsets.UTF_8));
        assertEquals("ba14441e29370fc4cdd3c34d05a23225169b9241356c5a8517740bb9ec7db3d4", f);
    }
}
