package contextstore;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

/** Seeds one synthetic customer, then reads the same context under three purposes. */
final class Demo {
    private Demo() {}

    static void run() {
        Instant now = Instant.parse("2026-12-05T12:00:00Z");
        ContextService svc = ContextService.inMemory(Clock.fixed(now, ZoneOffset.UTC));
        String c = "cust-1001";

        show("e1 email", svc.ingest(new Event("e1", c, "profile_update", Map.of("email", "alice@example.com"), "user_stated", now.minusSeconds(86400L * 200))));
        show("e2 filing_status", svc.ingest(new Event("e2", c, "profile_update", Map.of("filing_status", "married_joint"), "user_stated", now.minusSeconds(86400L * 30))));
        show("e3 channel", svc.ingest(new Event("e3", c, "preference", Map.of("channel", "sms"), "user_stated", now.minusSeconds(86400L * 60))));
        show("e5 channel (newer)", svc.ingest(new Event("e5", c, "preference", Map.of("channel", "email"), "user_stated", now.minusSeconds(86400L * 5))));
        show("e4 channel (late, older)", svc.ingest(new Event("e4", c, "preference", Map.of("channel", "push"), "system_observed", now.minusSeconds(86400L * 90))));
        show("e5 again", svc.ingest(new Event("e5", c, "preference", Map.of("channel", "email"), "user_stated", now.minusSeconds(86400L * 5))));
        show("e6 activity", svc.ingest(new Event("e6", c, "activity", Map.of("product", "quickbooks", "action", "sent_invoice"), "system_observed", now.minusSeconds(3600))));
        show("e7 support", svc.ingest(new Event("e7", c, "support_contact", Map.of("topic", "refund delay", "sentiment", "frustrated"), "system_observed", now.minusSeconds(86400L * 2))));
        show("e8 inferred sensitive", svc.ingest(new Event("e8", c, "profile_update", Map.of("filing_status", "single"), "model_inferred", now)));
        show("e9 bad type", svc.ingest(new Event("e9", c, "purchase", Map.of("x", "y"), "user_stated", now)));

        for (Policy.Purpose p : Policy.Purpose.values()) {
            System.out.println("\nPURPOSE " + p + "  query: \"refund email preference\"");
            Retriever.Result r = svc.query("demo", p, c, "refund email preference", 5);
            for (Retriever.Hit h : r.hits()) {
                System.out.printf("  %-32s %-18s score=%.3f src=%s event=%s%n", h.key(), h.value(), h.score(), h.source(), h.eventId());
            }
            System.out.println("  withheld by policy: " + r.withheld().size());
        }

        System.out.println("\nHISTORY preference.channel (SUPPORT)");
        for (Version v : svc.history("demo", Policy.Purpose.SUPPORT, c, "preference.channel")) {
            System.out.printf("  %-6s from %s to %s (event %s)%n", v.fact().value(), v.fact().validFrom().toString().substring(0, 10),
                    v.validTo() == null ? "now" : v.validTo().toString().substring(0, 10), v.fact().eventId());
        }
        System.out.println("\ndead letters: " + svc.deadLetterCount() + "  audit entries: " + svc.audit(100).size());
    }

    private static void show(String label, ContextService.IngestResult r) {
        System.out.printf("ingest %-26s -> %s%s%n", label, r.status(), r.reason() == null ? "" : " (" + r.reason() + ")");
    }
}
