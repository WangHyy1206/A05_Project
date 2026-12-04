package kvdb.core;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Thực hiện compaction an toàn trước crash theo giao thức 2 pha:
 * <ol>
 *   <li>Ghi các bản ghi còn sống (theo thứ tự key tăng dần) ra tệp tạm {@code .compact} và {@code fsync}.</li>
 *   <li>Ghi metadata xác nhận sẵn sàng {@code .compact.ready} và {@code fsync} (commit point).</li>
 *   <li>Thay thế tệp log gốc bằng {@code Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)}.</li>
 *   <li>Xóa tệp {@code .compact.ready}.</li>
 * </ol>
 */
public final class Compactor {

    public enum Stage {
        BEFORE_TEMP_CREATE,
        DURING_TEMP_WRITE,
        AFTER_TEMP_WRITE_BEFORE_MANIFEST,
        AFTER_MANIFEST_BEFORE_REPLACE,
        AFTER_REPLACE_BEFORE_CLEANUP
    }

    @FunctionalInterface
    public interface StageListener {
        void onStage(Stage stage) throws IOException;
    }

    private static final byte[] READY_MAGIC = new byte[]{'K', 'V', 'D', 'R'};

    private Compactor() {}

    public static void compact(Path logPath, List<LogStore.KeyValue> liveEntries) throws IOException {
        compact(logPath, liveEntries, null);
    }

    public static void compact(
            Path logPath,
            List<LogStore.KeyValue> liveEntries,
            StageListener listener) throws IOException {
        Objects.requireNonNull(logPath, "logPath");
        Objects.requireNonNull(liveEntries, "liveEntries");

        Path compactPath = compactTempPath(logPath);
        Path readyPath = compactReadyPath(logPath);

        List<LogStore.KeyValue> sortedEntries = new ArrayList<>(liveEntries);
        sortedEntries.sort(Comparator.comparing(LogStore.KeyValue::key));

        boolean replaceCommitted = false;
        try {
            Files.deleteIfExists(readyPath);
            Files.deleteIfExists(compactPath);
            notifyStage(listener, Stage.BEFORE_TEMP_CREATE);

            try (FileChannel ch = FileChannel.open(compactPath,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING);
                 BufferedOutputStream out = new BufferedOutputStream(
                         java.nio.channels.Channels.newOutputStream(ch), 64 * 1024)) {
                out.write(RecordCodec.encodeFileHeader());
                int midPoint = sortedEntries.size() / 2;
                for (int i = 0; i < sortedEntries.size(); i++) {
                    LogStore.KeyValue entry = sortedEntries.get(i);
                    out.write(RecordCodec.encode(RecordCodec.TYPE_PUT, entry.key(), entry.value()));
                    if (i == midPoint) {
                        out.flush();
                        notifyStage(listener, Stage.DURING_TEMP_WRITE);
                    }
                }
                if (sortedEntries.isEmpty()) {
                    out.flush();
                    notifyStage(listener, Stage.DURING_TEMP_WRITE);
                }
                out.flush();
                ch.force(true);
            }

            notifyStage(listener, Stage.AFTER_TEMP_WRITE_BEFORE_MANIFEST);

            // Commit point: ghi tệp manifest xác nhận .compact đã hoàn chỉnh
            writeReadyManifest(readyPath, sortedEntries.size());
            notifyStage(listener, Stage.AFTER_MANIFEST_BEFORE_REPLACE);

            Files.move(compactPath, logPath,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            replaceCommitted = true;

            notifyStage(listener, Stage.AFTER_REPLACE_BEFORE_CLEANUP);
            Files.deleteIfExists(readyPath);
        } catch (UnsupportedOperationException e) {
            throw new IOException("Atomic log replacement is not supported", e);
        } finally {
            if (!replaceCommitted && !Files.exists(readyPath)) {
                Files.deleteIfExists(compactPath);
            }
        }
    }

    /**
     * Phục hồi hoặc dọn dẹp compaction dở dang khi mở lại {@link LogStore}.
     *
     * @return true nếu đã hoàn tất thay thế file từ một compaction đã commit (.compact.ready).
     */
    public static boolean recoverPendingCompaction(Path logPath) throws IOException {
        Path compactPath = compactTempPath(logPath);
        Path readyPath = compactReadyPath(logPath);

        if (Files.exists(readyPath)) {
            if (Files.exists(compactPath) && isValidCompactFile(compactPath)) {
                Files.move(compactPath, logPath,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.deleteIfExists(compactPath);
            }
            Files.deleteIfExists(readyPath);
            return true;
        }

        // Chưa qua commit point: xóa bản ghi tạm còn sót lại, giữ nguyên log gốc
        Files.deleteIfExists(compactPath);
        return false;
    }

    static Path compactTempPath(Path logPath) {
        return Path.of(logPath.toString() + ".compact");
    }

    static Path compactReadyPath(Path logPath) {
        return Path.of(logPath.toString() + ".compact.ready");
    }

    private static void writeReadyManifest(Path readyPath, int liveCount) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(8);
        buf.put(READY_MAGIC);
        buf.putInt(liveCount);
        try (FileChannel ch = FileChannel.open(readyPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            buf.flip();
            while (buf.hasRemaining()) {
                ch.write(buf);
            }
            ch.force(true);
        }
    }

    private static boolean isValidCompactFile(Path compactPath) throws IOException {
        if (Files.size(compactPath) < RecordCodec.FILE_HEADER_SIZE) {
            return false;
        }
        try (RandomAccessFile f = new RandomAccessFile(compactPath.toFile(), "r")) {
            byte[] header = new byte[RecordCodec.FILE_HEADER_SIZE];
            f.readFully(header);
            return RecordCodec.isValidFileHeader(header);
        }
    }

    private static void notifyStage(StageListener listener, Stage stage) throws IOException {
        if (listener != null) {
            listener.onStage(stage);
        }
    }
}
