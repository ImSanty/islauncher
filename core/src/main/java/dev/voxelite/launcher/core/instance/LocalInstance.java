package dev.voxelite.launcher.core.instance;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonWriter;

/**
 * `instance.json` de una instancia local (PLAN-INSTANCES 1.1): archivo JSON
 * aditivo dentro de la carpeta de la instancia, fuera de los esquemas
 * compartidos (instances.json del servidor, config.json, .vdb).
 *
 * El nombre visible es `name`; la carpeta es el slug derivado (ver
 * InstanceStore). `source` siempre es "local" — las instancias del servidor no
 * tienen este archivo. Gson omite los campos null al escribir, asi que el
 * reader trata toda clave ausente como null (fail-fast solo en name/formato).
 */
public record LocalInstance(
    String name,
    String icon,
    String notes,
    String source,
    @SerializedName("minecraft_version") String minecraftVersion,
    Loader loader,
    Java java,
    Memory memory,
    Long created,
    Long lastLaunch) {

    public static final String SOURCE = "local";

    private static final Gson GSON = new Gson();

    /** Loader de la instancia: `type` null/"none" = vanilla. */
    public record Loader(
        @SerializedName("type") String type,
        @SerializedName("build") String build) {

        public boolean enabled() {
            return type != null && !type.isBlank() && !"none".equalsIgnoreCase(type.trim());
        }

        public String normalizedType() {
            return enabled() ? type.trim().toLowerCase() : null;
        }
    }

    /** Override de java (path propio, version de runtime, args y env); null =
     *  global (java_config). `args`/`env` son texto separado por espacios,
     *  misma semantica que java_config.java_args/java_env (aditivo: ausente = null). */
    public record Java(
        @SerializedName("path") String path,
        @SerializedName("version") String version,
        @SerializedName("args") String args,
        @SerializedName("env") String env) {
    }

    /** Override de memoria en GB (mismo formato que java_config.java_memory). */
    public record Memory(
        @SerializedName("min") Double min,
        @SerializedName("max") Double max) {
    }

    /** Copia con el timestamp de ultimo launch actualizado. */
    public LocalInstance withLastLaunch(long timestamp) {
        return new LocalInstance(name, icon, notes, source, minecraftVersion,
            loader, java, memory, created, timestamp);
    }

    /** true si el loader de la instancia se instala al lanzar. */
    public boolean hasLoader() {
        return loader != null && loader.enabled();
    }

    /**
     * Reader fail-fast: archivo ausente/no-objeto/name vacio → InstanceException.
     * Claves ausentes → null (Gson las omite al escribir).
     */
    public static LocalInstance read(Path file) throws InstanceException {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new InstanceException("No se pudo leer instance.json: " + e.getMessage(), e);
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (JsonSyntaxException e) {
            throw new InstanceException("instance.json invalido (JSON roto)", e);
        }
        if (parsed == null || !parsed.isJsonObject()) {
            throw new InstanceException("instance.json invalido (no es un objeto)");
        }
        JsonObject obj = parsed.getAsJsonObject();
        LocalInstance local = GSON.fromJson(obj, LocalInstance.class);
        if (local == null || local.name() == null || local.name().isBlank()) {
            throw new InstanceException("instance.json invalido (falta name)");
        }
        return local;
    }

    /**
     * Writer: crea el directorio padre si falta; indent 4 (convencion del
     * proyecto) via JsonWriter + newline final. GsonBuilder no expone setIndent
     * en la version resuelta, se escribe con el TypeAdapter sobre el writer.
     */
    public void write(Path file) throws InstanceException {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            StringWriter buffer = new StringWriter();
            try (JsonWriter writer = new JsonWriter(buffer)) {
                writer.setIndent("    ");
                GSON.getAdapter(TypeToken.get(LocalInstance.class)).write(writer, this);
            }
            Files.writeString(file, buffer.toString() + "\n", StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new InstanceException("No se pudo escribir instance.json: " + e.getMessage(), e);
        }
    }
}