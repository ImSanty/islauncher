package dev.voxelite.launcher.core.db;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Base de datos .vdb (T1.3): tablas como array `{id, json_data}` encriptado,
 * ruta `%APPDATA%/voxelite-launcher/database` (userData de Electron), CRUD
 * idéntico al original (createData con id secuencial, readData, readAllData,
 * updateData, deleteData).
 */
public class VdbDatabase {

    /** userData de Electron: %APPDATA%/<package.json name> = voxelite-launcher. */
    public static Path defaultUserData() {
        return Path.of(System.getenv("APPDATA"), "voxelite-launcher");
    }

    private final Path baseDir;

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

    private void saveTable(String tableName, List<JsonObject> data) throws IOException {
        ensurePath();
        Files.writeString(getFilePath(tableName), VdbCrypto.encrypt(new com.google.gson.Gson().toJson(data)),
            StandardCharsets.UTF_8);
    }

    /** createData: id = max(id)+1 (1 si vacío); devuelve data + ID. */
    public JsonObject createData(String tableName, JsonObject data) throws IOException {
        List<JsonObject> table = loadTable(tableName);
        int id = 1;
        for (JsonObject record : table) {
            if (record.has("id") && record.get("id").getAsInt() >= id) {
                id = record.get("id").getAsInt() + 1;
            }
        }
        JsonObject record = new JsonObject();
        record.addProperty("id", id);
        record.addProperty("json_data", new com.google.gson.Gson().toJson(data));
        table.add(record);
        saveTable(tableName, table);
        JsonObject result = JsonParser.parseString(record.get("json_data").getAsString()).getAsJsonObject();
        result.addProperty("ID", id);
        return result;
    }

    /** readData: record con id==key, data + ID; ausente → empty. */
    public Optional<JsonObject> readData(String tableName, int key) throws IOException {
        for (JsonObject record : loadTable(tableName)) {
            if (record.has("id") && record.get("id").getAsInt() == key) {
                JsonObject data = JsonParser.parseString(record.get("json_data").getAsString()).getAsJsonObject();
                data.addProperty("ID", record.get("id").getAsInt());
                return Optional.of(data);
            }
        }
        return Optional.empty();
    }

    public List<JsonObject> readAllData(String tableName) throws IOException {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject record : loadTable(tableName)) {
            JsonObject data = JsonParser.parseString(record.get("json_data").getAsString()).getAsJsonObject();
            data.addProperty("ID", record.get("id").getAsInt());
            out.add(data);
        }
        return out;
    }

    /** updateData: reemplaza json_data del record key (no-op si no existe). */
    public void updateData(String tableName, JsonObject data, int key) throws IOException {
        List<JsonObject> table = loadTable(tableName);
        for (JsonObject record : table) {
            if (record.has("id") && record.get("id").getAsInt() == key) {
                record.addProperty("json_data", new com.google.gson.Gson().toJson(data));
                saveTable(tableName, table);
                return;
            }
        }
    }

    public void updateData(String tableName, JsonObject data) throws IOException {
        updateData(tableName, data, 1);
    }

    /** deleteData: filtra el record key; solo reescribe si eliminó algo. */
    public void deleteData(String tableName, int key) throws IOException {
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

    public void deleteData(String tableName) throws IOException {
        deleteData(tableName, 1);
    }
}
