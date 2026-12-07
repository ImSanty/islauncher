package dev.voxelite.launcher.core.auth;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import dev.voxelite.launcher.core.net.Http;

/** Implementación sobre java.net.http (sin JavaFX, same JVM). */
public final class JdkHttpTransport implements HttpTransport {

    // Batch 3 #37: el cliente compartido de Http (antes un estático idéntico
    // por clase; ahora una sola instancia en todo el launcher).
    private static final HttpClient CLIENT = Http.client();

    @Override
    public Response postForm(String url, String body, Map<String, String> headers) throws IOException {
        return post(url, body, "application/x-www-form-urlencoded", headers);
    }

    @Override
    public Response postJson(String url, String json, Map<String, String> headers) throws IOException {
        return post(url, json, "application/json", headers);
    }

    @Override
    public Response get(String url, Map<String, String> headers) throws IOException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET();
        headers.forEach(builder::header);
        return send(builder.build());
    }

    private Response post(String url, String body, String contentType, Map<String, String> headers)
        throws IOException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", contentType)
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers.forEach(builder::header);
        return send(builder.build());
    }

    private Response send(HttpRequest request) throws IOException {
        try {
            HttpResponse<byte[]> r = CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
            return new Response(r.statusCode(), new String(r.body(), StandardCharsets.UTF_8), r.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("request interrupted", e);
        }
    }
}
