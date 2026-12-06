package contextstore;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Small JSON API on the JDK HTTP server. Binds to loopback only. */
final class HttpApi {
    private static final int MAX_BODY = 64 * 1024;

    private final ContextService svc;
    private final String auditToken;
    private final HttpServer server;

    HttpApi(ContextService svc, int port, String auditToken) throws IOException {
        this.svc = svc;
        this.auditToken = auditToken;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/health", ex -> send(ex, 200, Map.of("ok", true)));
        server.createContext("/events", this::events);
        server.createContext("/context", this::context);
        server.createContext("/history", this::history);
        server.createContext("/audit", this::audit);
    }

    void start() { server.start(); }

    void stop() { server.stop(0); }

    int port() { return server.getAddress().getPort(); }

    private void events(HttpExchange ex) throws IOException {
        if (!ex.getRequestMethod().equals("POST")) { send(ex, 405, Map.of("error", "use POST")); return; }
        byte[] body = ex.getRequestBody().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) { send(ex, 413, Map.of("error", "body over 64 KB")); return; }
        Event e;
        try {
            e = Json.M.readValue(body, Event.class);
        } catch (IOException bad) {
            send(ex, 400, Map.of("error", "invalid event json"));
            return;
        }
        ContextService.IngestResult r = svc.ingest(e);
        int code = switch (r.status()) { case ACCEPTED -> 201; case DUPLICATE -> 200; case REJECTED -> 422; };
        send(ex, code, r);
    }

    private void context(HttpExchange ex) throws IOException {
        Map<String, String> q = params(ex);
        String caller = caller(ex);
        Policy.Purpose purpose = purpose(q.get("purpose"));
        if (caller == null || purpose == null || blank(q.get("subject"))) {
            send(ex, 400, Map.of("error", "need X-Caller header and subject and purpose (SUPPORT, PERSONALIZATION, ANALYTICS)"));
            return;
        }
        int k = Math.min(50, Math.max(1, parseInt(q.get("k"), 5)));
        Retriever.Result r = svc.query(caller, purpose, q.get("subject"), q.get("q"), k);
        send(ex, 200, Map.of("hits", r.hits(), "withheldCount", r.withheld().size()));
    }

    private void history(HttpExchange ex) throws IOException {
        Map<String, String> q = params(ex);
        String caller = caller(ex);
        Policy.Purpose purpose = purpose(q.get("purpose"));
        if (caller == null || purpose == null || blank(q.get("subject")) || blank(q.get("key"))) {
            send(ex, 400, Map.of("error", "need X-Caller header and subject, key, purpose"));
            return;
        }
        try {
            send(ex, 200, Map.of("versions", svc.history(caller, purpose, q.get("subject"), q.get("key"))));
        } catch (ContextService.Denied d) {
            send(ex, 403, Map.of("error", d.getMessage()));
        }
    }

    private void audit(HttpExchange ex) throws IOException {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (auditToken == null || auditToken.isEmpty()) { send(ex, 404, Map.of("error", "audit endpoint disabled")); return; }
        if (h == null || !h.equals("Bearer " + auditToken)) { send(ex, 401, Map.of("error", "bad token")); return; }
        send(ex, 200, Map.of("entries", svc.audit(parseInt(params(ex).get("limit"), 50))));
    }

    private static String caller(HttpExchange ex) {
        String c = ex.getRequestHeaders().getFirst("X-Caller");
        return blank(c) ? null : c;
    }

    private static Policy.Purpose purpose(String s) {
        try { return s == null ? null : Policy.Purpose.valueOf(s.toUpperCase()); } catch (IllegalArgumentException e) { return null; }
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static int parseInt(String s, int d) {
        try { return s == null ? d : Integer.parseInt(s); } catch (NumberFormatException e) { return d; }
    }

    private static Map<String, String> params(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null) return m;
        for (String p : raw.split("&")) {
            int i = p.indexOf('=');
            if (i < 0) continue;
            m.put(URLDecoder.decode(p.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(p.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static void send(HttpExchange ex, int code, Object body) throws IOException {
        byte[] b = Json.M.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }
}
