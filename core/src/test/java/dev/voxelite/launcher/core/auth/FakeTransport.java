package dev.voxelite.launcher.core.auth;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Transport de test: respuestas scripted en orden de llamada, requests grabados. */
public final class FakeTransport implements HttpTransport {

    public record Request(String method, String url, String body) {
    }

    private final ArrayDeque<Response> queue = new ArrayDeque<>();
    private final List<Request> requests = new ArrayList<>();

    public FakeTransport respond(int status, String body) {
        queue.add(new Response(status, body, body.getBytes(StandardCharsets.UTF_8)));
        return this;
    }

    /** Respuesta que se consume antes que todas las encoladas. */
    public FakeTransport respondFirst(int status, String body) {
        queue.addFirst(new Response(status, body, body.getBytes(StandardCharsets.UTF_8)));
        return this;
    }

    public FakeTransport respondBytes(int status, byte[] bytes) {
        queue.add(new Response(status, new String(bytes, StandardCharsets.UTF_8), bytes));
        return this;
    }

    public List<Request> requests() {
        return requests;
    }

    /** body del request POST n-ésimo (0-based). */
    public String postBody(int index) {
        return requests.get(index).body();
    }

    private Response next(String method, String url, String body) {
        requests.add(new Request(method, url, body));
        if (queue.isEmpty()) {
            throw new IllegalStateException("sin respuesta fake para " + method + " " + url);
        }
        return queue.poll();
    }

    @Override
    public Response postForm(String url, String body, Map<String, String> headers) {
        return next("POST", url, body);
    }

    @Override
    public Response postJson(String url, String json, Map<String, String> headers) {
        return next("POST", url, json);
    }

    @Override
    public Response get(String url, Map<String, String> headers) {
        return next("GET", url, null);
    }
}
