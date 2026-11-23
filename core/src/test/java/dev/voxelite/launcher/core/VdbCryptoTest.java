package dev.voxelite.launcher.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import dev.voxelite.launcher.core.db.VdbCrypto;

class VdbCryptoTest {

    @Test
    void roundTrip() {
        String plain = "{\"accounts\":[{\"id\":1,\"json_data\":\"{}\"}]}";
        String encrypted = VdbCrypto.encrypt(plain);
        assertEquals(plain, VdbCrypto.decrypt(encrypted));
    }

    @Test
    void formatoIvCipherHex() {
        String encrypted = VdbCrypto.encrypt("hola");
        assertTrue(encrypted.matches("^[0-9a-f]{32}:[0-9a-f]+$"),
            "debe ser iv_hex(32):cipher_hex, como el .vdb del launcher Electron");
    }

    @Test
    void decryptInvalidoDevuelveNull() {
        assertNull(VdbCrypto.decrypt("no-es-hex:xyz"));
        assertNull(VdbCrypto.decrypt("deadbeefcafebabe1234567890123456:zz"));
    }

    /**
     * Compatibilidad con un .vdb real generado por el launcher Electron
     * (solo local; se salta en CI). Path configurable con -Dvoxelite.vdb.dir.
     */
    @Test
    void leeVdbDelLauncherElectron() throws Exception {
        String dir = System.getProperty("voxelite.vdb.dir", "C:/Cosas/Dev/VoxeliteLauncher/data/Launcher");
        Path file = Path.of(dir, "configClient.vdb");
        Assumptions.assumeTrue(Files.exists(file), "no hay .vdb real del launcher Electron en " + dir);
        String plain = VdbCrypto.decrypt(Files.readString(file));
        assertNotNull(plain, "decrypt falló: key/IV/formato incompatibles");
        com.google.gson.JsonParser.parseString(plain).getAsJsonArray();
    }
}
