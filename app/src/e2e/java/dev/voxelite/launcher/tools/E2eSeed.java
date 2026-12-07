package dev.voxelite.launcher.tools;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import dev.voxelite.launcher.core.auth.AuthOutcome;
import dev.voxelite.launcher.core.auth.Mojang;
import dev.voxelite.launcher.state.LauncherContext;

/**
 * Seed para la Verificación Fase 4 (E2E): cuenta Mojang offline `E2EPlayer` +
 * configClient con consoleMode "hidden", closeLauncher "close-launcher" y
 * download_multi 5. El run1 cambia consoleMode→window, download_multi→7 y la
 * instancia por UI; el run2 (segundo arranque) chequea que persistan.
 */
public final class E2eSeed {

    public static void main(String[] args) {
        LauncherContext ctx = new LauncherContext();
        try {
            ctx.seedConfigClient();
            AuthOutcome out = new Mojang().login("E2EPlayer", null);
            if (!(out instanceof AuthOutcome.Success)) {
                System.out.println("SEED FAIL: mojang offline");
                System.exit(1);
            }
            JsonObject account = LauncherContext.toJson(((AuthOutcome.Success) out).user());
            JsonObject created = ctx.db.createData("accounts", account);
            int id = created.get("ID").getAsInt();

            JsonObject cc = ctx.readConfigClient();
            cc.add("account_selected", new JsonPrimitive(id));
            cc.add("instance_selct", com.google.gson.JsonNull.INSTANCE);
            JsonObject lc = cc.getAsJsonObject("launcher_config");
            lc.addProperty("consoleMode", "hidden");
            lc.addProperty("closeLauncher", "close-launcher");
            lc.addProperty("download_multi", 5);
            ctx.updateConfigClient(cc);
            System.out.println("SEED OK account=" + id);
        } catch (Exception e) {
            System.out.println("SEED FAIL: " + e);
            e.printStackTrace();
            System.exit(1);
        }
    }
}
