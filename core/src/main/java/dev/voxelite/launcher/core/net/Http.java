package dev.voxelite.launcher.core.net;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

    /** Status no-200 o fallo de conexión; el mensaje literal del original se arma en RemoteConfig. */
    public static final class HttpException extends RuntimeException {
        public HttpException(String statusText) {
            super(statusText);
        }
    }
}
