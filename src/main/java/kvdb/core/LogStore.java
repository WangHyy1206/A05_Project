package kvdb.core;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Persistent append-only log store kết hợp in-memory ordered {@link Index}.
 *
 * <p>Log trên đĩa là nguồn sự thật (source of truth); index trong RAM là dữ liệu suy ra.
 * Hỗ trợ: PUT (upsert), GET, DELETE (tombstone nếu tồn tại), RANGE (đóng hai đầu [low, high]),
 * và REOPEN (replay log + cắt đuôi hỏng).
 */
public class LogStore implements Closeable {

    public enum FsyncMode {
        EVERY_WRITE,
        BATCH,
        NONE
    }

    public record KeyValue(String key, String value) {}

    public record GetResult(boolean found, String value, Stats stats) {}

    public record RangeResult(List<KeyValue> items, boolean invalidRange, Stats stats) {}

    public record ReopenResult(int replayedRecords, int liveKeys, long truncatedBytes) {}

    private static final int DEFAULT_BATCH_SIZE = 100;

    private final Path logPath;
    private final Supplier<Index> indexFactory;
    private final FsyncMode fsyncMode;
    private final int batchSize;

    private RandomAccessFile raf;
    private Index index;
    private long end;
    private int totalLogRecords;
    private int pendingWrites;
    private long lastTruncatedBytes;

    public LogStore(Path logPath, Supplier<Index> indexFactory) throws IOException {
        this(logPath, indexFactory, FsyncMode.BATCH, DEFAULT_BATCH_SIZE);
    }

    public LogStore(Path logPath, Supplier<Index> indexFactory, FsyncMode fsyncMode, int batchSize)
            throws IOException {
        this.logPath = Objects.requireNonNull(logPath, "logPath");
        this.indexFactory = Objects.requireNonNull(indexFactory, "indexFactory");
        this.fsyncMode = Objects.requireNonNull(fsyncMode, "fsyncMode");
        this.batchSize = Math.max(1, batchSize);
        openInternal();
    }

    private void openInternal() throws IOException {
        if (logPath.getParent() != null) {
            Files.createDirectories(logPath.getParent());
        }
        // Xóa file .compact thừa nếu crash trước khi atomic rename
        Path compactPath = Path.of(logPath.toString() + ".compact");
        Files.deleteIfExists(compactPath);

        this.raf = new RandomAccessFile(logPath.toFile(), "rw");
        this.index = indexFactory.get();
        this.totalLogRecords = 0;
        this.pendingWrites = 0;
        this.lastTruncatedBytes = 0;

        long fileLen = raf.length();
        if (fileLen == 0) {
            byte[] header = RecordCodec.encodeFileHeader();
            raf.seek(0);
            raf.write(header);
            if (fsyncMode != FsyncMode.NONE) {
                raf.getChannel().force(true);
            }
            this.end = RecordCodec.FILE_HEADER_SIZE;
            return;
        }

        if (fileLen < RecordCodec.FILE_HEADER_SIZE) {
            throw new IOException("Corrupted log header: file too short (" + fileLen + " bytes)");
        }
        byte[] header = new byte[RecordCodec.FILE_HEADER_SIZE];
        raf.seek(0);
        raf.readFully(header);
        if (!RecordCodec.isValidFileHeader(header)) {
            throw new IOException("Invalid log header magic or version");
        }

        replayFrom(RecordCodec.FILE_HEADER_SIZE, fileLen);
    }

