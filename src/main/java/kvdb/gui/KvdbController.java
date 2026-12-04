package kvdb.gui;

import kvdb.core.BPlusTreeIndex;
import kvdb.core.Index;
import kvdb.core.LogStore;
import kvdb.core.SkipListIndex;
import kvdb.core.Stats;
import kvdb.core.TreeMapIndex;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Tầng điều phối nghiệp vụ giữa Swing UI ({@link MainWindow}) và lõi lưu trữ ({@link LogStore}).
 * Giữ tách biệt hoàn toàn UI với logic database và thống kê vận hành.
 */
public final class KvdbController implements Closeable {

    public enum IndexType {
        BPLUS_TREE("B+ Tree", BPlusTreeIndex::new),
        SKIP_LIST("Skip List", SkipListIndex::new),
        TREE_MAP("TreeMap (Baseline)", TreeMapIndex::new);

        private final String displayName;
        private final Supplier<Index> factory;

        IndexType(String displayName, Supplier<Index> factory) {
            this.displayName = displayName;
            this.factory = factory;
        }

        public Supplier<Index> factory() {
            return factory;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public record HistoryEntry(int seq, String operation, String keyOrRange, String result, double elapsedMs) {}

    public record DashboardSnapshot(
            IndexType indexType,
            int liveKeys,
            int totalLogRecords,
            long logSizeBytes,
            long putCount,
            long getCount,
            long deleteCount,
            long rangeCount,
            long diskReads,
            long diskWrites,
            double lastOpMs,
            String compactionStatus,
            List<LogStore.InventoryRow> inventory,
            List<HistoryEntry> history) {}

    public record ActionOutcome(String outputText, boolean invalidRange, String warningMessage, DashboardSnapshot snapshot) {}

    private static final int MAX_INVENTORY_ROWS = 2000;
    private static final int MAX_HISTORY_ROWS = 500;

    private final LogStore store;
    private IndexType currentIndexType;
    private long putCount;
    private long getCount;
    private long deleteCount;
    private long rangeCount;
    private long queryDiskReads;
    private long operationDiskWrites;
    private double lastOpMs;
    private String compactionStatus = "Not run";
    private int historySeq;
    private final List<HistoryEntry> history = new ArrayList<>();

    public KvdbController(Path logPath) throws IOException {
        this(logPath, IndexType.BPLUS_TREE);
    }

    public KvdbController(Path logPath, IndexType initialIndex) throws IOException {
        Objects.requireNonNull(logPath, "logPath");
        this.currentIndexType = Objects.requireNonNull(initialIndex, "initialIndex");
        this.store = new LogStore(logPath, initialIndex.factory());
        if (store.lastTruncatedBytes() > 0) {
            recordHistory("STARTUP", logPath.getFileName().toString(),
                    "Truncated " + store.lastTruncatedBytes() + " corrupt tail bytes", 0.0);
        }
    }

    public synchronized DashboardSnapshot snapshot() throws IOException {
        return new DashboardSnapshot(
                currentIndexType,
                store.size(),
                store.totalLogRecords(),
                store.fileSizeBytes(),
                putCount,
                getCount,
                deleteCount,
                rangeCount,
                queryDiskReads,
                operationDiskWrites,
                lastOpMs,
                compactionStatus,
                store.snapshotInventory(MAX_INVENTORY_ROWS),
                List.copyOf(history)
        );
    }

    public synchronized ActionOutcome put(String key, String value) throws IOException {
        validateKeyInput(key);
        String safeVal = value == null ? "" : value;
        long start = System.nanoTime();
        store.put(key, safeVal);
        double ms = nanosToMs(System.nanoTime() - start);
        putCount++;
        operationDiskWrites++;
        lastOpMs = ms;
        String summary = "STORED (offset=" + store.inspectIndexEntry(key).offset() + ")";
        recordHistory("PUT", key, summary, ms);
        return new ActionOutcome(
                String.format("PUT \"%s\" = \"%s\" -> %s (%.3f ms)", key, safeVal, summary, ms),
                false, null, snapshot());
    }

    public synchronized ActionOutcome get(String key) throws IOException {
        validateKeyInput(key);
        long start = System.nanoTime();
        LogStore.GetResult result = store.get(key);
        double ms = nanosToMs(System.nanoTime() - start);
        getCount++;
        queryDiskReads += result.stats().diskReads();
        lastOpMs = ms;
        String resSummary = result.found() ? ("FOUND: " + result.value()) : "NOT_FOUND";
        recordHistory("GET", key, resSummary, ms);
        String detail = result.found()
                ? String.format("GET \"%s\" = \"%s\" (%.3f ms)%n%s", key, result.value(), ms, formatStats(result.stats()))
                : String.format("GET \"%s\" -> NOT_FOUND (%.3f ms)%n%s", key, ms, formatStats(result.stats()));
        return new ActionOutcome(detail, false, null, snapshot());
    }

    public synchronized ActionOutcome delete(String key) throws IOException {
        validateKeyInput(key);
        long start = System.nanoTime();
        boolean deleted = store.delete(key);
        double ms = nanosToMs(System.nanoTime() - start);
        deleteCount++;
        if (deleted) {
            operationDiskWrites++;
        }
        lastOpMs = ms;
        String resSummary = deleted ? "DELETED (tombstone written)" : "NOT_FOUND (no write)";
        recordHistory("DELETE", key, resSummary, ms);
        return new ActionOutcome(
                String.format("DELETE \"%s\" -> %s (%.3f ms)", key, resSummary, ms),
                false, null, snapshot());
    }

    public synchronized ActionOutcome range(String low, String high) throws IOException {
        if (low == null || high == null || low.isEmpty() || high.isEmpty()) {
            throw new IllegalArgumentException("Both Range Low and Range High must be non-empty.");
        }
        long start = System.nanoTime();
        LogStore.RangeResult result = store.range(low, high);
        double ms = nanosToMs(System.nanoTime() - start);
        rangeCount++;
        queryDiskReads += result.stats().diskReads();
        lastOpMs = ms;

        String rangeLabel = "[" + low + ", " + high + "]";
        if (result.invalidRange()) {
            recordHistory("RANGE", rangeLabel, "INVALID_RANGE (low > high)", ms);
            return new ActionOutcome(
                    String.format("RANGE %s -> INVALID_RANGE (low > high, %.3f ms)", rangeLabel, ms),
                    true,
                    "Invalid range: Lower bound (\"" + low + "\") sorts after Upper bound (\"" + high + "\").",
                    snapshot());
        }

        recordHistory("RANGE", rangeLabel, result.items().size() + " matches", ms);
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("RANGE %s -> %d items (%.3f ms)%n", rangeLabel, result.items().size(), ms));
        for (LogStore.KeyValue kv : result.items()) {
            sb.append("  ").append(kv.key()).append(" = ").append(kv.value()).append(System.lineSeparator());
        }
        sb.append(formatStats(result.stats()));
        return new ActionOutcome(sb.toString(), false, null, snapshot());
    }

