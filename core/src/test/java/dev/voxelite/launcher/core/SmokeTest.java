package dev.voxelite.launcher.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SmokeTest {

    @Test
    void gsonDisponible() {
        var json = com.google.gson.JsonParser.parseString("{\"online\": false}");
        assertFalse(json.getAsJsonObject().get("online").getAsBoolean());
    }
}
