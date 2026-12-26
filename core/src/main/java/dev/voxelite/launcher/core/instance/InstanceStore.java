package dev.voxelite.launcher.core.instance;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import dev.voxelite.launcher.core.config.RemoteConfig;
import dev.voxelite.launcher.core.config.RemoteConfig.InstanceEntry;
import dev.voxelite.launcher.core.launch.MinecraftModels.DownloadFile;

/**
 * Store de instancias locales (PLAN-INSTANCES Fase 1): escanea
 * `<gamePath>/instances/`, lee/escribe `instance.json`, crea/duplica/renombra/
 * borra con staging, proyecta la lista unificada (servidor + local) a la forma
 * que consume la UI y escanea los assets locales para el launch.
 *
 * Reglas de seguridad:
 * - una instancia local NUNCA usa un nombre de instancia del servidor (colision
 *   exacta bloqueada; las del servidor quedan inmutables);
 * - `verify` y `whitelistActive` son false en la proyeccion: `Bundle.checkFiles`
 *   borraria los mods de una instancia local si verify fuera true.
 */
public final class InstanceStore {

    public static final String FILE = "instance.json";

    /** Carpetas de datos creadas al crear y escaneadas como assets locales. */
    public static final List<String> DATA_DIRS =
        List.of("mods", "resourcepacks", "shaderpacks", "config", "saves");

    private static final int MAX_NAME = 64;

    private static final Set<String> RESERVED = reservedNames();

    private final Path dir;
    private final Consumer<String> warn;

    public InstanceStore(Path instancesDir) {
        this(instancesDir, message -> {
        });
    }

    public InstanceStore(Path instancesDir, Consumer<String> warn) {
        this.dir = instancesDir;
        this.warn = warn;
    }

    /** Spec de creacion (Fase 3.3 lo llena desde el dialog). */
    public record CreateSpec(
        String name,
        String icon,
        String notes,
        String minecraftVersion,
        String loaderType,
        String loaderBuild,
        String javaPath,
        String javaVersion,
        String javaArgs,
        String javaEnv,
        Double memoryMin,
        Double memoryMax) {

        public CreateSpec {
            loaderType = loaderType == null || loaderType.isBlank() || "none".equalsIgnoreCase(loaderType.trim())
                ? null : loaderType.trim().toLowerCase(Locale.ROOT);
            loaderBuild = loaderType == null ? null
                : (loaderBuild == null || loaderBuild.isBlank() ? "latest" : loaderBuild.trim());
        }
    }

    public Path dir() {
        return dir;
    }

    /**
     * Carpeta real de la instancia `name`. El dedupe de carpetas puede separar
     * folder del slug del nombre (name "Test" con folder "Test (2)"), asi que
     * se resuelve escaneando los instance.json; fallback = slug (nombre nuevo
     * todavia sin carpeta).
     */
    public Path pathOf(String name) {
        if (name != null && !name.isBlank() && Files.isDirectory(dir)) {
            String slug = sanitize(name);
            Path fallback = null;
            List<Path> entries;
            try (var stream = Files.list(dir)) {
                entries = stream.filter(Files::isDirectory).toList();
            } catch (Exception e) {
                entries = List.of();
            }
            for (Path entry : entries) {
                String folder = entry.getFileName().toString();
                if (folder.endsWith(".tmp")) {
                    continue;
                }
                if (!Files.isRegularFile(entry.resolve(FILE))) {
                    continue;
                }
                try {
                    if (name.equalsIgnoreCase(LocalInstance.read(entry.resolve(FILE)).name())) {
                        return entry;
                    }
                } catch (Exception ignore) {
                }
                if (fallback == null && slug.equalsIgnoreCase(folder)) {
                    fallback = entry;
                }
            }
            if (fallback != null) {
                return fallback;
            }
        }
        return dir.resolve(sanitize(name));
    }

    // ---------------------------------------------------------------- scan

