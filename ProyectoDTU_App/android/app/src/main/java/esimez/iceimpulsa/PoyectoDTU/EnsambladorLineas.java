package esimez.iceimpulsa.PoyectoDTU;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Une lo que llega por Bluetooth en trozos: una línea JSON empieza con "{" y termina en "\n"
 * (puede venir partida y con acentos en UTF-8); fuera de una línea, cada byte es un eco
 * de un carácter (las órdenes del carro).
 */
final class EnsambladorLineas {

    interface Salida {
        void eco(char c);

        void linea(String texto);
    }

    private static final int MAX_LINEA = 8192;
    private final ByteArrayOutputStream linea = new ByteArrayOutputStream();
    private final Salida salida;

    EnsambladorLineas(Salida salida) {
        this.salida = salida;
    }

    synchronized void reiniciar() {
        linea.reset();
    }

    synchronized void agregar(byte[] datos) {
        if (datos == null) return;
        for (byte b : datos) {
            if (linea.size() == 0 && b != '{') {
                if (b != '\n' && b != '\r') salida.eco((char) (b & 0xFF));
                continue;
            }
            if (b == '\n') {
                String texto = new String(linea.toByteArray(), StandardCharsets.UTF_8);
                linea.reset();
                salida.linea(texto);
            } else if (linea.size() < MAX_LINEA) {
                linea.write(b);
            } else {
                linea.reset();          // línea corrupta: se descarta
            }
        }
    }
}
