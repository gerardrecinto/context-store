package contextstore;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Ingest-time data quality: what an event may contain and where it may come from. */
final class Schema {
    record Type(Set<String> required, Set<String> allowed) {}

    private static final Map<String, Type> TYPES = Map.of(
            "profile_update", new Type(Set.of(), Set.of("email", "filing_status", "business_type")),
            "preference", new Type(Set.of(), Set.of("channel", "language")),
            "activity", new Type(Set.of("product", "action"), Set.of("product", "action")),
            "support_contact", new Type(Set.of("topic"), Set.of("topic", "sentiment")));

    private static final Map<String, Double> CONFIDENCE =
            Map.of("user_stated", 1.0, "system_observed", 0.9, "model_inferred", 0.5);

    private static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(5);

    private Schema() {}

    static double confidence(String source) {
        return CONFIDENCE.getOrDefault(source, 0.0);
    }

    /** Returns the reason an event is invalid, or empty when it is fine. */
    static Optional<String> validate(Event e, Instant now) {
        if (blank(e.id()) || e.id().length() > 128) return Optional.of("id is required, max 128 chars");
        if (blank(e.subject()) || e.subject().length() > 128) return Optional.of("subject is required, max 128 chars");
        Type t = TYPES.get(e.type());
        if (t == null) return Optional.of("unknown type: " + e.type());
        if (!CONFIDENCE.containsKey(e.source())) return Optional.of("unknown source: " + e.source());
        if (e.occurredAt() == null) return Optional.of("occurredAt is required");
        if (e.occurredAt().isAfter(now.plus(MAX_CLOCK_SKEW))) return Optional.of("occurredAt is in the future");
        if (e.attrs().isEmpty()) return Optional.of("attrs is empty");
        for (String r : t.required()) {
            if (!e.attrs().containsKey(r)) return Optional.of("missing attr: " + r);
        }
        for (Map.Entry<String, String> a : e.attrs().entrySet()) {
            if (!t.allowed().contains(a.getKey())) return Optional.of("attr not allowed for " + e.type() + ": " + a.getKey());
            if (blank(a.getValue()) || a.getValue().length() > 256) return Optional.of("bad value for " + a.getKey());
            if (e.source().equals("model_inferred")
                    && Policy.sensitivity(e.type() + "." + a.getKey()) == Policy.Sensitivity.SENSITIVE) {
                return Optional.of("inferred values cannot set sensitive field " + a.getKey());
            }
        }
        return Optional.empty();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
