package contextstore;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Structured memory derived from events. Each (subject, key) holds a timeline of values, so a late
 * event lands in its right place and replaying the log in any order gives the same state.
 */
final class MemoryStore {
    private final Map<String, Map<String, TreeMap<Instant, Fact>>> data = new HashMap<>();

    synchronized void apply(Event e) {
        double conf = Schema.confidence(e.source());
        for (Map.Entry<String, String> a : e.attrs().entrySet()) {
            String key = e.type() + "." + a.getKey();
            Fact f = new Fact(e.subject(), key, a.getValue(), conf, e.occurredAt(), e.id(), e.source());
            data.computeIfAbsent(e.subject(), s -> new HashMap<>())
                    .computeIfAbsent(key, k -> new TreeMap<>())
                    .merge(f.validFrom(), f, MemoryStore::winner);
        }
    }

    /** Same instant, same key: higher confidence wins, then the larger event id, so the result is stable. */
    private static Fact winner(Fact a, Fact b) {
        int c = Double.compare(a.confidence(), b.confidence());
        if (c != 0) return c > 0 ? a : b;
        return a.eventId().compareTo(b.eventId()) >= 0 ? a : b;
    }

    synchronized List<Fact> current(String subject) {
        List<Fact> out = new ArrayList<>();
        for (TreeMap<Instant, Fact> tl : data.getOrDefault(subject, Map.of()).values()) out.add(tl.lastEntry().getValue());
        out.sort(java.util.Comparator.comparing(Fact::key));
        return out;
    }

    synchronized List<Version> history(String subject, String key) {
        TreeMap<Instant, Fact> tl = data.getOrDefault(subject, Map.of()).get(key);
        List<Version> out = new ArrayList<>();
        if (tl == null) return out;
        List<Fact> facts = new ArrayList<>(tl.values());
        for (int i = 0; i < facts.size(); i++) {
            out.add(new Version(facts.get(i), i + 1 < facts.size() ? facts.get(i + 1).validFrom() : null));
        }
        return out;
    }
}
