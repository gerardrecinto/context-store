package contextstore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Every read is recorded: who asked, for what purpose, what they got, what was held back.
 *  The file keeps everything; memory keeps the last 1000 for the /audit endpoint. */
final class Audit {
    record Entry(Instant at, String caller, String purpose, String subject, String query,
                 List<String> returned, List<String> withheld) {}

    private static final int KEEP = 1000;
    private final java.util.ArrayDeque<Entry> entries = new java.util.ArrayDeque<>();
    private final Path file;

    Audit(Path file) {
        this.file = file;
    }

    synchronized void record(Entry e) {
        entries.addLast(e);
        if (entries.size() > KEEP) entries.removeFirst();
        if (file == null) return;
        try {
            Files.writeString(file, Json.M.writeValueAsString(e) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    synchronized List<Entry> recent(int n) {
        List<Entry> all = new ArrayList<>(entries);
        return List.copyOf(all.subList(Math.max(0, all.size() - n), all.size()));
    }
}
