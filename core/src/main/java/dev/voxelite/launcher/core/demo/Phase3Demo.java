package dev.voxelite.launcher.core.demo;

import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.voxelite.launcher.core.auth.AuthOutcome;
import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.auth.Microsoft;
import dev.voxelite.launcher.core.auth.Mojang;
import dev.voxelite.launcher.core.config.RemoteConfig;
import dev.voxelite.launcher.core.launch.Launch;
import dev.voxelite.launcher.core.launch.LaunchListener;
import dev.voxelite.launcher.core.launch.LaunchOptions;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * Harness de verificación manual de Fase 3 (lista de PLAN.md): lanzamientos
 * reales vanilla / Fabric / Forge / offline / auto-instalación de Java sobre
 * servidores reales, eventos en formato del original, resumen de contadores y
 * comparación de árbol vs `data/.voxelitelauncher` del original.
 *
 * Uso: `gradlew :core:verify3 -PdemoScenario=vanilla [-PdemoInstance=<nombre>]
 * [-PdemoPath=dir] [-PdemoVersion=1.20.5] [-PdemoName=usuario]
 * [-PdemoCleanRuntime=true]`
 */
public final class Phase3Demo {

    private static int downloadStarts;
    private static int downloadEnds;
    private static int extractEvents;
    private static int checkEvents;
    private static int patchEvents;
    private static int dataLines;
    private static long progressMax;
    private static double lastPct = -1;

    public static void main(String[] args) throws Exception {
        String scenario = sys("demo.scenario", args.length > 0 ? args[0] : "vanilla");
        String path = sys("demo.path", "C:/Cosas/Dev/islauncher/verify/" + scenario);

        System.out.println("=== Verificación Fase 3: " + scenario + " ===");
        System.out.println("path: " + path);

        if (scenario.equals("tree")) {
            compareTree(path);
            return;
        }

        Files.createDirectories(Path.of(path));
        if (scenario.equals("java") && "true".equals(sys("demo.cleanRuntime", null))) {
            deleteTree(Path.of(path + "/runtime"));
            System.out.println("runtime/ borrado (auto-instalación)");
        }

        AuthUser user = login(scenario);

        RemoteConfig config = new RemoteConfig();
        var instance = pickInstance(config.getInstanceList(), scenario);

        LaunchOptions o = new LaunchOptions();
        o.path = path;
        o.authenticator = user;
        o.version = sys("demo.version", "1.20.5");
        if (instance != null) {
            o.url = instance.url();
            o.instance = instance.name();
            o.verify = Boolean.TRUE.equals(instance.verify());
            if (instance.ignored() != null) {
                o.ignored = new ArrayList<>(instance.ignored());
            }
            var ldr = instance.loadder();
            if (ldr != null && ldr.loadderType() != null) {
                o.version = ldr.minecraftVersion();
                String type = ldr.loadderType().toLowerCase();
                String build = ldr.loadderVersion() == null ? "latest" : ldr.loadderVersion();
                o.loader = new LaunchOptions.LoaderConfig("./loader/" + type, type, build, true);
            }
        }
        System.out.println("instance: "
            + (instance == null ? "<ninguna, vanilla " + o.version + ">" : instance.name())
            + " loader=" + o.loader.type() + " " + o.loader.build() + " enable=" + o.loader.enable()
            + " version=" + o.version);

        int[] close = { Integer.MIN_VALUE };
        LaunchListener listener = new LaunchListener() {
            @Override
            public void download(String status, DownloadFile file) {
                String rel = file.path().replace(path + "/", "");
                if ("start".equals(status)) {
                    downloadStarts++;
                    System.out.println("[download start] " + rel);
                } else {
                    downloadEnds++;
                    System.out.println("[download end] " + rel);
                }
            }

            @Override
            public void extract(String element) {
                extractEvents++;
                System.out.println("[extract] " + element);
            }

            @Override
            public void progress(long p, long size, String element) {
                progressMax = Math.max(progressMax, p);
                double pct = size > 0 ? p * 100.0 / size : 100;
                if (pct - lastPct >= 1) {
                    lastPct = pct;
                    System.out.printf("[progress] %d/%d %s (%.1f%%)%n", p, size,
                        element == null ? "-" : element, pct);
                }
            }

            @Override
            public void check(long p, long size, String element) {
                checkEvents++;
                System.out.printf("[check] %d/%d %s%n", p, size, element);
            }

            @Override
            public void estimated(double seconds) {
                System.out.printf("[estimated] %.1f s%n", seconds);
            }

            @Override
            public void speed(double bps) {
                System.out.printf("[speed] %.0f B/s%n", bps);
            }

            @Override
            public void patch(String data) {
                patchEvents++;
                System.out.println("[patch] " + data);
            }

            @Override
            public void data(String line) {
                dataLines++;
                System.out.println("[data] " + line);
            }

            @Override
            public void close(int exitCode) {
                close[0] = exitCode;
                System.out.println("[close] " + exitCode);
            }

            @Override
            public void error(String message) {
                System.out.println("[error] " + message);
            }
        };

        new Launch(listener).launch(o);

        System.out.println();
        System.out.println("=== RESUMEN " + scenario + " ===");
        System.out.println("descargas: start=" + downloadStarts + " end=" + downloadEnds
            + " | extract=" + extractEvents + " | check=" + checkEvents
            + " | progressMax=" + progressMax + " | patch=" + patchEvents
            + " | data=" + dataLines + " | close=" + close[0]);
        System.out.println("Árbol: gradlew :core:verify3 -Pscenario=tree -Ppath=" + path);
        System.out.println("Incremental: correr el mismo escenario de nuevo, start debe ser 0.");
    }

