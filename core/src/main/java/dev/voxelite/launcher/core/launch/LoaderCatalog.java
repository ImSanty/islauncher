package dev.voxelite.launcher.core.launch;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.voxelite.launcher.core.launch.MinecraftModels.VersionEntry;
import dev.voxelite.launcher.core.launch.MinecraftModels.VersionManifest;

/**
 * Catalogo para el dialog de creacion (PLAN-INSTANCES 3.1/3.2): versiones de
 * Minecraft del manifest de Mojang y builds de cada loader para una version
 * dada. Reusa los endpoints de `Utils.loader` (mismos que el launch engine).
 * Getter inyectable para tests sin red.
 */
public final class LoaderCatalog {

    /** Getter inyectable (tests sin red; default `Http::get`). */
    public interface Getter {
        String get(String url) throws Exception;
    }

    private static final Gson GSON = new Gson();

    private LoaderCatalog() {
    }

    /** Array JSON → lista de strings (null si la clave falta). */
    private static List<String> strings(JsonArray array) {
        if (array == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonElement element : array) {
            if (element.isJsonPrimitive()) {
                out.add(element.getAsString());
            }
        }
        return out;
    }

    /** Loaders ofrecidos en el dialog (orden de visualizacion). */
    public static final List<String> LOADER_TYPES =
        List.of("none", "forge", "neoforge", "fabric", "legacyfabric", "quilt");

    /**
     * Versiones de Minecraft del manifest. `filter`: "release" | "snapshot" |
     * "all" (release+snapshot). El manifest viene del mas nuevo al mas viejo.
     */
    public static List<VersionEntry> minecraft(Getter getter, String filter) throws Exception {
        String manifest = getter.get("https://launchermeta.mojang.com/mc/game/version_manifest_v2.json?_t="
            + Instant.now());
        VersionManifest parsed = GSON.fromJson(manifest, VersionManifest.class);
        if (parsed == null || parsed.versions() == null) {
            return List.of();
        }
        List<VersionEntry> out = new ArrayList<>();
        for (VersionEntry entry : parsed.versions()) {
            if (entry == null || entry.id() == null) {
                continue;
            }
            if ("release".equals(filter)) {
                if ("release".equals(entry.type())) {
                    out.add(entry);
                }
            } else if ("snapshot".equals(filter)) {
                if ("snapshot".equals(entry.type())) {
                    out.add(entry);
                }
            } else if ("release".equals(entry.type()) || "snapshot".equals(entry.type())) {
                out.add(entry);
            }
        }
        return out;
    }

    /**
     * Builds de loader para una version de Minecraft (lista vacia si el
     * endpoint no la soporta). forge/neoforge usan la metadata de maven;
     * fabric/legacyfabric/quilt el endpoint per-version `<metaData>/loader/<mc>`.
     */
    public static List<String> loaderBuilds(Getter getter, String type, String mcVersion) throws Exception {
        Map<String, String> endpoints = Utils.loader(type);
        if (endpoints == null || mcVersion == null || mcVersion.isBlank()) {
            return List.of();
        }
        switch (type) {
            case "forge": {
                // maven-metadata.json: { "<mc>": [ "<mc>-<build>", ... ] }
                JsonObject byVersion = JsonParser.parseString(getter.get(endpoints.get("metaData"))).getAsJsonObject();
                List<String> builds = strings(byVersion.getAsJsonArray(mcVersion));
                return builds == null ? List.of() : builds;
            }
            case "neoforge": {
                JsonObject meta = JsonParser.parseString(getter.get(endpoints.get("metaData"))).getAsJsonObject();
                List<String> all = strings(meta.getAsJsonArray("versions"));
                List<String> out = new ArrayList<>();
                if (all != null) {
                    for (String build : all) {
                        if (mcVersion.equals(NeoForge.neoforgeVersionToMinecraft(build))) {
                            out.add(build);
                        }
                    }
                }
                return out;
            }
            default: {
                // fabric / legacyfabric / quilt: array de {loader:{version,...}}
                JsonElement parsed = JsonParser
                    .parseString(getter.get(endpoints.get("metaData") + "/loader/" + mcVersion));
                List<String> out = new ArrayList<>();
                if (parsed.isJsonArray()) {
                    for (JsonElement entry : parsed.getAsJsonArray()) {
                        if (!entry.isJsonObject()) {
                            continue;
                        }
                        JsonObject obj = entry.getAsJsonObject();
                        JsonObject loader = obj.has("loader") && obj.get("loader").isJsonObject()
                            ? obj.getAsJsonObject("loader") : obj;
                        JsonElement version = loader.has("version") ? loader.get("version") : obj.get("version");
                        if (version != null && version.isJsonPrimitive() && version.getAsString() != null) {
                            out.add(version.getAsString());
                        }
                    }
                }
                return out;
            }
        }
    }
}