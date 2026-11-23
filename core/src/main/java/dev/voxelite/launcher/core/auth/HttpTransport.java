package dev.voxelite.launcher.core.auth;

import java.io.IOException;
import java.util.Map;

/**
 * Transporte inyectable para los autenticadores (Fase 2). El original usa
 * `fetch` de node, que NO lanza en no-200: parsea el body igual (device flow
 * devuelve 400 con {error}, AZauth skin 404, Mojang validate 204). Por eso
 * la respuesta expone status+body, y solo se lanza IOException en fallo de red.
 */
public interface HttpTransport {

    record Response(int status, String body, byte[] bytes) {
    }

    /** POST application/x-www-form-urlencoded. */
    Response postForm(String url, String body, Map<String, String> headers) throws IOException;

    /** POST application/json. */
    Response postJson(String url, String json, Map<String, String> headers) throws IOException;

    /** GET. */
    Response get(String url, Map<String, String> headers) throws IOException;
}
