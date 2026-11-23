package dev.voxelite.launcher.core.demo;

import java.io.InputStream;
import java.util.Base64;

import com.google.gson.JsonObject;

import dev.voxelite.launcher.core.auth.AZauth;
import dev.voxelite.launcher.core.auth.AuthOutcome;
import dev.voxelite.launcher.core.auth.AuthUser;
import dev.voxelite.launcher.core.auth.Mojang;
import dev.voxelite.launcher.core.config.LauncherConfig;
import dev.voxelite.launcher.core.config.RemoteConfig;
import dev.voxelite.launcher.core.db.LegacyMigration;
import dev.voxelite.launcher.core.db.VdbDatabase;
import dev.voxelite.launcher.core.log.Logger;
import dev.voxelite.launcher.core.news.NewsItem;
import dev.voxelite.launcher.core.skin.SkinHead;
import dev.voxelite.launcher.core.status.ExternalStatus;
import dev.voxelite.launcher.core.status.ServerStatus;
import dev.voxelite.launcher.core.status.StatusServer;

/**
 * Harness CLI de demo (T1.10): ejercita config → instances → news → status →
 * skin → db con datos reales. Gradle: `gradlew :core:demo`.
 *
 * Uso: `gradlew :core:demo -PdemoServer=mc.hypixel.net`
 */
public final class CoreDemo {

    private static final Logger LOG = new Logger("core-demo", "#0dd166");

    public static void main(String[] args) throws Exception {
        String demoServer = System.getProperty("demo.server", args.length > 0 ? args[0] : "mc.hypixel.net");

        System.out.println("=== VoxeliteLauncher core harness ===");

        RemoteConfig config = new RemoteConfig();
        LauncherConfig cfg = config.getConfig();
        System.out.println("config: online=" + (cfg.isMicrosoft() ? "Microsoft" : cfg.isAzauth() ? "AZauth" : "offline")
            + " maintenance=" + cfg.maintenance());
        if (cfg.maintenance()) {
            System.out.println("  mensaje: " + cfg.maintenanceMessage());
        }

        var instances = config.getInstanceList();
        System.out.println("instances: " + instances.size());
        for (var instance : instances) {
            System.out.println("  - " + instance.name()
                + (instance.loadder() != null
                    ? " [" + instance.loadder().loadderType() + " " + instance.loadder().loadderVersion()
                        + " / mc " + instance.loadder().minecraftVersion() + "]"
                    : "")
                + " url=" + instance.url());
        }

        var news = config.getNews();
        System.out.println("news: " + news.size() + " items");
        for (NewsItem item : news) {
            System.out.println("  · " + item.title() + " — " + item.author() + " (" + item.publishDate() + ")");
        }

        System.out.println("status SLP: " + demoServer + ":25565");
        try {
            ServerStatus local = new StatusServer(demoServer).getStatus();
            System.out.println("  online=" + local.online() + " ping=" + local.ping() + "ms players="
                + local.players() + "/" + local.playersMax() + " version=" + local.version());
        } catch (Exception e) {
            System.out.println("  SLP falló: " + e.getMessage());
        }
        ServerStatus external = ExternalStatus.fetch(demoServer, 25565);
        System.out.println("  externo: online=" + external.online() + " ping=" + external.ping() + "ms players="
            + external.players() + " icon=" + (external.icon() != null ? "(png)" : "null"));

        InputStream steve = CoreDemo.class.getResourceAsStream("/fixtures/steve.png");
        if (steve == null) {
            steve = CoreDemo.class.getResourceAsStream("/images/default/steve.png");
        }
        if (steve != null) {
            String head = SkinHead.createHeadTexture(Base64.getEncoder().encodeToString(steve.readAllBytes()));
            System.out.println("skin head: " + head.substring(0, Math.min(64, head.length())) + "... ("
                + head.length() + " chars)");
        }

        // Mojang offline (T2.5): sin password → uuid de 32 hex aleatorios, 0 requests de red
        Mojang mojang = new Mojang();
        AuthUser off = ((AuthOutcome.Success) mojang.login("DemoSteve", null)).user();
        System.out.println("mojang offline: uuid=" + off.uuid() + " (32 hex, aleatorio)"
            + " access_token=" + off.accessToken() + " client_token=" + off.clientToken()
            + " meta.online=" + off.meta().online() + " meta.type=" + off.meta().type());

        // AZauth (T2.3): URLs resueltas como new URL() de Node; skin sin servidor → solo url
        AZauth az = new AZauth("https://azauth.example/base/");
        System.out.println("azauth: authUrl=" + az.authUrl() + " skinAPI=" + az.skinAPI());
        System.out.println("  skin fallback (red/404): " + az.skin("0f1e2d3c4b5a6978"));

        // DB round-trip en la carpeta de datos real del launcher (solo lectura de configClient)
        VdbDatabase db = VdbDatabase.forUserData();
        java.nio.file.Path userData = dev.voxelite.launcher.core.db.VdbDatabase.defaultUserData();
        System.out.println("userData: " + userData);
        if (LegacyMigration.migrateLegacyDatabase(userData)) {
            System.out.println("  migración legacy: database.sqlite detectada → database/ creada");
        }
        var configClient = db.readData("configClient", 1);
        if (configClient.isPresent()) {
            JsonObject cc = configClient.get();
            System.out.println("configClient leido del .vdb del launcher Electron: " + cc);
        }

        System.out.println("=== harness OK ===");
    }

    private CoreDemo() {
    }
}
