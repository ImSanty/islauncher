package dev.voxelite.launcher.core.launch;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * `utils/unzipper.js` → `getFileFromArchive(jar, file, prefix)`: lectura de una
 * entrada exacta del zip, y listado de entradas (no directorio) que contienen
 * el prefijo.
 */
public final class ArchiveUtil {

    /** `getFileFromArchive(path, file)`: bytes de la entrada exacta, o null. */
    public static byte[] getEntry(String zipPath, String entryName) {
        try (ZipFile zip = new ZipFile(zipPath)) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                return null;
            }
            try (var in = zip.getInputStream(entry); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                in.transferTo(out);
                return out.toByteArray();
            }
        } catch (IOException e) {
            return null;
        }
    }

    /** `getFileFromArchive(path, null, prefix)`: entradas que contienen `prefix`. */
    public static List<String> listByPrefix(String zipPath, String prefix) {
        List<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(zipPath)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (!e.isDirectory() && e.getName().contains(prefix)) {
                    names.add(e.getName());
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        return names;
    }

    private ArchiveUtil() {
    }
}