    /** Instancias locales validas (orden por carpeta); las corruptas se saltean con warn. */
    public List<LocalInstance> list() {
        List<LocalInstance> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        List<Path> entries;
        try (var stream = Files.list(dir)) {
            entries = stream
                .sorted((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()))
                .toList();
        } catch (Exception e) {
            warn.accept("No se pudo listar instances/: " + e.getMessage());
            return out;
        }
        for (Path entry : entries) {
            String folder = entry.getFileName().toString();
            if (!Files.isDirectory(entry) || folder.endsWith(".tmp")) {
                continue;
            }
            Path json = entry.resolve(FILE);
            if (!Files.isRegularFile(json)) {
                continue; // carpeta ajena (runtime, loader, etc.) o instancia sin metadata
            }
            try {
                out.add(LocalInstance.read(json));
            } catch (Exception e) {
                warn.accept("instance.json invalido en '" + folder + "': " + e.getMessage());
            }
        }
        return out;
    }

    /** Busca por display name o por carpeta (case-insensitive). */
    public Optional<LocalInstance> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String wanted = name.trim();
        String slug = sanitize(wanted);
        for (LocalInstance local : list()) {
            if (local.name() != null && local.name().equalsIgnoreCase(wanted)) {
                return Optional.of(local);
            }
            if (slug.equalsIgnoreCase(folderOf(local))) {
                return Optional.of(local);
            }
        }
        return Optional.empty();
    }

    /** Carpetas existentes bajo instances/ (lowercase), para dedupe. */
    private Set<String> folders() {
        Set<String> out = new HashSet<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (var stream = Files.list(dir)) {
            stream.forEach(p -> out.add(p.getFileName().toString().toLowerCase(Locale.ROOT)));
        } catch (Exception e) {
            warn.accept("No se pudo listar instances/: " + e.getMessage());
        }
        return out;
    }

    private static String folderOf(LocalInstance local) {
        return sanitize(local.name());
    }

    // ---------------------------------------------------------------- crear

    /**
     * Crea la instancia: reserva nombre unico (dedupe "(n)"), staging en
     * `<folder>.tmp` → move final. No descarga nada: el primer launch baja
     * vanilla + loader + assets (Fase 2).
     */
    public LocalInstance create(CreateSpec spec, Collection<String> serverNames) throws InstanceException {
        if (spec == null) {
            throw new InstanceException("Falta la spec de la instancia");
        }
        String desired = spec.name() == null ? "" : spec.name().trim();
        if (desired.isEmpty()) {
            throw new InstanceException("El nombre de la instancia no puede estar vacio");
        }
        if (desired.length() > MAX_NAME) {
            throw new InstanceException("El nombre no puede superar " + MAX_NAME + " caracteres");
        }
        if (spec.minecraftVersion() == null || spec.minecraftVersion().isBlank()) {
            throw new InstanceException("Falta la version de Minecraft");
        }
        for (String server : serverNames) {
            if (server != null && server.equalsIgnoreCase(desired)) {
                throw new InstanceException("Ya existe una instancia del servidor con ese nombre");
            }
        }

        Set<String> takenNames = new HashSet<>();
        for (LocalInstance local : list()) {
            takenNames.add(lower(local.name()));
        }
        String name = uniqueName(desired, takenNames);
        String folder = uniqueFolder(name, folders());
        Path target = dir.resolve(folder);
        if (Files.exists(target)) {
            throw new InstanceException("La carpeta '" + folder + "' ya existe");
        }

        Path staging = dir.resolve(folder + ".tmp");
        deleteRecursively(staging);
        try {
            Files.createDirectories(staging);
            for (String data : DATA_DIRS) {
                Files.createDirectories(staging.resolve(data));
            }
        } catch (Exception e) {
            deleteRecursively(staging);
            throw new InstanceException("No se pudo crear la estructura de la instancia: " + e.getMessage(), e);
        }

        LocalInstance local = new LocalInstance(
            name,
            blankToNull(spec.icon()),
            blankToNull(spec.notes),
            LocalInstance.SOURCE,
            spec.minecraftVersion().trim(),
            new LocalInstance.Loader(spec.loaderType(), spec.loaderBuild()),
            new LocalInstance.Java(blankToNull(spec.javaPath()), blankToNull(spec.javaVersion()),
                blankToNull(spec.javaArgs()), blankToNull(spec.javaEnv())),
            new LocalInstance.Memory(spec.memoryMin(), spec.memoryMax()),
            System.currentTimeMillis(),
            null);
        local.write(staging.resolve(FILE));

        try {
            Files.move(staging, target);
        } catch (Exception e) {
            deleteRecursively(staging);
            throw new InstanceException("No se pudo crear la instancia: " + e.getMessage(), e);
        }
        return local;
    }

    /**
     * Edita una instancia local: reescribe `instance.json` con los datos del
     * spec (nombre, icono, version, loader, java, memory) conservando
     * created/lastLaunch; si el nombre cambia, renombra display + carpeta
     * (mismo camino que {@link #rename}). Version/loader cambian lo que se
     * baja en el proximo launch (local verify=false).
     */
    public LocalInstance update(CreateSpec spec, String existingName, Collection<String> serverNames)
        throws InstanceException {
        if (spec == null) {
            throw new InstanceException("Falta la spec de la instancia");
        }
        LocalInstance current = find(existingName)
            .orElseThrow(() -> new InstanceException("Instancia no encontrada: " + existingName));
        String desired = spec.name() == null || spec.name().isBlank() ? current.name() : spec.name().trim();
        if (desired.length() > MAX_NAME) {
            throw new InstanceException("El nombre no puede superar " + MAX_NAME + " caracteres");
        }
        for (String server : serverNames) {
            if (server != null && !server.equalsIgnoreCase(current.name())
                && server.equalsIgnoreCase(desired)) {
                throw new InstanceException("Ya existe una instancia del servidor con ese nombre");
            }
        }
        Set<String> takenNames = new HashSet<>();
        for (LocalInstance local : list()) {
            if (!local.name().equalsIgnoreCase(current.name())) {
                takenNames.add(lower(local.name()));
            }
        }
        String finalName = uniqueName(desired, takenNames);
        if (spec.minecraftVersion() == null || spec.minecraftVersion().isBlank()) {
            throw new InstanceException("Falta la version de Minecraft");
        }

        LocalInstance updated = new LocalInstance(
            finalName,
            blankToNull(spec.icon()),
            blankToNull(spec.notes),
            LocalInstance.SOURCE,
            spec.minecraftVersion().trim(),
            new LocalInstance.Loader(spec.loaderType(), spec.loaderBuild()),
            new LocalInstance.Java(blankToNull(spec.javaPath()), blankToNull(spec.javaVersion()),
                blankToNull(spec.javaArgs()), blankToNull(spec.javaEnv())),
            new LocalInstance.Memory(spec.memoryMin(), spec.memoryMax()),
            current.created(),
            current.lastLaunch());
        /* el nombre igual no mueve carpeta (aunque el folder difiera del slug);
           al renombrar, el folder nuevo se dedupea sin contar el actual. */
        Path from = pathOf(current.name());
        Path to = from;
        if (!finalName.equalsIgnoreCase(current.name())) {
            Set<String> takenFolders = folders();
            takenFolders.remove(from.getFileName().toString().toLowerCase(Locale.ROOT));
            to = dir.resolve(uniqueFolder(finalName, takenFolders));
        }
        updated.write(from.resolve(FILE));
        if (!from.equals(to)) {
            if (Files.exists(to)) {
                throw new InstanceException("La carpeta '" + to.getFileName() + "' ya existe");
            }
            try {
                Files.move(from, to);
            } catch (Exception e) {
                throw new InstanceException("No se pudo renombrar la carpeta: " + e.getMessage(), e);
            }
        }
        return updated;
    }

    /** Duplica una instancia local (carpetas de datos + metadata, sin instance.json ajeno). */
    public LocalInstance duplicate(String name) throws InstanceException {
        LocalInstance source = find(name).orElseThrow(() -> new InstanceException("Instancia no encontrada: " + name));
        CreateSpec spec = new CreateSpec(
            source.name() + " (copia)",
            source.icon(),
            source.notes(),
            source.minecraftVersion(),
            source.loader() != null ? source.loader().type() : null,
            source.loader() != null ? source.loader().build() : null,
            source.java() != null ? source.java().path() : null,
            source.java() != null ? source.java().version() : null,
            source.java() != null ? source.java().args() : null,
            source.java() != null ? source.java().env() : null,
            source.memory() != null ? source.memory().min() : null,
            source.memory() != null ? source.memory().max() : null);
        LocalInstance copy = create(spec, List.of());
        Path from = pathOf(source.name());
        Path to = pathOf(copy.name());
        for (String data : DATA_DIRS) {
            Path src = from.resolve(data);
            if (Files.isDirectory(src)) {
                copyTree(src, to.resolve(data));
            }
        }
        return copy;
    }

    /** Renombra display + carpeta (mantiene los datos dentro). */
    public LocalInstance rename(String name, String newName) throws InstanceException {
        LocalInstance current = find(name).orElseThrow(() -> new InstanceException("Instancia no encontrada: " + name));
        String desired = newName == null ? "" : newName.trim();
        if (desired.isEmpty()) {
            throw new InstanceException("El nombre no puede estar vacio");
        }
        if (desired.length() > MAX_NAME) {
            throw new InstanceException("El nombre no puede superar " + MAX_NAME + " caracteres");
        }
        Set<String> takenNames = new HashSet<>();
        for (LocalInstance local : list()) {
            if (!local.name().equalsIgnoreCase(current.name())) {
                takenNames.add(lower(local.name()));
            }
        }
        String finalName = uniqueName(desired, takenNames);
        Path from = pathOf(current.name());
        Set<String> takenFolders = folders();
        takenFolders.remove(from.getFileName().toString().toLowerCase(Locale.ROOT));
        String folder = uniqueFolder(finalName, takenFolders);

        Path to = dir.resolve(folder);
        if (to.equals(from)) {
            // solo cambia el display name: reescribe instance.json in place
            LocalInstance updated = new LocalInstance(finalName, current.icon(), current.notes(),
                LocalInstance.SOURCE, current.minecraftVersion(), current.loader(), current.java(),
                current.memory(), current.created(), current.lastLaunch());
            updated.write(from.resolve(FILE));
            return updated;
        }
        if (Files.exists(to)) {
            throw new InstanceException("La carpeta '" + folder + "' ya existe");
        }
        LocalInstance updated = new LocalInstance(finalName, current.icon(), current.notes(),
            LocalInstance.SOURCE, current.minecraftVersion(), current.loader(), current.java(),
            current.memory(), current.created(), current.lastLaunch());
        updated.write(from.resolve(FILE));
        try {
            Files.move(from, to);
        } catch (Exception e) {
            throw new InstanceException("No se pudo renombrar la instancia: " + e.getMessage(), e);
        }
        return updated;
    }

    /** Borra la carpeta completa de la instancia local. */
    public void delete(String name) throws InstanceException {
        LocalInstance local = find(name).orElseThrow(() -> new InstanceException("Instancia no encontrada: " + name));
        Path folder = pathOf(local.name());
        try {
            deleteRecursively(folder);
        } catch (Exception e) {
            throw new InstanceException("No se pudo eliminar la instancia: " + e.getMessage(), e);
        }
    }

    /** Marca el launch actual (lastLaunch) reescribiendo instance.json. */
    public void touchLaunch(String name) {
        try {
            Optional<LocalInstance> found = find(name);
            if (found.isEmpty()) {
                return;
            }
            found.get().withLastLaunch(System.currentTimeMillis()).write(pathOf(found.get().name()).resolve(FILE));
        } catch (Exception e) {
            warn.accept("No se pudo actualizar lastLaunch: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- launch

    /**
     * Assets locales de la instancia (Fase 2.2): archivos bajo DATA_DIRS como
     * DownloadFile con hash null → `Bundle.checkBundle` los saltea (existen, no
     * hay hash que verificar ni url que descargar). Las rutas van relativas a
     * `gamePath` igual que las del manifest del servidor.
     */
    public List<DownloadFile> localAssets(String name) {
        List<DownloadFile> out = new ArrayList<>();
        Optional<LocalInstance> found = find(name);
        if (found.isEmpty()) {
            return out;
        }
        String instance = found.get().name();
        Path base = dir.resolve(folderOf(found.get()));
        for (String data : DATA_DIRS) {
            Path root = base.resolve(data);
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (var stream = Files.walk(root)) {
                stream.filter(Files::isRegularFile).forEach(file -> {
                    String relative = base.relativize(file).toString().replace('\\', '/');
                    long size;
                    try {
                        size = Files.size(file);
                    } catch (Exception e) {
                        size = 0;
                    }
                    out.add(new DownloadFile(null, size, "instances/" + instance + "/" + relative,
                        null, null, null, null, null));
                });
            } catch (Exception e) {
                warn.accept("No se pudieron listar los assets de '" + instance + "': " + e.getMessage());
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- proyeccion

    /** Proyeccion de una instancia local a la forma que consume la UI. */
    public InstanceEntry entry(LocalInstance local) {
        RemoteConfig.Loader loader = local.hasLoader()
            ? new RemoteConfig.Loader(local.minecraftVersion(), local.loader().normalizedType(), local.loader().build())
            : new RemoteConfig.Loader(local.minecraftVersion(), null, null);
        return new InstanceEntry(
            local.name(),
            null,
            Boolean.FALSE,
            List.of(),
            Boolean.FALSE,
            List.of(),
            null,
            loader,
            null,
            local);
    }

    /** Lista unificada: primero las del servidor (inmutales), depois las locales. */
    public List<InstanceEntry> unified(List<InstanceEntry> server) {
        List<InstanceEntry> out = new ArrayList<>();
        if (server != null) {
            out.addAll(server);
        }
        for (LocalInstance local : list()) {
            out.add(entry(local));
        }
        return out;
    }

    // ---------------------------------------------------------------- slug

    /** Nombre unico entre las locales: dedupe "(n)" (case-insensitive). */
    static String uniqueName(String desired, Set<String> takenNamesLower) {
        if (!takenNamesLower.contains(lower(desired))) {
            return desired;
        }
        for (int n = 2; n <= 999; n++) {
            String candidate = desired + " (" + n + ")";
            if (!takenNamesLower.contains(lower(candidate))) {
                return candidate;
            }
        }
        return desired + " (" + System.currentTimeMillis() + ")";
    }

    /** Carpeta unica: sanitize + dedupe "(n)". */
    static String uniqueFolder(String displayName, Set<String> takenFoldersLower) {
        String base = sanitize(displayName);
        if (!takenFoldersLower.contains(lower(base))) {
            return base;
        }
        for (int n = 2; n <= 999; n++) {
            String candidate = base + " (" + n + ")";
            if (!takenFoldersLower.contains(lower(candidate))) {
                return candidate;
            }
        }
        return base + " (" + System.currentTimeMillis() + ")";
    }

    /**
     * Slug de carpeta: caracteres no validos en Windows → '_', colapsar
     * espacios, sin puntos/espacios finales, nombres reservados prefijados,
     * max 80 chars.
     */
    public static String sanitize(String name) {
        String s = name == null ? "" : name.trim();
        s = s.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_");
        s = s.replaceAll("\\s+", " ").trim();
        while (s.endsWith(".") || s.endsWith(" ")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty()) {
            s = "instancia";
        }
        if (RESERVED.contains(s.toLowerCase(Locale.ROOT))) {
            s = "_" + s;
        }
        if (s.length() > 80) {
            s = s.substring(0, 80).trim();
        }
        return s;
    }

    private static Set<String> reservedNames() {
        Set<String> out = new HashSet<>(List.of("con", "prn", "aux", "nul"));
        for (int i = 1; i <= 9; i++) {
            out.add("com" + i);
            out.add("lpt" + i);
        }
        return out;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static void copyTree(Path from, Path to) throws InstanceException {
        try {
            Files.createDirectories(to);
            try (var stream = Files.walk(from)) {
                List<Path> files = stream.filter(Files::isRegularFile).toList();
                for (Path file : files) {
                    Path target = to.resolve(from.relativize(file).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (Exception e) {
            throw new InstanceException("No se pudo copiar la instancia: " + e.getMessage(), e);
        }
    }

    private static void deleteRecursively(Path target) throws InstanceException {
        if (!Files.exists(target)) {
            return;
        }
        try (var stream = Files.walk(target)) {
            List<Path> paths = stream.sorted(java.util.Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                try {
                    Files.delete(path);
                } catch (Exception e) {
                    // archivo locked → se ignora (paridad con Bundle.deleteRecursively)
                }
            }
        } catch (Exception e) {
            throw new InstanceException("No se pudo limpiar '" + target + "': " + e.getMessage(), e);
        }
    }
}