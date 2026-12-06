package contextstore;

import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

/** One thing that happened to a customer. The log of these is the source of truth. */
record Event(String id, String subject, String type, Map<String, String> attrs, String source, Instant occurredAt) {
    Event {
        attrs = attrs == null ? Map.of() : java.util.Collections.unmodifiableMap(new TreeMap<>(attrs));
    }
}
