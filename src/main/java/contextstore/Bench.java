package contextstore;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

/** In-memory ingest and query timing. Run: java -cp target/context-store.jar contextstore.Bench */
public final class Bench {
    public static void main(String[] args) {
        int subjects = 100_000;
        Instant now = Instant.parse("2026-12-05T12:00:00Z");
        ContextService svc = ContextService.inMemory(Clock.fixed(now, ZoneOffset.UTC));
        Random rnd = new Random(1);
        String[] channels = {"sms", "email", "push", "mail"};
        String[] topics = {"refund delay", "login help", "invoice question", "tax form"};

        int events = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < subjects; i++) {
            String s = "cust-" + i;
            svc.ingest(new Event("p" + i, s, "profile_update", Map.of("email", "u" + i + "@example.com", "filing_status", "single"), "user_stated", now.minusSeconds(rnd.nextInt(86400 * 300))));
            svc.ingest(new Event("c" + i, s, "preference", Map.of("channel", channels[rnd.nextInt(4)]), "user_stated", now.minusSeconds(rnd.nextInt(86400 * 60))));
            svc.ingest(new Event("s" + i, s, "support_contact", Map.of("topic", topics[rnd.nextInt(4)]), "system_observed", now.minusSeconds(rnd.nextInt(86400 * 30))));
            events += 3;
        }
        double ingestSec = (System.nanoTime() - t0) / 1e9;

        int n = 100_000;
        for (int i = 0; i < 20_000; i++) svc.query("bench", Policy.Purpose.PERSONALIZATION, "cust-" + rnd.nextInt(subjects), "refund email", 5);
        long[] lat = new long[n];
        for (int i = 0; i < n; i++) {
            String s = "cust-" + rnd.nextInt(subjects);
            long a = System.nanoTime();
            svc.query("bench", Policy.Purpose.PERSONALIZATION, s, "refund email", 5);
            lat[i] = System.nanoTime() - a;
        }
        Arrays.sort(lat);
        System.out.printf("ingest: %,d events in %.2fs (%,.0f events/s)%n", events, ingestSec, events / ingestSec);
        System.out.printf("query:  %,d reads, p50 %.1f us, p99 %.1f us, max %.1f us%n", n, lat[n / 2] / 1e3, lat[(int) (n * 0.99)] / 1e3, lat[n - 1] / 1e3);
    }
}
