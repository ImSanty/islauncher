package dev.voxelite.launcher.core.instance;

import java.io.IOException;

/**
 * Error del store de instancias locales (PLAN-INSTANCES Fase 1): nombre
 * invalido, colision con una instancia del servidor, io/parse fallido.
 * Mensaje en espanol (se muestra tal cual en los popups de la UI).
 */
public class InstanceException extends IOException {

    public InstanceException(String message) {
        super(message);
    }

    public InstanceException(String message, Throwable cause) {
        super(message, cause);
    }
}