package dev.voxelite.launcher.core.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Migración legacy (T1.4): detecta `database.sqlite` en userData y crea la
 * carpeta `database/` — comportamiento exacto de `migrateLegacyDatabase()` del
 * launcher original (la migración de datos se hace al abrir, no aquí).
 */
public final class LegacyMigration {

    private LegacyMigration() {
    }

    /** @return true si existe el legacy sqlite (se aseguró la carpeta nueva). */
    public static boolean migrateLegacyDatabase(Path userData) throws IOException {
        Path legacyDb = userData.resolve("database.sqlite");
        Path newDbDir = userData.resolve("database");
        if (Files.exists(legacyDb)) {
            if (!Files.exists(newDbDir)) {
                Files.createDirectories(newDbDir);
            }
            return true;
        }
        return false;
    }
}
