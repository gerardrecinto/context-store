package contextstore;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpApiTest {
    HttpApi api;
    HttpClient http = HttpClient.newHttpClient();
    String base;

    @BeforeEach
    void up() throws Exception {
        api = new HttpApi(ContextService.inMemory(ContextServiceTest.CLOCK), 0, "s3cret");
        api.start();
        base = "http://127.0.0.1:" + api.port();
    }

    @AfterEach
    void down() { api.stop(); }

    HttpResponse<String> get(String path, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        for (int i = 0; i + 1 < headers.length; i += 2) b.header(headers[i], headers[i + 1]);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(base + "/events")).POST(HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    static final String EVENT = "{\"id\":\"e1\",\"subject\":\"c1\",\"type\":\"profile_update\",\"attrs\":{\"email\":\"a@b.com\"},\"source\":\"user_stated\",\"occurredAt\":\"2026-12-01T00:00:00Z\"}";

    @Test
    void ingestThenQueryEndToEnd() throws Exception {
        assertEquals(201, post(EVENT).statusCode());
        assertEquals(200, post(EVENT).statusCode());
        HttpResponse<String> r = get("/context?subject=c1&purpose=support&q=email", "X-Caller", "agent");
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("a@b.com"));
        HttpResponse<String> masked = get("/context?subject=c1&purpose=analytics", "X-Caller", "agent");
        assertFalse(masked.body().contains("a@b.com"));
    }

    @Test
    void rejectsBadInput() throws Exception {
        assertEquals(400, post("not json").statusCode());
        assertEquals(422, post(EVENT.replace("profile_update", "nope")).statusCode());
        assertEquals(400, get("/context?subject=c1&purpose=support").statusCode());
        assertEquals(400, get("/context?subject=c1&purpose=bogus", "X-Caller", "a").statusCode());
        assertEquals(403, get("/history?subject=c1&key=profile_update.filing_status&purpose=analytics", "X-Caller", "a").statusCode());
    }

    @Test
    void auditNeedsToken() throws Exception {
        get("/context?subject=c1&purpose=support", "X-Caller", "agent");
        assertEquals(401, get("/audit").statusCode());
        HttpResponse<String> r = get("/audit", "Authorization", "Bearer s3cret");
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("agent"));
    }
}
