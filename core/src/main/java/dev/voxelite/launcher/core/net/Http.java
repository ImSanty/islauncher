package dev.voxelite.launcher.core.net;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Wrapper HTTP sobre java.net.http (T1.1). GET → String/bytes.
 * En la semántica del original (node-fetch), un no-200 se trata como
 * "No se puedo conectar con el servidor" — el caller (RemoteConfig) lo
 * convierte en ConfigException; aquí se devuelve null.
 */
public final class Http {

    // Batch 3 #37 (PLAN-REPARACION): único HttpClient del launcher — antes
    // había 3 estáticos idénticos (este, JdkHttpTransport y UpdateChecker),
    // cada uno con su propio selector-manager/pool de conexiones. HttpClient
    // es thread-safe y está diseñado para compartirse; la config es la misma
    // en los tres: connectTimeout 10s + followRedirects NORMAL.
    private static final HttpClient CLIENT = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    /** Cliente HTTP compartido (lo reutilizan JdkHttpTransport y UpdateChecker). */
    public static HttpClient client() {
        return CLIENT;
    }

    private Http() {
    }

    /** GET; devuelve el body solo si 200, null en cualquier otro status. */
    public static String get(String url) {
        return get(url, Duration.ofSeconds(15));
    }

    /** GET con timeout explícito (launch usa `options.timeout`; node-fetch no fija timeout). */
    public static String get(String url, Duration timeout) {
        String statusText = "Error";
        try {
            HttpResponse<String> r = CLIENT.send(
                HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 200) {
                return r.body();
            }
            statusText = "HTTP " + r.statusCode();
        } catch (Exception e) {
            statusText = e.getMessage();
        }
        throw new HttpException(statusText);
    }

    /** GET binario; body solo si 200. */
    public static byte[] getBytes(String url) {
        String statusText = "Error";
        try {
            HttpResponse<byte[]> r = CLIENT.send(
                HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() == 200) {
                return r.body();
            }
            statusText = "HTTP " + r.statusCode();
        } catch (Exception e) {
            statusText = e.getMessage();
        }
        throw new HttpException(statusText);
    }

    /**
     * Envía JSON con el method dado (POST/PUT/DELETE) y devuelve la respuesta
     * COMPLETA (cualquier status, incluido 304 con headers). Solo lanza
     * HttpException en errores de IO/interrupción. `jsonBody` null → sin body;
     * `ifNoneMatch` null → sin header (PLAN-PRESENCE F2).
     */
    public static HttpResponse<String> sendJson(String method, String url, String jsonBody,
            String ifNoneMatch, Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout);
        if (jsonBody != null) {
            builder.header("Content-Type", "application/json; charset=utf-8");
            builder.method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (ifNoneMatch != null) {
            builder.header("If-None-Match", ifNoneMatch);
        }
        try {
            return CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new HttpException(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HttpException("interrupted");
        }
    }

    /** Status no-200 o fallo de conexión; el mensaje literal del original se arma en RemoteConfig. */
    public static final class HttpException extends RuntimeException {
        public HttpException(String statusText) {
            super(statusText);
        }
    }
}
