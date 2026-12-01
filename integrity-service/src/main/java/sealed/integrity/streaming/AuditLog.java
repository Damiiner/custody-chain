package sealed.integrity.streaming;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Append-only audit trail on the volume: one line per record,
 * "recordedAt TAB evidenceId TAB KIND TAB sha256". Every field is validated before writing,
 * so a client can never inject a tab or a new line into the log.
 */
public class AuditLog {

    public enum Kind { UPLOADED, VERIFIED, MISMATCH }

    public record Entry(Instant recordedAt, String evidenceId, Kind kind, String sha256) {
    }

    private static final Pattern SHA256 = Pattern.compile("^([0-9a-f]{64})?$");

    private final Path file;
    private final Clock clock;

    public AuditLog(Path file) throws IOException {
        this(file, Clock.systemUTC());
    }

    AuditLog(Path file, Clock clock) throws IOException {
        this.file = file.toAbsolutePath().normalize();
        this.clock = clock;
        Files.createDirectories(this.file.getParent());
    }

    public synchronized Entry append(String evidenceId, Kind kind, String sha256) throws IOException {
        EvidenceStorage.requireValidId(evidenceId);
        String hash = sha256 == null ? "" : sha256;
        if (!SHA256.matcher(hash).matches()) {
            throw new IllegalArgumentException("invalid sha256");
        }
        Entry entry = new Entry(clock.instant(), evidenceId, kind, hash);
        String line = entry.recordedAt() + "\t" + evidenceId + "\t" + kind + "\t" + hash + "\n";
        Files.writeString(file, line, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        return entry;
    }

    /** The records of one evidence item, oldest first. */
    public synchronized List<Entry> list(String evidenceId) throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            return lines.map(AuditLog::parse)
                    .filter(entry -> entry.evidenceId().equals(evidenceId))
                    .toList();
        }
    }

    /** The hash recorded by the most recent UPLOADED record, so VerifyHash need not read the file again. */
    public synchronized Optional<String> recordedSha256(String evidenceId) throws IOException {
        List<Entry> entries = list(evidenceId);
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).kind() == Kind.UPLOADED) {
                return Optional.of(entries.get(i).sha256());
            }
        }
        return Optional.empty();
    }

    private static Entry parse(String line) {
        String[] parts = line.split("\t", -1);
        if (parts.length != 4) {
            throw new IllegalStateException("corrupt audit line");
        }
        return new Entry(Instant.parse(parts[0]), parts[1], Kind.valueOf(parts[2]), parts[3]);
    }
}