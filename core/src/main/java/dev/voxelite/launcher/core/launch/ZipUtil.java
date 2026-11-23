package dev.voxelite.launcher.core.launch;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * `getFileFromArchive(..., true)` de `utils/Index.js` (unzipper): extrae un zip
 * a una carpeta, saltando `META-INF` y creando directorios. Los archivos
 * descargados son datos no confiables → se rechaza entradas que escapen del
 * destino (`../`).
 */
public final class ZipUtil {

    /** Extrae `zipPath` en `destFolder`; `META-INF/` se omite como en el original. */
    public static void extractArchive(String zipPath, String destFolder) throws IOException {
        Path destRoot = Path.of(destFolder).normalize();
        try (ZipInputStream zin = new ZipInputStream(new FileInputStream(zipPath))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.startsWith("META-INF")) {
                    zin.closeEntry();
                    continue;
                }
                Path target = destRoot.resolve(name).normalize();
                if (!target.startsWith(destRoot)) {
                    // zip-slip → se ignora la entrada
                    zin.closeEntry();
                    continue;
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zin, target);
                }
                zin.closeEntry();
            }
        }
    }

    private ZipUtil() {
    }
}
