package dev.voxelite.launcher.tools;

import dev.voxelite.launcher.state.LauncherContext;

/** Ver estado del .vdb tras un run E2E: configClient crudo + cuentas. */
public final class E2eDump {

    public static void main(String[] args) throws Exception {
        LauncherContext ctx = new LauncherContext();
        System.out.println("CONFIG " + ctx.readConfigClient());
        System.out.println("ACCOUNTS " + ctx.db.readAllData("accounts").size());
        System.out.println("E2E-DUMP-OK");
    }
}
