package contextstore;

import java.time.Instant;

/** A value for one key, valid from {@code validFrom}, traced to the event that produced it. */
record Fact(String subject, String key, String value, double confidence, Instant validFrom, String eventId, String source) {}
