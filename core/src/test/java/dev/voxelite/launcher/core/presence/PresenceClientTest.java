package dev.voxelite.launcher.core.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * PLAN-PRESENCE F2: PresenceClient contra un HTTP server loopback (puerto
 * efimero) — nunca toca el backend real ni el .vdb.
 */
class PresenceClientTest {

    private HttpServer server;
    private String base;
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<String> nextPlayersJson = new AtomicReference<>("{\"players\":[]}");
    private final AtomicReference<String> etag = new AtomicReference<>(null);

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            // URI completa (path + query) para poder verificar el uuid del DELETE.
            requests.add(method + " " + exchange.getRequestURI() + " " + body);

            if (method.equals("PUT") && path.endsWith("/launcher/presence")) {
                respond(exchange, 200, "{\"ok\":true}");
            } else if (method.equals("DELETE") && path.endsWith("/launcher/presence")) {
                respond(exchange, 200, "{\"ok\":true}");
            } else if (method.equals("GET") && path.endsWith("/launcher/presence")) {
                String currentEtag = etag.get();
                String ifNoneMatch = exchange.getRequestHeaders().getFirst("If-None-Match");
                if (currentEtag != null && currentEtag.equals(ifNoneMatch)) {
                    exchange.sendResponseHeaders(304, -1);
                    exchange.close();
                    return;
                }
                if (currentEtag != null) {
                    exchange.getResponseHeaders().set("ETag", currentEtag);
                }
                respond(exchange, 200, nextPlayersJson.get());
            } else {
                respond(exchange, 404, "{}");
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private static void respond(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void submitPushesPresence() throws Exception {
        startServer();
        PresenceClient client = new PresenceClient(base, msg -> {});

        client.submit("0123456789abcdef0123456789abcdef", "Steve", "headB64", "Vanilla", true);

        // El PUT y el GET forzado inmediato (refresh del listado tras el cambio).
        assertEquals(2, requests.size());
        String request = requests.get(0);
        assertTrue(request.startsWith("PUT /v1/launcher/presence"), request);
        assertTrue(requests.get(1).startsWith("GET /v1/launcher/presence"));
        assertTrue(request.contains("\"uuid\":\"0123456789abcdef0123456789abcdef\""));
        assertTrue(request.contains("\"name\":\"Steve\""));
        assertTrue(request.contains("\"state\":\"playing\""));
        assertTrue(request.contains("\"instance\":\"Vanilla\""));
        assertTrue(request.contains("\"head\":\"headB64\""));
    }

    @Test
    void submitWithoutUuidIsNoop() throws Exception {
        startServer();
        PresenceClient client = new PresenceClient(base, msg -> {});

        client.submit("", "Steve", null, null, false);
        assertTrue(requests.isEmpty());

        client.clear();
        assertTrue(requests.isEmpty());
    }

    @Test
    void pollDeliversPlayers() throws Exception {
        startServer();
        nextPlayersJson.set("{\"players\":["
            + "{\"uuid\":\"u1\",\"name\":\"Alice\",\"instance\":\"Vanilla\",\"state\":\"idle\",\"head\":null}"
            + "],\"count\":1}");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<List<PresenceEntry>> received = new AtomicReference<>();

        PresenceClient client = new PresenceClient(base, msg -> {}, 150);
        client.setPlayersConsumer(list -> {
            received.set(list);
            latch.countDown();
        });
        client.start();

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        List<PresenceEntry> list = received.get();
        assertEquals(1, list.size());
        assertEquals("Alice", list.get(0).name());
        assertEquals("idle", list.get(0).state());
        client.stop();
    }

    @Test
    void etagAvoidsRefetchOnUnchangedList() throws Exception {
        startServer();
        etag.set("\"v1\"");
        CountDownLatch latch = new CountDownLatch(1);

        PresenceClient client = new PresenceClient(base, msg -> {}, 150);
        client.setPlayersConsumer(list -> latch.countDown());
        client.start();

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        // Tras el 200 inicial (1 callback), los polls siguientes dan 304 → más
        // GETs pero ningún callback extra. Se espera el segundo poll acotado.
        long deadline = System.currentTimeMillis() + 5000;
        long gets = 0;
        while (System.currentTimeMillis() < deadline) {
            gets = requests.stream().filter(r -> r.startsWith("GET")).count();
            if (gets >= 2) {
                break;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertTrue(gets >= 2, "expected repeated GETs (304) after first 200, got " + gets);
        client.stop();
    }

    @Test
    void clearDeletesOwnEntry() throws Exception {
        startServer();
        PresenceClient client = new PresenceClient(base, msg -> {});

        client.submit("u1", "Alice", null, null, false);
        client.clear();

        assertTrue(requests.stream().anyMatch(r -> r.startsWith("DELETE /v1/launcher/presence?uuid=u1")));
    }

    /** Cambio de cuenta: la entrada del uuid anterior se borra (no queda ajena). */
    @Test
    void submitSwitchDeletesPreviousEntry() throws Exception {
        startServer();
        PresenceClient client = new PresenceClient(base, msg -> {});

        client.submit("u1", "Alice", null, null, false);
        client.submit("u2", "Bob", null, null, false);

        assertTrue(requests.stream().anyMatch(r -> r.startsWith("DELETE /v1/launcher/presence?uuid=u1")));
        assertTrue(requests.stream().anyMatch(r -> r.startsWith("PUT") && r.contains("\"uuid\":\"u2\"")));
    }

    @Test
    void othersFiltersSelf() {
        List<PresenceEntry> players = List.of(
            new PresenceEntry("u1", "Alice", null, "idle", null),
            new PresenceEntry("u2", "Bob", null, "playing", null));

        List<PresenceEntry> others = PresenceClient.others(players, "u1");
        assertEquals(1, others.size());
        assertEquals("Bob", others.get(0).name());

        assertEquals(2, PresenceClient.others(players, null).size());
        assertEquals(0, PresenceClient.others(null, "u1").size());
    }
}