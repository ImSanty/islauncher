package dev.voxelite.launcher.core.instance;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Export de instancias locales (PLAN-INSTANCES Fase 5): zip simple (backup) y
 * `.mrpack` (index formatVersion 1 + contenido bajo `overrides/`). Se excluyen
 * logs/crash-reports/.cache/.fabric/.quilt/thumbs (paridad con Prism); los
 * saves se incluyen.
 *
 * La resolucion de archivos contra Modrinth (para dejar `files[]` con
 * downloads) queda diferida: sin resolver hashes, todo el contenido va a
 * `overrides/` — el .mrpack sigue siendo valido (files vacio).
 */
public final class ModpackExport {

    /** Carpetas/archivos que no se exportan. */
    public static final List<String> EXCLUDED =
        List.of("logs", "crash-reports", ".cache", ".fabric", ".quilt", "thumbs");

    private ModpackExport() {
    }

    /** Zip simple de la instancia (incluye instance.json). */
    public static Path exportZip(InstanceStore store, String name, Path dest) throws InstanceException {
        Path dir = instanceDir(store, name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(dest))) {
            for (Path file : files(dir)) {
                String relative = dir.relativize(file).toString().replace('\\', '/');
                out.putNextEntry(new ZipEntry(relative));
                out.write(Files.readAllBytes(file));
                out.closeEntry();
            }
        } catch (Exception e) {
            throw new InstanceException("No se pudo exportar el zip: " + e.getMessage(), e);
        }
        return dest;
    }

    /**
     * `.mrpack`: `modrinth.index.json` en la raiz + el resto bajo `overrides/`
     * (instance.json no se incluye: es metadata interna del launcher).
     */
    public static Path exportMrpack(InstanceStore store, String name, Path dest) throws InstanceException {
        Path dir = instanceDir(store, name);
        LocalInstance local = store.find(name).orElseThrow(() -> new InstanceException("Instancia no encontrada"));

        JsonObject dependencies = new JsonObject();
        dependencies.addProperty("minecraft", local.minecraftVersion());
        if (local.hasLoader()) {
            dependencies.addProperty(loaderKey(local.loader().normalizedType()), local.loader().build());
        }
        JsonObject index = new JsonObject();
        index.addProperty("formatVersion", 1);
        index.addProperty("game", "minecraft");
        index.addProperty("name", local.name());
        index.addProperty("version", "1.0.0");
        index.addProperty("summary", local.notes() == null ? "" : local.notes());
        index.add("dependencies", dependencies);
        index.add("files", new JsonArray());

        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(dest))) {
            out.putNextEntry(new ZipEntry("modrinth.index.json"));
            out.write(index.toString().getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            for (Path file : files(dir)) {
                String relative = dir.relativize(file).toString().replace('\\', '/');
                if (InstanceStore.FILE.equals(relative)) {
                    continue;
                }
                out.putNextEntry(new ZipEntry("overrides/" + relative));
                out.write(Files.readAllBytes(file));
                out.closeEntry();
            }
        } catch (Exception e) {
            throw new InstanceException("No se pudo exportar el .mrpack: " + e.getMessage(), e);
        }
        return dest;
    }

    private static Path instanceDir(InstanceStore store, String name) throws InstanceException {
        LocalInstance local = store.find(name).orElseThrow(() -> new InstanceException("Instancia no encontrada"));
        return store.pathOf(local.name());
    }

    private static List<Path> files(Path dir) throws Exception {
        try (var stream = Files.walk(dir)) {
            return stream.filter(Files::isRegularFile)
                .filter(file -> {
                    String relative = dir.relativize(file).toString().replace('\\', '/');
                    return !EXCLUDED.contains(relative.split("/")[0]);
                })
                .toList();
        }
    }

    /** Clave de dependency del mrpack para un tipo de loader. */
    private static String loaderKey(String type) {
        return switch (type) {
            case "fabric" -> "fabric-loader";
            case "quilt" -> "quilt-loader";
            default -> type;
        };
    }

}