package contextstore;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContextServiceTest {
    static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    static Instant daysAgo(long d) { return NOW.minusSeconds(86400L * d); }

    static Event ev(String id, String type, Map<String, String> attrs, String source, Instant at) {
        return new Event(id, "c1", type, attrs, source, at);
    }

    static ContextService seeded() {
        ContextService s = ContextService.inMemory(CLOCK);
        s.ingest(ev("e1", "profile_update", Map.of("email", "alice@example.com"), "user_stated", daysAgo(100)));
        s.ingest(ev("e2", "profile_update", Map.of("filing_status", "married_joint"), "user_stated", daysAgo(30)));
        s.ingest(ev("e3", "preference", Map.of("channel", "email"), "user_stated", daysAgo(5)));
        s.ingest(ev("e4", "support_contact", Map.of("topic", "refund delay"), "system_observed", daysAgo(2)));
        return s;
    }

    @Test
    void duplicateIdIsIgnored() {
        ContextService s = ContextService.inMemory(CLOCK);
        Event e = ev("e1", "preference", Map.of("channel", "sms"), "user_stated", daysAgo(1));
        assertEquals(ContextService.Status.ACCEPTED, s.ingest(e).status());
        assertEquals(ContextService.Status.DUPLICATE, s.ingest(e).status());
    }

    @Test
    void badEventsAreRejectedAndDeadLettered() {
        ContextService s = ContextService.inMemory(CLOCK);
        List<Event> bad = List.of(
                ev("b1", "purchase", Map.of("x", "y"), "user_stated", daysAgo(1)),
                ev("b2", "activity", Map.of("product", "qb"), "user_stated", daysAgo(1)),
                ev("b3", "preference", Map.of("channel", "sms"), "user_stated", NOW.plusSeconds(3600)),
                ev("b4", "preference", Map.of("channel", "sms"), "somebody", daysAgo(1)),
                ev("b5", "profile_update", Map.of("filing_status", "single"), "model_inferred", daysAgo(1)),
                ev("b6", "preference", Map.of("channel", " "), "user_stated", daysAgo(1)),
                ev("b7", "preference", Map.of("color", "red"), "user_stated", daysAgo(1)));
        for (Event e : bad) assertEquals(ContextService.Status.REJECTED, s.ingest(e).status(), e.id());
        assertEquals(bad.size(), s.deadLetterCount());
    }

    @Test
    void lateEventLandsInTimelineAndDoesNotReplaceNewerValue() {
        ContextService s = ContextService.inMemory(CLOCK);
        s.ingest(ev("a", "preference", Map.of("channel", "sms"), "user_stated", daysAgo(60)));
        s.ingest(ev("c", "preference", Map.of("channel", "email"), "user_stated", daysAgo(5)));
        s.ingest(ev("b", "preference", Map.of("channel", "push"), "system_observed", daysAgo(30)));
        List<Version> h = s.history("t", Policy.Purpose.SUPPORT, "c1", "preference.channel");
        assertEquals(List.of("sms", "push", "email"), h.stream().map(v -> v.fact().value()).toList());
        assertEquals(daysAgo(5), h.get(1).validTo());
        assertNull(h.get(2).validTo());
        assertEquals("email", s.query("t", Policy.Purpose.SUPPORT, "c1", "channel", 1).hits().get(0).value());
    }

    @Test
    void replayOrderDoesNotChangeState() {
        Random rnd = new Random(7);
        List<Event> events = new ArrayList<>();
        String[] vals = {"sms", "email", "push", "mail"};
        for (int i = 0; i < 300; i++) {
            events.add(ev("id" + i, "preference", Map.of("channel", vals[rnd.nextInt(4)]),
                    i % 3 == 0 ? "system_observed" : "user_stated", daysAgo(rnd.nextInt(40))));
        }
        MemoryStore a = new MemoryStore();
        events.forEach(a::apply);
        Collections.shuffle(events, new Random(99));
        MemoryStore b = new MemoryStore();
        events.forEach(b::apply);
        assertEquals(a.current("c1"), b.current("c1"));
        assertEquals(a.history("c1", "preference.channel"), b.history("c1", "preference.channel"));
    }

    @Test
    void purposesSeeDifferentViews() {
        ContextService s = seeded();
        Map<String, Retriever.Hit> support = byKey(s.query("t", Policy.Purpose.SUPPORT, "c1", null, 10));
        assertEquals("alice@example.com", support.get("profile_update.email").value());
        assertTrue(support.containsKey("profile_update.filing_status"));

        Retriever.Result pers = s.query("t", Policy.Purpose.PERSONALIZATION, "c1", null, 10);
        assertFalse(byKey(pers).containsKey("profile_update.filing_status"));
        assertEquals(1, pers.withheld().size());

        Map<String, Retriever.Hit> an = byKey(s.query("t", Policy.Purpose.ANALYTICS, "c1", null, 10));
        assertTrue(an.get("profile_update.email").masked());
        assertTrue(an.get("profile_update.email").value().startsWith("h:"));
        assertFalse(an.containsKey("profile_update.filing_status"));
        assertEquals("email", an.get("preference.channel").value());
    }

    @Test
    void maskedAndDeniedValuesAreNotSearchable() {
        ContextService s = seeded();
        assertTrue(s.query("t", Policy.Purpose.ANALYTICS, "c1", "alice example com", 10).hits().isEmpty());
        assertTrue(s.query("t", Policy.Purpose.PERSONALIZATION, "c1", "married_joint married joint", 10).hits().isEmpty());
        assertFalse(s.query("t", Policy.Purpose.SUPPORT, "c1", "alice", 10).hits().isEmpty());
    }

    @Test
    void hiddenFactsDoNotChangeRankingOfVisibleOnes() {
        ContextService with = seeded();
        ContextService without = ContextService.inMemory(CLOCK);
        without.ingest(ev("e1", "profile_update", Map.of("email", "alice@example.com"), "user_stated", daysAgo(100)));
        without.ingest(ev("e3", "preference", Map.of("channel", "email"), "user_stated", daysAgo(5)));
        without.ingest(ev("e4", "support_contact", Map.of("topic", "refund delay"), "system_observed", daysAgo(2)));
        List<Double> a = with.query("t", Policy.Purpose.PERSONALIZATION, "c1", "email refund", 10).hits().stream().map(Retriever.Hit::score).toList();
        List<Double> b = without.query("t", Policy.Purpose.PERSONALIZATION, "c1", "email refund", 10).hits().stream().map(Retriever.Hit::score).toList();
        assertEquals(a, b);
    }

    @Test
    void newerAndTrustedFactsRankHigher() {
        ContextService s = ContextService.inMemory(CLOCK);
        s.ingest(ev("o", "support_contact", Map.of("topic", "refund"), "system_observed", daysAgo(300)));
        s.ingest(ev("n", "preference", Map.of("channel", "refund"), "system_observed", daysAgo(1)));
        List<Retriever.Hit> hits = s.query("t", Policy.Purpose.SUPPORT, "c1", "refund", 5).hits();
        assertEquals("preference.channel", hits.get(0).key());
    }

    @Test
    void lineagePointsToSourceEvents() {
        ContextService s = seeded();
        Retriever.Hit h = byKey(s.query("t", Policy.Purpose.SUPPORT, "c1", null, 10)).get("preference.channel");
        assertEquals("e3", h.eventId());
        assertEquals("user_stated", h.source());
    }

    @Test
    void historyFollowsPolicy() {
        ContextService s = seeded();
        assertThrows(ContextService.Denied.class, () -> s.history("t", Policy.Purpose.ANALYTICS, "c1", "profile_update.filing_status"));
        assertTrue(s.history("t", Policy.Purpose.ANALYTICS, "c1", "profile_update.email").get(0).fact().value().startsWith("h:"));
        assertThrows(ContextService.Denied.class, () -> s.history("t", Policy.Purpose.ANALYTICS, "c1", "unknown.key"));
    }

    @Test
    void auditRecordsReturnedAndWithheld() {
        ContextService s = seeded();
        s.query("agent-7", Policy.Purpose.PERSONALIZATION, "c1", "refund", 10);
        Audit.Entry e = s.audit(1).get(0);
        assertEquals("agent-7", e.caller());
        assertEquals(List.of("profile_update.filing_status"), e.withheld());
        assertTrue(e.returned().contains("support_contact.topic"));
    }

    @Test
    void stateSurvivesRestart(@TempDir Path dir) {
        ContextService a = ContextService.open(dir, CLOCK);
        a.ingest(ev("e1", "preference", Map.of("channel", "sms"), "user_stated", daysAgo(3)));
        a.ingest(ev("bad", "nope", Map.of("x", "y"), "user_stated", daysAgo(3)));
        ContextService b = ContextService.open(dir, CLOCK);
        assertEquals("sms", b.query("t", Policy.Purpose.SUPPORT, "c1", null, 5).hits().get(0).value());
        assertEquals(ContextService.Status.DUPLICATE, b.ingest(ev("e1", "preference", Map.of("channel", "sms"), "user_stated", daysAgo(3))).status());
        assertEquals(1, b.deadLetterCount());
    }

    private static Map<String, Retriever.Hit> byKey(Retriever.Result r) {
        Map<String, Retriever.Hit> m = new java.util.HashMap<>();
        r.hits().forEach(h -> m.put(h.key(), h));
        return m;
    }
}