    private static AuthUser login(String scenario) throws Exception {
        if (scenario.equals("offline")) {
            String name = sys("demo.name", "DemoSteve");
            var out = new Mojang().login(name, null);
            if (out instanceof AuthOutcome.Success s) {
                System.out.println("offline: " + s.user().name() + " uuid=" + s.user().uuid());
                return s.user();
            }
            System.out.println("Mojang offline falló: " + ((AuthOutcome.Failure) out).error());
            System.exit(1);
            return null;
        }
        // MSA no expone device flow a terceros con el client_id oficial (verificado
        // en vivo: token.srf exige grant_type, authorize.srf responde HTML/vacío) →
        // se usa el flow del original: navegador + código de la URL de redirección.
        Microsoft ms = new Microsoft(Microsoft.DEFAULT_CLIENT_ID, Microsoft.DEFAULT_REDIRECT_URI);
        System.out.println("URL de login: " + ms.authorizationUrl());
        try {
            Desktop.getDesktop().browse(URI.create(ms.authorizationUrl()));
            System.out.println("Navegador abierto.");
        } catch (Exception e) {
            System.out.println("No se pudo abrir el navegador, abrir manualmente.");
        }
        System.out.println("Completá el login y pegá acá el código de la URL de redirección"
            + " (login.live.com/oauth20_desktop.srf?code=...):");
        System.out.flush();
        String code = null;
        java.util.Scanner sc = new java.util.Scanner(System.in);
        while (sc.hasNextLine()) {
            String line = sc.nextLine().trim();
            if (!line.isEmpty()) {
                code = line;
                break;
            }
        }
        if (code == null) {
            System.out.println("No se pudo leer de stdin (EOF). Correr en una consola"
                + " interactiva y pegar la URL de redirección.");
            System.exit(2);
            return null;
        }
        int idx = code.indexOf("code=");
        if (idx >= 0) {
            code = code.substring(idx + 5);
        }
        int amp = code.indexOf('&');
        if (amp >= 0) {
            code = code.substring(0, amp);
        }
        var out = ms.exchangeCodeForToken(code);
        if (out instanceof AuthOutcome.Success s) {
            System.out.println("Login ok: " + s.user().name() + " uuid=" + s.user().uuid());
            return s.user();
        }
        System.out.println("Login Microsoft falló: " + ((AuthOutcome.Failure) out).error());
        System.exit(1);
        return null;
    }

