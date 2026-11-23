package dev.voxelite.launcher.core.config;

/**
 * Error de config con la semántica del reject del original:
 * `{ error: { code, message } }` con el mensaje literal en español.
 */
public class ConfigException extends Exception {

    private final String code;

    public ConfigException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** Mensaje literal del original (typo "puedo" incluido, paridad con el launcher). */
    public static ConfigException connection(String statusText) {
        return new ConfigException(statusText, "No se puedo conectar con el servidor");
    }
}
