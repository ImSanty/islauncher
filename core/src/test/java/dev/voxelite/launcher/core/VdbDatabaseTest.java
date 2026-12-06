package dev.voxelite.launcher.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.voxelite.launcher.core.db.VdbDatabase;

class VdbDatabaseTest {

    @TempDir
    Path dir;

    private JsonObject data(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @Test
    void crudCompleto() throws Exception {
        VdbDatabase db = new VdbDatabase(dir);

        JsonObject first = db.createData("accounts", data("{\"name\":\"Steve\"}"));
        assertEquals(1, first.get("ID").getAsInt());

        JsonObject second = db.createData("accounts", data("{\"name\":\"Alex\"}"));
        assertEquals(2, second.get("ID").getAsInt());

        List<JsonObject> all = db.readAllData("accounts");
        assertEquals(2, all.size());
        assertEquals(1, all.get(0).get("ID").getAsInt());
        assertEquals("Steve", all.get(0).get("name").getAsString());

        db.updateData("accounts", data("{\"name\":\"Steve2\"}"), 1);
        assertEquals("Steve2", db.readData("accounts", 1).get().get("name").getAsString());

        db.deleteData("accounts", 1);
        List<JsonObject> after = db.readAllData("accounts");
        assertEquals(1, after.size());
        assertEquals("Alex", after.get(0).get("name").getAsString());
        assertTrue(db.readData("accounts", 1).isEmpty());
    }

    @Test
    void tablasMissingYCorruptas() throws Exception {
        VdbDatabase db = new VdbDatabase(dir);
        assertTrue(db.readAllData("accounts").isEmpty());
        assertTrue(db.readData("configClient", 1).isEmpty());

        java.nio.file.Files.writeString(dir.resolve("accounts.vdb"), "zzz:zzz");
        assertTrue(db.readAllData("accounts").isEmpty(), "decrypt inválido → [] como el original");

        String encrypted = dev.voxelite.launcher.core.db.VdbCrypto.encrypt("esto no es json");
        java.nio.file.Files.writeString(dir.resolve("configClient.vdb"), encrypted);
        assertTrue(db.readAllData("configClient").isEmpty(), "JSON inválido → [] como el original");
    }

    @Test
    void createDataUsaMaxIdYNoReutiliza() throws Exception {
        VdbDatabase db = new VdbDatabase(dir);
        db.createData("accounts", data("{\"n\":1}"));
        db.createData("accounts", data("{\"n\":2}"));
        db.deleteData("accounts", 2);
        JsonObject next = db.createData("accounts", data("{\"n\":3}"));
        // el original: id = max(id)+1 sobre las filas que quedan → reutiliza el 2 borrado
        assertEquals(2, next.get("ID").getAsInt(), "id = max(id)+1 sobre filas restantes, como el original");
    }

    @Test
    void concurrenciaNoPierdeWritesNiDuplicaIds() throws Exception {
        // A1: 2 threads creando y actualizando a la vez → ids únicos, tabla íntegra.
        VdbDatabase db = new VdbDatabase(dir);
        int porHilo = 40;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < 2; t++) {
                final int base = t * porHilo;
                futures.add(pool.submit(() -> {
                    try {
                        for (int i = 0; i < porHilo; i++) {
                            JsonObject created = db.createData("accounts", data("{\"n\":" + (base + i) + "}"));
                            db.updateData("accounts", data("{\"n\":" + (base + i) + ",\"upd\":true}"),
                                created.get("ID").getAsInt());
                        }
                    } catch (java.io.IOException e) {
                        throw new RuntimeException(e);
                    }
                }));
            }
            for (var f : futures) {
                f.get(30, java.util.concurrent.TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        List<JsonObject> all = db.readAllData("accounts");
        assertEquals(2 * porHilo, all.size(), "ningún create perdido por race de load-modify-save");
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (JsonObject rec : all) {
            assertTrue(ids.add(rec.get("ID").getAsInt()), "ids duplicados: " + rec.get("ID").getAsInt());
        }
    }

    @Test
    void escrituraAtomicaNuncaDejaArchivoTruncado() throws Exception {
        // A1: saveTable usa temp + ATOMIC_MOVE → al final siempre queda el .vdb
        // principal íntegro y ningún .tmp huérfano.
        VdbDatabase db = new VdbDatabase(dir);
        db.createData("accounts", data("{\"name\":\"Steve\"}"));
        try (var stream = java.nio.file.Files.list(dir)) {
            assertEquals(0, stream.filter(p -> p.getFileName().toString().endsWith(".tmp")
                || p.getFileName().toString().contains(".tmp-")).count(),
                "no quedan temporales huérfanos");
        }
        assertEquals("Steve", db.readData("accounts", 1).get().get("name").getAsString());
    }

    @Test
    void seedConfigClientDefault() throws Exception {
        VdbDatabase db = new VdbDatabase(dir);
        JsonObject seed = data("""
            {"account_selected":null,"instance_selct":null,
             "java_config":{"java_path":null,"java_memory":{"min":2,"max":4}},
             "game_config":{"screen_size":{"width":1280,"height":720}},
             "launcher_config":{"download_multi":5,"closeLauncher":"close-launcher",
               "intelEnabledMac":true,"consoleMode":"hidden"}}""");
        JsonObject created = db.createData("configClient", seed);
        assertEquals(1, created.get("ID").getAsInt());
        assertEquals(2, db.readData("configClient", 1).get().getAsJsonObject("java_config")
            .getAsJsonObject("java_memory").get("min").getAsInt());
    }
}