    private void replayFrom(long startPos, long fileLen) throws IOException {
        long pos = startPos;
        byte[] recHeader = new byte[RecordCodec.RECORD_HEADER_SIZE];

        // Dùng BufferedInputStream 64 KB để đọc tuần tự khi replay, giảm hàng triệu syscall so với raf.readFully
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(logPath.toFile()), 64 * 1024)) {
            long skipped = 0;
            while (skipped < startPos) {
                long s = in.skip(startPos - skipped);
                if (s <= 0) {
                    throw new IOException("Unable to skip file header during replay");
                }
                skipped += s;
            }

            while (pos < fileLen) {
                // 1. Kiểm tra đủ 13 bytes header record chưa
                if (pos + RecordCodec.RECORD_HEADER_SIZE > fileLen) {
                    truncateTail(pos, fileLen);
                    return;
                }
                if (!readExact(in, recHeader, 0, RecordCodec.RECORD_HEADER_SIZE)) {
                    truncateTail(pos, fileLen);
                    return;
                }

                ByteBuffer hbuf = ByteBuffer.wrap(recHeader);
                hbuf.getInt(); // crc (kiểm tra bên dưới qua RecordCodec.decode)
                byte type = hbuf.get();
                int keyLen = hbuf.getInt();
                int valLen = hbuf.getInt();

                // 2. Kiểm tra kích thước hợp lệ trước khi cấp phát mảng (tránh OOM khi đuôi file hỏng)
                if (keyLen <= 0 || keyLen > RecordCodec.MAX_KEY_BYTES
                        || valLen < 0 || valLen > RecordCodec.MAX_VAL_BYTES
                        || (type != RecordCodec.TYPE_PUT && type != RecordCodec.TYPE_DELETE)
                        || (type == RecordCodec.TYPE_DELETE && valLen != 0)) {
                    truncateTail(pos, fileLen);
                    return;
                }

                long totalLenLong = (long) RecordCodec.RECORD_HEADER_SIZE + keyLen + valLen;
                if (pos + totalLenLong > fileLen) {
                    truncateTail(pos, fileLen);
                    return;
                }

                int totalLen = (int) totalLenLong;
                byte[] fullRec = new byte[totalLen];
                System.arraycopy(recHeader, 0, fullRec, 0, RecordCodec.RECORD_HEADER_SIZE);
                if (!readExact(in, fullRec, RecordCodec.RECORD_HEADER_SIZE, keyLen + valLen)) {
                    truncateTail(pos, fileLen);
                    return;
                }

                RecordCodec.DecodedRecord decoded = RecordCodec.decode(fullRec);
                if (!decoded.crcOk()) {
                    truncateTail(pos, fileLen);
                    return;
                }

                // 3. Replay vào index theo đúng thứ tự
                if (decoded.type() == RecordCodec.TYPE_PUT) {
                    index.put(decoded.key(), new Entry(pos, totalLen));
                } else {
                    index.remove(decoded.key());
                }

                pos += totalLen;
                totalLogRecords++;
            }
        }

        this.end = pos;
    }

    private static boolean readExact(InputStream in, byte[] dst, int off, int len) throws IOException {
        int readTotal = 0;
        while (readTotal < len) {
            int n = in.read(dst, off + readTotal, len - readTotal);
            if (n < 0) {
                return false;
            }
            readTotal += n;
        }
        return true;
    }

    private void truncateTail(long validEnd, long originalLen) throws IOException {
        raf.setLength(validEnd);
        if (fsyncMode != FsyncMode.NONE) {
            raf.getChannel().force(true);
        }
        this.end = validEnd;
        this.lastTruncatedBytes = originalLen - validEnd;
    }

    /**
     * Ghi đè hoặc thêm mới (upsert) cặp key-value.
     * Quy tắc: ghi record vào log trước, cập nhật index sau.
     */
    public synchronized void put(String key, String value) throws IOException {
        ensureOpen();
        byte[] raw = RecordCodec.encode(RecordCodec.TYPE_PUT, key, value);
        long offset = end;
        raf.seek(offset);
        raf.write(raw);
        end += raw.length;
        totalLogRecords++;
        maybeFsync();

        index.put(key, new Entry(offset, raw.length));
    }

    /**
     * Xóa key. Nếu key không tồn tại thì trả false và không ghi tombstone vào log.
     */
    public synchronized boolean delete(String key) throws IOException {
        ensureOpen();
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be null or empty");
        }
        if (index.get(key) == null) {
            return false;
        }
        byte[] raw = RecordCodec.encode(RecordCodec.TYPE_DELETE, key, null);
        raf.seek(end);
        raf.write(raw);
        end += raw.length;
        totalLogRecords++;
        maybeFsync();

        index.remove(key);
        return true;
    }

    /**
     * Tra cứu giá trị của key bằng 1 lần seek theo offset trong index.
     */
    public synchronized GetResult get(String key) throws IOException {
        ensureOpen();
        if (key == null || key.isEmpty()) {
            return new GetResult(false, null, new Stats(0, 0, 0, totalLogRecords));
        }
        Entry entry = index.get(key);
        if (entry == null) {
            return new GetResult(false, null, new Stats(1, 0, 0, totalLogRecords));
        }
        String val = readValueAt(entry);
        Stats stats = new Stats(1, 1, entry.length(), totalLogRecords);
        return new GetResult(true, val, stats);
    }

    /**
     * Truy vấn khoảng đóng hai đầu [low, high], tăng dần theo String.compareTo.
     * Nếu low > high, trả danh sách rỗng kèm cờ {@code invalidRange = true}.
     */
    public synchronized RangeResult range(String low, String high) throws IOException {
        ensureOpen();
        if (low == null || high == null || low.compareTo(high) > 0) {
            return new RangeResult(List.of(), true, new Stats(0, 0, 0, totalLogRecords));
        }

        List<MapEntry> entries = new ArrayList<>();
        index.range(low, high, (k, e) -> entries.add(new MapEntry(k, e)));

        List<KeyValue> result = new ArrayList<>(entries.size());
        long bytesRead = 0;
        for (MapEntry me : entries) {
            String val = readValueAt(me.entry());
            result.add(new KeyValue(me.key(), val));
            bytesRead += me.entry().length();
        }
        Stats stats = new Stats(entries.size(), entries.size(), bytesRead, totalLogRecords);
        return new RangeResult(result, false, stats);
    }

    private record MapEntry(String key, Entry entry) {}

    private String readValueAt(Entry entry) throws IOException {
        byte[] buf = new byte[entry.length()];
        raf.seek(entry.offset());
        raf.readFully(buf);
        RecordCodec.DecodedRecord decoded = RecordCodec.decode(buf);
        if (!decoded.crcOk() || decoded.type() != RecordCodec.TYPE_PUT) {
            throw new IOException("Corrupted data record at offset " + entry.offset());
        }
        return decoded.value();
    }

    /**
     * Đóng và mở lại log từ đĩa, dựng lại hoàn toàn index bằng cách replay log.
     */
    public synchronized ReopenResult reopen() throws IOException {
        close();
        openInternal();
        return new ReopenResult(totalLogRecords, index.size(), lastTruncatedBytes);
    }

    /**
     * Rewrites only live records in key order and atomically replaces the log.
     */
    public synchronized void compact() throws IOException {
        ensureOpen();

        List<MapEntry> entries = new ArrayList<>();
        index.range("", "\uFFFF", (key, entry) -> entries.add(new MapEntry(key, entry)));
        List<KeyValue> liveEntries = new ArrayList<>(entries.size());
        for (MapEntry entry : entries) {
            liveEntries.add(new KeyValue(entry.key(), readValueAt(entry.entry())));
        }

        try {
            close();
            Compactor.compact(logPath, liveEntries);
            openInternal();
        } catch (IOException e) {
            if (raf == null) {
                try {
                    openInternal();
                } catch (IOException reopenFailure) {
                    e.addSuppressed(reopenFailure);
                }
            }
            throw e;
        }
    }

    private void maybeFsync() throws IOException {
        if (fsyncMode == FsyncMode.EVERY_WRITE) {
            raf.getChannel().force(true);
            pendingWrites = 0;
        } else if (fsyncMode == FsyncMode.BATCH) {
            pendingWrites++;
            if (pendingWrites >= batchSize) {
                raf.getChannel().force(true);
                pendingWrites = 0;
            }
        }
    }

    private void ensureOpen() throws IOException {
        if (raf == null) {
            throw new IOException("LogStore is closed");
        }
    }

    public synchronized int size() {
        return index.size();
    }

    public synchronized long fileSizeBytes() {
        return end;
    }

    public synchronized int totalLogRecords() {
        return totalLogRecords;
    }

    public synchronized long lastTruncatedBytes() {
        return lastTruncatedBytes;
    }

    @Override
    public synchronized void close() throws IOException {
        if (raf != null) {
            try {
                if (fsyncMode != FsyncMode.NONE && pendingWrites > 0) {
                    raf.getChannel().force(true);
                }
            } finally {
                raf.close();
                raf = null;
                pendingWrites = 0;
            }
        }
    }
}
