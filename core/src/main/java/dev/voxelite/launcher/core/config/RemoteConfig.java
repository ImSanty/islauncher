package dev.voxelite.launcher.core.config;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;

import dev.voxelite.launcher.core.net.Http;
import dev.voxelite.launcher.core.news.NewsItem;
import dev.voxelite.launcher.core.news.RssParser;

/**
 * RemoteConfig (T1.1, T1.2, T1.5): endpoints derivados de la base
 * `https://api.imsanty.com/v1` (package.json `url` del original),
 * GetConfig / getInstanceList / getNews con la semántica de rejects original.
 */
public class RemoteConfig {

    public static final String DEFAULT_BASE = "https://api.imsanty.com/v1";

    private static final Gson GSON = new Gson();

    private final String base;

    public RemoteConfig() {
        this(DEFAULT_BASE);
    }

    /** Base inyectable (tests); se recorta la barra final como el original. */
    public RemoteConfig(String base) {
        this.base = base.replaceAll("/+$", "");
    }

    public String configUrl() {
        return base + "/launcher/config/config.json";
    }

    public String newsUrl() {
        return base + "/launcher/config/news.json";
    }

    public String instancesUrl() {
        return base + "/launcher/config/instances.json";
    }

    public String filesEndpoint() {
        return base + "/launcher/files";
    }

    /** GetConfig del original: 200 → json; no-200/conexión → reject {error}. */
    public LauncherConfig getConfig() throws ConfigException {
        String body;
        try {
            body = Http.get(configUrl());
        } catch (Http.HttpException e) {
            throw ConfigException.connection(e.getMessage());
        }
        try {
            return GSON.fromJson(body, LauncherConfig.class);
        } catch (Exception e) {
            throw ConfigException.connection("parse");
        }
    }

    /** getInstanceList: array → normalize; objeto {name: data} → flatten de la clave como name. */
    public List<InstanceEntry> getInstanceList() {
        String body;
        try {
            body = Http.get(instancesUrl());
        } catch (Http.HttpException e) {
            return List.of();
        }
        try {
            JsonElement payload = JsonParser.parseString(body);
            List<InstanceEntry> out = new ArrayList<>();
            if (payload.isJsonArray()) {
                for (JsonElement entry : payload.getAsJsonArray()) {
                    if (entry.isJsonObject()) {
                        InstanceEntry e = normalize(entry.getAsJsonObject());
                        if (e != null) {
                            out.add(e);
                        }
                    }
                }
            } else if (payload.isJsonObject()) {
                for (var e : payload.getAsJsonObject().entrySet()) {
                    JsonObject merged = new JsonObject();
                    merged.addProperty("name", e.getKey());
                    if (e.getValue().isJsonObject()) {
                        for (var f : e.getValue().getAsJsonObject().entrySet()) {
                            merged.add(f.getKey(), f.getValue());
                        }
                    }
                    InstanceEntry normalized = normalize(merged);
                    if (normalized != null) {
                        out.add(normalized);
                    }
                }
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * normalizeInstanceEntry (T1.2): name desde name/instance; url default a
     * `${filesEndpoint}?instance=${encodeURIComponent(name)}`.
     */
    public InstanceEntry normalize(JsonObject entry) {
        String name = str(entry, "name");
        if (name.isEmpty()) {
            name = str(entry, "instance");
        }
        if (name.isEmpty()) {
            return null;
        }
        String url = str(entry, "url");
        if (url.isEmpty()) {
            url = filesEndpoint() + "?instance=" + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        }
        return new InstanceEntry(
            name,
            url,
            bool(entry, "verify"),
            strList(entry, "ignored"),
            bool(entry, "whitelistActive"),
            strList(entry, "whitelist"),
            str(entry, "status"),
            Loader.from(entry.get("loadder")),
            entry);
    }

    private static Boolean bool(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isBoolean()
            ? o.get(key).getAsBoolean()
            : null;
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isString()
            ? o.get(key).getAsString()
            : "";
    }

    private static List<String> strList(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        if (o.has(key) && o.get(key).isJsonArray()) {
            for (JsonElement e : o.get(key).getAsJsonArray()) {
                if (e.isJsonPrimitive()) {
                    out.add(e.getAsString());
                }
            }
        }
        return out;
    }

    /** getNews (T1.5): RSS si config.rss; si no news.json (fields title/content/author/publish_date). */
    public List<NewsItem> getNews() throws ConfigException {
        LauncherConfig cfg = getConfig();
        if (cfg.rss() != null && !cfg.rss().isEmpty()) {
            String xml;
            try {
                xml = Http.get(cfg.rss());
            } catch (Http.HttpException e) {
                throw ConfigException.connection(e.getMessage());
            }
            return RssParser.parse(xml);
        }
        String body;
        try {
            body = Http.get(newsUrl());
        } catch (Http.HttpException e) {
            throw ConfigException.connection(e.getMessage());
        }
        try {
            NewsItem[] items = GSON.fromJson(body, NewsItem[].class);
            return List.of(items);
        } catch (Exception e) {
            throw ConfigException.connection("parse");
        }
    }

    /** Loader con los typos originales (`loadder`, `loadder_type`, `loadder_version`). */
    public record Loader(
        @SerializedName("minecraft_version") String minecraftVersion,
        @SerializedName("loadder_type") String loadderType,
        @SerializedName("loadder_version") String loadderVersion) {

        static Loader from(JsonElement element) {
            if (element == null || !element.isJsonObject()) {
                return null;
            }
            return GSON.fromJson(element, Loader.class);
        }
    }

    public record InstanceEntry(
        String name,
        String url,
        Boolean verify,
        List<String> ignored,
        Boolean whitelistActive,
        List<String> whitelist,
        String status,
        Loader loadder,
        /** JSON completo del entry, para el Launch engine (Fase 3). */
        JsonObject raw,
        /** Metadata de una instancia local (`instance.json`); null en las del servidor. */
        dev.voxelite.launcher.core.instance.LocalInstance local) {

        /** Constructor de las instancias del servidor (sin metadata local). */
        public InstanceEntry(String name, String url, Boolean verify, List<String> ignored,
            Boolean whitelistActive, List<String> whitelist, String status, Loader loadder, JsonObject raw) {
            this(name, url, verify, ignored, whitelistActive, whitelist, status, loadder, raw, null);
        }

        /** true si la entry es una instancia local (PLAN-INSTANCES Fase 1). */
        public boolean isLocal() {
            return local != null;
        }
    }
}
