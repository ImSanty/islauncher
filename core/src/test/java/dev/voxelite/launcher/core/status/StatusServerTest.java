package dev.voxelite.launcher.core.status;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

import org.junit.jupiter.api.Test;

/**
 * X7: los lengths del protocolo (controlados por el servidor remoto) no
 * pueden negativear una allocation ni pedir OOM, y el varint unificado
 * siempre falla como IOException declarada.
 */
class StatusServerTest {

    @Test
    void varintRoundTrip() throws IOException {
        for (int val : new int[] { 0, 1, 127, 128, 300, 16383, 16384, Integer.MAX_VALUE }) {
            byte[] encoded = StatusServer.varint(val);
            assertEquals(val, StatusServer.readVarint(new ByteArrayInputStream(encoded)),
                "round-trip de " + val);
        }
    }

    @Test
    void readVarintMasDeCincoBytesLanzaIOException() {
        byte[] seis = { (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x01 };
        assertThrows(IOException.class, () -> StatusServer.readVarint(new ByteArrayInputStream(seis)));
    }

    @Test
    void readVarintEofLanzaIOException() {
        byte[] truncado = { (byte) 0x80, (byte) 0x80 };
        assertThrows(IOException.class, () -> StatusServer.readVarint(new ByteArrayInputStream(truncado)));
    }

    @Test
    void longitudNegativaRemotaLanzaIoExceptionNoNegativeArray() throws Exception {
        // Servidor hostil: 5 bytes que overflowean el int a negativo.
        // Antes: NegativeArraySizeException en `new byte[readVarint(in)]`.
        try (ServerSocket server = new ServerSocket(0)) {
            Thread hostil = new Thread(() -> {
                try (Socket s = server.accept()) {
                    s.setSoTimeout(2000);
                    try {
                        s.getInputStream().read(new byte[512]); // drena el handshake
                    } catch (IOException ignored) {
                    }
                    s.getOutputStream().write(new byte[] {
                        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x0F });
                    s.getOutputStream().flush();
                    Thread.sleep(300); // da tiempo al cliente a leer antes del close
                } catch (Exception ignored) {
                }
            });
            hostil.start();
            StatusServer ss = new StatusServer("127.0.0.1", server.getLocalPort());
            IOException e = assertThrows(IOException.class, ss::getStatus);
            hostil.join(5000);
            assertNotNull(e.getMessage());
            assertTrue(e.getMessage().contains("longitud"),
                "el fallo sale como IOException con mensaje de longitud: " + e.getMessage());
        }
    }
}