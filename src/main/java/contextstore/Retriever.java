package contextstore;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ranks a customer's facts for a query. Policy runs first: a fact the purpose cannot see never
 * enters the ranking, and a masked value is never searchable, so ranking cannot leak what was hidden.
 */
final class Retriever {
    record Hit(String key, String value, boolean masked, double score, double confidence,
               Instant validFrom, String eventId, String source) {}

    record Result(List<Hit> hits, List<String> returned, List<String> withheld) {}

    private static final double K1 = 1.2;
    private static final double B = 0.75;
    private static final double HALF_LIFE_DAYS = 90.0;

    private final MemoryStore store;

    Retriever(MemoryStore store) {
        this.store = store;
    }

    Result query(String subject, Policy.Purpose purpose, String q, int k, Instant now) {
        List<Fact> visible = new ArrayList<>();
        Map<String, Boolean> masked = new HashMap<>();
        List<String> withheld = new ArrayList<>();
        for (Fact f : store.current(subject)) {
            switch (Policy.decide(purpose, Policy.sensitivity(f.key()))) {
                case ALLOW -> visible.add(f);
                case MASK -> { visible.add(f); masked.put(f.key(), true); }
                case DENY -> withheld.add(f.key());
            }
        }

        List<List<String>> docs = new ArrayList<>();
        for (Fact f : visible) {
            List<String> toks = new ArrayList<>(tokens(f.key()));
            if (!masked.containsKey(f.key())) toks.addAll(tokens(f.value()));
            docs.add(toks);
        }
        List<String> qt = tokens(q == null ? "" : q).stream().distinct().toList();
        double avgdl = docs.stream().mapToInt(List::size).average().orElse(1.0);
        Map<String, Integer> df = new HashMap<>();
        for (String t : qt) df.put(t, (int) docs.stream().filter(d -> d.contains(t)).count());

        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < visible.size(); i++) {
            Fact f = visible.get(i);
            double text = 1.0;
            if (!qt.isEmpty()) {
                text = 0;
                List<String> d = docs.get(i);
                for (String t : qt) {
                    long tf = d.stream().filter(t::equals).count();
                    if (tf == 0) continue;
                    double idf = Math.log(1 + (docs.size() - df.get(t) + 0.5) / (df.get(t) + 0.5));
                    text += idf * tf * (K1 + 1) / (tf + K1 * (1 - B + B * d.size() / avgdl));
                }
                if (text == 0) continue;
            }
            double ageDays = Math.max(0, Duration.between(f.validFrom(), now).toDays());
            double score = text * f.confidence() * Math.pow(0.5, ageDays / HALF_LIFE_DAYS);
            boolean m = masked.containsKey(f.key());
            hits.add(new Hit(f.key(), m ? Policy.mask(f.value()) : f.value(), m, score, f.confidence(),
                    f.validFrom(), f.eventId(), f.source()));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::key));
        List<Hit> top = hits.size() > k ? hits.subList(0, k) : hits;
        return new Result(List.copyOf(top), top.stream().map(Hit::key).toList(), List.copyOf(withheld));
    }

    static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        for (String t : s.toLowerCase().split("[^a-z0-9]+")) if (!t.isEmpty()) out.add(t);
        return out;
    }
}
