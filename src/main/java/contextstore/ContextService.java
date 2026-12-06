package contextstore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

final class ContextService {
    enum Status { ACCEPTED, DUPLICATE, REJECTED }

    record IngestResult(Status status, String reason) {}

    static final class Denied extends RuntimeException {
        Denied(String m) { super(m); }
    }

    private final Clock clock;
    private final Path eventsFile;
    private final Path deadLetterFile;
    private final Set<String> seen = new HashSet<>();
    private final MemoryStore store = new MemoryStore();
    private final Retriever retriever = new Retriever(store);
    private final Audit audit;
    private int deadLetters;

    private ContextService(Clock clock, Path dir) {
        this.clock = clock;
        if (dir == null) {
            eventsFile = null;
            deadLetterFile = null;
            audit = new Audit(null);
            return;
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        eventsFile = dir.resolve("events.jsonl");
        deadLetterFile = dir.resolve("dead-letter.jsonl");
        audit = new Audit(dir.resolve("audit.jsonl"));
        replay();
    }

    static ContextService inMemory(Clock clock) {
        return new ContextService(clock, null);
    }

    static ContextService open(Path dir, Clock clock) {
        return new ContextService(clock, dir);
    }

    private void replay() {
        try {
            if (Files.exists(eventsFile)) {
                for (String line : Files.readAllLines(eventsFile)) {
                    if (line.isBlank()) continue;
                    Event e = Json.M.readValue(line, Event.class);
                    seen.add(e.id());
                    store.apply(e);
                }
            }
            if (Files.exists(deadLetterFile)) deadLetters = (int) Files.readAllLines(deadLetterFile).stream().filter(l -> !l.isBlank()).count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    synchronized IngestResult ingest(Event e) {
        Optional<String> bad = Schema.validate(e, clock.instant());
        if (bad.isPresent()) {
            deadLetters++;
            append(deadLetterFile, new DeadLetter(clock.instant(), bad.get(), e));
            return new IngestResult(Status.REJECTED, bad.get());
        }
        if (!seen.add(e.id())) return new IngestResult(Status.DUPLICATE, "event id already ingested");
        append(eventsFile, e);
        store.apply(e);
        return new IngestResult(Status.ACCEPTED, null);
    }

    private record DeadLetter(java.time.Instant at, String reason, Event event) {}

    private void append(Path file, Object o) {
        if (file == null) return;
        try {
            Files.writeString(file, Json.M.writeValueAsString(o) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    Retriever.Result query(String caller, Policy.Purpose purpose, String subject, String q, int k) {
        Retriever.Result r = retriever.query(subject, purpose, q, k, clock.instant());
        audit.record(new Audit.Entry(clock.instant(), caller, purpose.name(), subject, q, r.returned(), r.withheld()));
        return r;
    }

    /** Value history for one key, under the same policy as a normal read. */
    List<Version> history(String caller, Policy.Purpose purpose, String subject, String key) {
        Policy.Decision d = Policy.decide(purpose, Policy.sensitivity(key));
        if (d == Policy.Decision.DENY) {
            audit.record(new Audit.Entry(clock.instant(), caller, purpose.name(), subject, "history:" + key, List.of(), List.of(key)));
            throw new Denied(purpose + " may not read " + key);
        }
        List<Version> out = new ArrayList<>();
        for (Version v : store.history(subject, key)) {
            Fact f = v.fact();
            String value = d == Policy.Decision.MASK ? Policy.mask(f.value()) : f.value();
            out.add(new Version(new Fact(f.subject(), f.key(), value, f.confidence(), f.validFrom(), f.eventId(), f.source()), v.validTo()));
        }
        audit.record(new Audit.Entry(clock.instant(), caller, purpose.name(), subject, "history:" + key, List.of(key), List.of()));
        return out;
    }

    List<Audit.Entry> audit(int n) {
        return audit.recent(n);
    }

    synchronized int deadLetterCount() {
        return deadLetters;
    }
}