    private static RemoteConfig.InstanceEntry pickInstance(
        List<RemoteConfig.InstanceEntry> instances, String scenario) {
        String wanted = sys("demo.instance", null);
        if (wanted != null) {
            for (var i : instances) {
                if (i.name().equals(wanted)) {
                    return i;
                }
            }
            System.out.println("Instancia " + wanted + " no encontrada, disponibles: "
                + names(instances));
            System.exit(1);
        }
        String type = scenario.equals("fabric") ? "fabric"
            : scenario.equals("forge") ? "forge" : null;
        for (var i : instances) {
            if (type == null && i.loadder() == null) {
                return i;
            }
            if (type != null && i.loadder() != null && type.equals(i.loadder().loadderType())) {
                return i;
            }
        }
        if (type == null) {
            System.out.println("Sin instancia vanilla; disponibles: " + names(instances));
            return null; // vanilla directo con demo.version
        }
        System.out.println("Sin instancia " + type + "; disponibles: " + names(instances));
        System.exit(1);
        return null;
    }

    private static String names(List<RemoteConfig.InstanceEntry> instances) {
        StringBuilder sb = new StringBuilder();
        for (var i : instances) {
            sb.append(i.name())
                .append(i.loadder() != null
                    ? "[" + i.loadder().loadderType() + " " + i.loadder().loadderVersion() + "]"
                    : "[vanilla]")
                .append(" ");
        }
        return sb.toString().trim();
    }

    private static void compareTree(String path) throws Exception {
        Path root = Path.of(path);
        Path original = Path.of("C:/Cosas/Dev/VoxeliteLauncher/data/.voxelitelauncher");
        List<String> ours = dirs(root);
        List<String> theirs = dirs(original);
        System.out.println("GENERADO (" + root + "): " + ours);
        System.out.println("ORIGINAL (" + original + "): " + theirs);
        List<String> missing = new ArrayList<>(theirs);
        missing.removeAll(ours);
        List<String> extra = new ArrayList<>(ours);
        extra.removeAll(theirs);
        System.out.println("FALTAN: " + missing + " | EXTRA: " + extra);
        sub("versions", root.resolve("versions"));
        sub("loader", root.resolve("loader"));
        sub("runtime", root.resolve("runtime"));
        Path runtime = root.resolve("runtime");
        if (Files.isDirectory(runtime)) {
            try (var s = Files.list(runtime)) {
                s.filter(Files::isDirectory).forEach(p -> System.out.println(
                    "runtime/" + p.getFileName() + " bin java.exe="
                        + Files.exists(p.resolve("bin/java.exe"))));
            }
        }
        System.out.println("assets/objects: " + countFiles(root.resolve("assets/objects"))
            + " archivos");
        System.out.println("assets/indexes: " + namesOf(root.resolve("assets/indexes")));
        System.out.println("libraries: " + countFiles(root.resolve("libraries")) + " archivos");
        System.out.println("instances: " + namesOf(root.resolve("instances")));
    }

    private static void sub(String label, Path dir) throws Exception {
        if (!Files.isDirectory(dir)) {
            System.out.println(label + ": ausente");
            return;
        }
        System.out.println(label + ": " + namesOf(dir));
    }

    private static List<String> dirs(Path dir) throws Exception {
        List<String> out = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (var s = Files.list(dir)) {
                s.filter(Files::isDirectory).forEach(p -> out.add(p.getFileName().toString()));
            }
        }
        Collections.sort(out);
        return out;
    }

    private static List<String> namesOf(Path dir) throws Exception {
        List<String> out = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (var s = Files.list(dir)) {
                s.forEach(p -> out.add(p.getFileName().toString()));
            }
        }
        Collections.sort(out);
        return out;
    }

    private static long countFiles(Path dir) throws Exception {
        if (!Files.isDirectory(dir)) {
            return -1;
        }
        try (var walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    private static void deleteTree(Path dir) throws Exception {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Collections.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static String sys(String key, String fallback) {
        String v = System.getProperty(key);
        return v != null && !v.isEmpty() ? v : fallback;
    }

    private Phase3Demo() {
    }
}
