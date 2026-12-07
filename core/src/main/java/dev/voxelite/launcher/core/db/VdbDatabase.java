package dev.voxelite.launcher.core.db;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Base de datos .vdb (T1.3): tablas como array `{id, json_data}` encriptado,
 * ruta `%APPDATA%/voxelite-launcher/database` (userData de Electron), CRUD
 * idéntico al original (createData con id secuencial, readData, readAllData,
 * updateData, deleteData).
 *
 * Thread-safety (A1): el launcher comparte UNA instancia (LauncherContext) con
 * un pool de workers → las operaciones load-modify-save de createData/updateData/
 * deleteData se serializan con un lock por instancia; saveTable escribe de forma
 * atómica (temp + ATOMIC_MOVE) para que un lector concurrente nunca vea el
 * archivo truncado (a mitad de writeString la tabla se decrypt → null → [] y un
 * update posterior persistía la tabla vaciada = pérdida total de cuentas).
 */
public class VdbDatabase {

    /** userData de Electron: %APPDATA%/<package.json name> = voxelite-launcher. */
    public static Path defaultUserData() {
        return Path.of(System.getenv("APPDATA"), "voxelite-launcher");
    }

    private final Path baseDir;

    /** Serializa las operaciones load-modify-save de esta instancia (A1). */
    private final Object lock = new Object();

    // Batch 3 #37: Gson estático — antes `new Gson()` por cada serialización
    // (saveTable/createData/updateData). Gson es thread-safe para toJson y
    // construirlo por llamada era desperdicio en el path caliente del .vdb.
    private static final Gson GSON = new Gson();

    public VdbDatabase(Path baseDir) {
        this.baseDir = baseDir;
    }

    /** Variante con la ruta real del launcher original. */
    public static VdbDatabase forUserData() {
        return new VdbDatabase(defaultUserData().resolve("database"));
    }

    public Path getFilePath(String tableName) {
        return baseDir.resolve(tableName + ".vdb");
    }

    private void ensurePath() throws IOException {
        if (!Files.exists(baseDir)) {
            Files.createDirectories(baseDir);
        }
    }

    /** loadTable: decrypt null → []; JSON inválido → []. */
    List<JsonObject> loadTable(String tableName) throws IOException {
        ensurePath();
        Path file = getFilePath(tableName);
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        String encrypted = Files.readString(file, StandardCharsets.UTF_8);
        String json = VdbCrypto.decrypt(encrypted);
        if (json == null) {
            return new ArrayList<>();
        }
        try {
            List<JsonObject> table = new ArrayList<>();
            for (var element : JsonParser.parseString(json).getAsJsonArray()) {
                if (element.isJsonObject()) {
                    table.add(element.getAsJsonObject());
                }
            }
            return table;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /**
     * Escritura atómica (A1): serializa a un temporal en el mismo directorio y
     * publica con ATOMIC_MOVE (REPLACE_EXISTING) — un lector concurrente (el
     * launcher Electron, otro hilo) ve o el archivo viejo completo o el nuevo
     * completo, nunca un state intermedio/truncado.
     */
    private void saveTable(String tableName, List<JsonObject> data) throws IOException {
        ensurePath();
        Path file = getFilePath(tableName);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp-" + ProcessHandle.current().pid());
        try {
            Files.writeString(tmp, VdbCrypto.encrypt(GSON.toJson(data)),
                StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp); // no-op si el move ya lo consumió
        }
    }

    /** createData: id = max(id)+1 (1 si vacío); devuelve data + ID. */
    public JsonObject createData(String tableName, JsonObject data) throws IOException {
        synchronized (lock) {
            List<JsonObject> table = loadTable(tableName);
            int id = 1;
            for (JsonObject record : table) {
                if (record.has("id") && record.get("id").getAsInt() >= id) {
                    id = record.get("id").getAsInt() + 1;
                }
            }
            JsonObject record = new JsonObject();
            record.addProperty("id", id);
            record.addProperty("json_data", GSON.toJson(data));
            table.add(record);
            saveTable(tableName, table);
            JsonObject result = JsonParser.parseString(record.get("json_data").getAsString()).getAsJsonObject();
            result.addProperty("ID", id);
            return result;
        }
    }

    /** readData: record con id==key, data + ID; ausente → empty. */
    public Optional<JsonObject> readData(String tableName, int key) throws IOException {
        synchronized (lock) {
            for (JsonObject record : loadTable(tableName)) {
                if (record.has("id") && record.get("id").getAsInt() == key) {
                    JsonObject data = JsonParser.parseString(record.get("json_data").getAsString()).getAsJsonObject();
                    data.addProperty("ID", record.get("id").getAsInt());
                    return Optional.of(data);
                }
            }
            return Optional.empty();
        }
    }

    public List<JsonObject> readAllData(String tableName) throws IOException {
        synchronized (lock) {
            List<JsonObject> out = new ArrayList<>();
            for (JsonObject record : loadTable(tableName)) {
                JsonObject data = JsonParser.parseString(record.get("json_data").getAsString()).getAsJsonObject();
                data.addProperty("ID", record.get("id").getAsInt());
                out.add(data);
            }
            return out;
        }
    }

    /** updateData: reemplaza json_data del record key (no-op si no existe). */
    public void updateData(String tableName, JsonObject data, int key) throws IOException {
        synchronized (lock) {
            List<JsonObject> table = loadTable(tableName);
            for (JsonObject record : table) {
                if (record.has("id") && record.get("id").getAsInt() == key) {
                    record.addProperty("json_data", GSON.toJson(data));
                    saveTable(tableName, table);
                    return;
                }
            }
        }
    }

    public void updateData(String tableName, JsonObject data) throws IOException {
        updateData(tableName, data, 1);
    }

    /** deleteData: filtra el record key; solo reescribe si eliminó algo. */
    public void deleteData(String tableName, int key) throws IOException {
        synchronized (lock) {
            List<JsonObject> table = loadTable(tableName);
            List<JsonObject> filtered = new ArrayList<>();
            for (JsonObject record : table) {
                if (!record.has("id") || record.get("id").getAsInt() != key) {
                    filtered.add(record);
                }
            }
            if (filtered.size() != table.size()) {
                saveTable(tableName, filtered);
            }
        }
    }

    public void deleteData(String tableName) throws IOException {
        deleteData(tableName, 1);
    }
}