    public synchronized ActionOutcome reopen() throws IOException {
        long start = System.nanoTime();
        LogStore.ReopenResult res = store.reopen();
        double ms = nanosToMs(System.nanoTime() - start);
        lastOpMs = ms;
        String summary = "replayed=" + res.replayedRecords() + ", live=" + res.liveKeys()
                + ", truncated=" + res.truncatedBytes() + "B";
        recordHistory("REOPEN", currentIndexType.toString(), summary, ms);
        return new ActionOutcome(
                String.format("REOPEN (%s): replayed %d records, %d live keys, truncated %d bytes (%.3f ms)",
                        currentIndexType, res.replayedRecords(), res.liveKeys(), res.truncatedBytes(), ms),
                false, null, snapshot());
    }

    public synchronized ActionOutcome switchIndex(IndexType newType) throws IOException {
        Objects.requireNonNull(newType, "newType");
        long start = System.nanoTime();
        LogStore.ReopenResult res = store.reopenWithIndex(newType.factory());
        double ms = nanosToMs(System.nanoTime() - start);
        this.currentIndexType = newType;
        lastOpMs = ms;
        String summary = "replayed " + res.replayedRecords() + " records into " + newType;
        recordHistory("SWITCH_INDEX", newType.toString(), summary, ms);
        return new ActionOutcome(
                String.format("SWITCH INDEX -> %s: rebuilt %d live keys from %d log records (%.3f ms)",
                        newType, res.liveKeys(), res.replayedRecords(), ms),
                false, null, snapshot());
    }

    public synchronized ActionOutcome compact() throws IOException {
        long beforeBytes = store.fileSizeBytes();
        int beforeRecords = store.totalLogRecords();
        long start = System.nanoTime();
        store.compact();
        double ms = nanosToMs(System.nanoTime() - start);
        long afterBytes = store.fileSizeBytes();
        int afterRecords = store.totalLogRecords();
        operationDiskWrites += Math.max(1, afterRecords);
        lastOpMs = ms;
        long saved = Math.max(0, beforeBytes - afterBytes);
        compactionStatus = String.format("%d->%d recs (%d->%d B, -%d B)",
                beforeRecords, afterRecords, beforeBytes, afterBytes, saved);
        recordHistory("COMPACT", store.logPath().getFileName().toString(), compactionStatus, ms);
        return new ActionOutcome(
                String.format("COMPACT -> %s (%.3f ms)", compactionStatus, ms),
                false, null, snapshot());
    }

    public synchronized ActionOutcome loadDemoScenario() throws IOException {
        long start = System.nanoTime();
        store.put("item:01", "Laptop:10");
        store.put("item:02", "Mouse:50");
        store.put("item:10", "Keyboard:20");
        store.put("item:02", "Mouse:45");
        store.delete("item:01");
        putCount += 4;
        deleteCount += 1;
        operationDiskWrites += 5;
        double ms = nanosToMs(System.nanoTime() - start);
        lastOpMs = ms;
        recordHistory("DEMO_SEED", "item:01..10", "4 PUTs + 1 DELETE applied", ms);
        return new ActionOutcome(
                String.format("Loaded catalog demo scenario: PUT item:01, item:02, item:10; UPDATE item:02; DELETE item:01 (%.3f ms)", ms),
                false, null, snapshot());
    }

    public synchronized Path logPath() {
        return store.logPath();
    }

    private void recordHistory(String op, String keyOrRange, String result, double elapsedMs) {
        historySeq++;
        history.add(0, new HistoryEntry(historySeq, op, keyOrRange, result, elapsedMs));
        if (history.size() > MAX_HISTORY_ROWS) {
            history.remove(history.size() - 1);
        }
    }

    private static void validateKeyInput(String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be empty.");
        }
    }

    private static String formatStats(Stats s) {
        return String.format("Stats: indexVisited=%d, diskReads=%d, bytesRead=%d, totalLogRecords(N)=%d",
                s.indexEntriesVisited(), s.diskReads(), s.bytesRead(), s.totalLogRecords());
    }

    private static double nanosToMs(long nanos) {
        return nanos / 1_000_000.0;
    }

    @Override
    public synchronized void close() throws IOException {
        store.close();
    }
}
