package dev.voxelite.launcher.core.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;

/** A3: el contrato remoto usa `client_id` (snake_case, como maintenance_message/dataDirectory). */
class LauncherConfigTest {

    private static final Gson GSON = new Gson();

    @Test
    void clientIdSeLeeDeLaLlaveRemota() {
        // A3: sin @SerializedName("client_id") Gson mapeaba por nombre de campo
        // y `client_id` del JSON nunca matcheaba `clientId` → quedaba null y el
        // servidor no podía cambiar el client_id sin tocar el port (el original
        // Electron lee this.config.client_id — launcher.js:175).
        LauncherConfig cfg = GSON.fromJson(
            "{\"client_id\":\"abc123\",\"online\":true,\"maintenance\":false,"
                + "\"maintenance_message\":\"hola\",\"rss\":\"https://rss.example\","
                + "\"dataDirectory\":\"C:/datos\"}",
            LauncherConfig.class);
        assertEquals("abc123", cfg.clientId());
        assertEquals("hola", cfg.maintenanceMessage());
        assertEquals("C:/datos", cfg.dataDirectory());
        assertTrue(cfg.isMicrosoft());
    }

    @Test
    void clientIdAusenteQuedaNullComoHoy() {
        // el config.json en vivo no incluye client_id hoy: el comportamiento
        // queda igual (clientId null → Microsoft cae a DEFAULT_CLIENT_ID)
        LauncherConfig cfg = GSON.fromJson("{\"online\":true}", LauncherConfig.class);
        assertNull(cfg.clientId());
        assertTrue(cfg.isMicrosoft());
    }
}