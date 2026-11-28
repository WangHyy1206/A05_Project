package kvdb.core;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class Compactor {

    private Compactor() {}

    public static void compact(Path logPath, List<LogStore.KeyValue> liveEntries) throws IOException {
        Objects.requireNonNull(logPath, "logPath");
        Objects.requireNonNull(liveEntries, "liveEntries");

        Path compactPath = Path.of(logPath.toString() + ".compact");
        List<LogStore.KeyValue> sortedEntries = new ArrayList<>(liveEntries);
        sortedEntries.sort(Comparator.comparing(LogStore.KeyValue::key));

        boolean moved = false;
        try {
            try (RandomAccessFile compactFile = new RandomAccessFile(compactPath.toFile(), "rw")) {
                compactFile.setLength(0);
                compactFile.write(RecordCodec.encodeFileHeader());
                for (LogStore.KeyValue entry : sortedEntries) {
                    compactFile.write(RecordCodec.encode(
                            RecordCodec.TYPE_PUT, entry.key(), entry.value()));
                }
                compactFile.getChannel().force(true);
            }

            Files.move(compactPath, logPath,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
        } catch (UnsupportedOperationException e) {
            throw new IOException("Atomic log replacement is not supported", e);
        } finally {
            if (!moved) {
                Files.deleteIfExists(compactPath);
            }
        }
    }
}
