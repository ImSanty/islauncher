package dev.voxelite.launcher.ui;

import java.io.IOException;
import java.net.CookieHandler;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cookie store persistente del WebView de login (paridad con el
 * `session.defaultSession` de Electron, `GUI/Electron.js:17-22`). JavaFX no
 * expone API pública de cookies (los internals `com.sun.webkit.network.*` no
 * se exportan), pero el WebEngine SÍ consulta `java.net.CookieHandler.getDefault()`
 * — verificado con probe 2026-12-07 (GET/PUT del handler con `set-cookie` en
 * los headers de respuesta). Sin persistencia cada login arranca como
 * dispositivo nuevo: Microsoft exige 2FA push y el push falla en el WebView
 * ("Request wasn't sent / We couldn't send a request to your mobile device"),
 * mientras el Electron — que conserva las cookies de dispositivo y solo borra
 * `live.com` antes de cada login — entra directo.
 *
 * Formato: una cookie por línea, `domain|path|expiry|secure|name|value`, con
 * `value` en base64 (los valores de cookie traen `;`, `|` y espacios). Archivo
 * propio del launcher en `%APPDATA%\voxelite-launcher` (no toca los esquemas
 * compartidos: `.vdb`, config remoto, instances.json).
 *
 * `extends` y no `implements`: en el toolchain del repo (Temurin 21.0.11+10,
 * abril 2026) `java.net.CookieHandler` es una clase abstracta (get/put
 * abstracts con `throws IOException`), no la interfaz de las versiones
 * anteriores — verificado con javap 2026-12-07.
 */
public final class WebCookieStore extends CookieHandler {

    private record Rec(String domain, String path, long expiry, boolean secure, String name, String value) {

        String line() {
            return domain + "|" + path + "|" + expiry + "|" + (secure ? "1" : "0") + "|" + name + "|"
                + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }

        static Rec parseLine(String l) {
            String[] p = l.split("\\|", 6);
            if (p.length < 6) {
                return null;
            }
            try {
                return new Rec(p[0], p[1], Long.parseLong(p[2]), "1".equals(p[3]), p[4],
                    new String(Base64.getDecoder().decode(p[5]), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    private final Path file;
    private final List<Rec> cookies = new ArrayList<>();

    public WebCookieStore(Path file) {
        this.file = file;
        load();
        // Electron.js:17-22: borra las cookies live.com antes de cada login
        // (sesión Microsoft frescas) y conserva el resto (dispositivo
        // reconocido por login.microsoftonline.com). Mismo corte sobre el store.
        cookies.removeIf(c -> c.domain().endsWith("live.com"));
        save();
    }

    @Override
    public synchronized Map<String, List<String>> get(URI uri, Map<String, List<String>> requestHeaders) {
        String host = uri.getHost() == null ? "" : uri.getHost();
        String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
        List<String> joined = new ArrayList<>();
        for (Rec c : cookies) {
            if (c.expiry() > 0 && c.expiry() <= System.currentTimeMillis()) {
                continue;
            }
            if (!domainMatches(host, c.domain())) {
                continue;
            }
            if (!path.startsWith(c.path())) {
                continue;
            }
            if (c.secure() && !"https".equalsIgnoreCase(uri.getScheme())) {
                continue;
            }
            joined.add(c.name() + "=" + c.value());
        }
        if (joined.isEmpty()) {
            return requestHeaders;
        }
        Map<String, List<String>> out = new HashMap<>(requestHeaders);
        out.put("Cookie", List.of(String.join("; ", joined)));
        return out;
    }

    @Override
    public synchronized void put(URI uri, Map<String, List<String>> responseHeaders) {
        boolean changed = false;
        for (Map.Entry<String, List<String>> e : responseHeaders.entrySet()) {
            // el probe mostró las keys de respuesta en minúscula
            if (!"set-cookie".equalsIgnoreCase(e.getKey())) {
                continue;
            }
            for (String raw : e.getValue()) {
                changed |= parseSetCookie(uri, raw);
            }
        }
        if (changed) {
            save();
        }
    }

    private boolean parseSetCookie(URI uri, String raw) {
        String[] parts = raw.split(";");
        String[] nv = parts[0].split("=", 2);
        if (nv.length < 2 || nv[0].isBlank()) {
            return false;
        }
        String name = nv[0].trim();
        String value = nv[1].trim();
        String domain = uri.getHost() == null ? "" : uri.getHost();
        String path = defaultPath(uri);
        long expiry = -1;
        boolean secure = false;
        for (int i = 1; i < parts.length; i++) {
            String attr = parts[i].trim();
            int eq = attr.indexOf('=');
            String key = (eq < 0 ? attr : attr.substring(0, eq)).toLowerCase(Locale.ROOT);
            String val = eq < 0 ? "" : attr.substring(eq + 1).trim();
            switch (key) {
                case "domain" -> {
                    if (!val.isEmpty()) {
                        domain = val.startsWith(".") ? val.substring(1) : val;
                    }
                }
                case "path" -> {
                    if (!val.isEmpty()) {
                        path = val;
                    }
                }
                case "max-age" -> {
                    try {
                        expiry = System.currentTimeMillis() + Long.parseLong(val) * 1000L;
                    } catch (NumberFormatException ignored) {
                        // max-age inválido: cookie de sesión
                    }
                }
                case "expires" -> expiry = parseExpires(val);
                case "secure" -> secure = true;
                default -> {
                    // httponly/samesite/etc. no cambian el matcheo de este store
                }
            }
        }
        final String cookieDomain = domain; // effectively final para el lambda
        final String cookiePath = path;
        boolean removed = cookies.removeIf(c -> c.domain().equalsIgnoreCase(cookieDomain)
            && c.path().equals(cookiePath) && c.name().equals(name));
        if (expiry > 0 && expiry <= System.currentTimeMillis()) {
            return removed; // Max-Age=0 o vencida: solo borrar
        }
        cookies.add(new Rec(domain, path, expiry, secure, name, value));
        return true;
    }

    private static boolean domainMatches(String host, String cookieDomain) {
        String d = cookieDomain.startsWith(".") ? cookieDomain.substring(1) : cookieDomain;
        return host.equalsIgnoreCase(d)
            || host.toLowerCase(Locale.ROOT).endsWith("." + d.toLowerCase(Locale.ROOT));
    }

    private static String defaultPath(URI uri) {
        String p = uri.getPath();
        if (p == null || p.isEmpty() || !p.startsWith("/")) {
            return "/";
        }
        int idx = p.lastIndexOf('/');
        return idx <= 0 ? "/" : p.substring(0, idx);
    }

    private static long parseExpires(String val) {
        try {
            return DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.ENGLISH)
                .parse(val, Instant::from).toEpochMilli();
        } catch (RuntimeException e) {
            return -1; // formato no estándar: cookie de sesión
        }
    }

    private void load() {
        try {
            if (!Files.exists(file)) {
                return;
            }
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                Rec r = Rec.parseLine(line);
                if (r != null) {
                    cookies.add(r);
                }
            }
        } catch (IOException e) {
            cookies.clear(); // archivo ilegible: arrancar limpio
        }
    }

    private synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            StringBuilder sb = new StringBuilder();
            for (Rec c : cookies) {
                sb.append(c.line()).append('\n');
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFail) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // persistir es best-effort: un fallo de disco no debe romper el login
        }
    }
}