package dev.voxelite.launcher.core.launch;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mini-`semver` del original (`semver.coerce`, `semver.gt`,
 * `semver.satisfies(v, "1.14.4 - 1.18.2")`) usado por el classpath de
 * `Minecraft-Arguments.js`.
 */
public final class Semver {

    public record Version(int major, int minor, int patch) implements Comparable<Version> {
        @Override
        public int compareTo(Version o) {
            int c = Integer.compare(major, o.major);
            if (c != 0) {
                return c;
            }
            c = Integer.compare(minor, o.minor);
            if (c != 0) {
                return c;
            }
            return Integer.compare(patch, o.patch);
        }
    }

    /** `semver.coerce(s)`: primeros `major[.minor[.patch]]` de la cadena. */
    public static Version coerce(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = Pattern.compile("(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?").matcher(s);
        if (!m.find()) {
            return null;
        }
        int major = Integer.parseInt(m.group(1));
        int minor = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
        int patch = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
        return new Version(major, minor, patch);
    }

    public static boolean gt(Version a, Version b) {
        return a.compareTo(b) > 0;
    }

    /** `semver.satisfies(v, "min - max")` (rango cerrado, el único del original). */
    public static boolean satisfiesRange(Version v, String min, String max) {
        Version lo = coerce(min);
        Version hi = coerce(max);
        return v != null && lo != null && hi != null
            && v.compareTo(lo) >= 0 && v.compareTo(hi) <= 0;
    }

    private Semver() {
    }
}
