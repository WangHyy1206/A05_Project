package kvdb.bench;

import kvdb.core.BPlusTreeIndex;
import kvdb.core.Entry;
import kvdb.core.Index;
import kvdb.core.LogStore;
import kvdb.core.SkipListIndex;
import kvdb.core.TreeMapIndex;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Supplier;

/**
 * Bộ đo hiệu năng đa quy mô (10k, 100k, 1M) so sánh TreeMap, Skip List và B+ Tree.
 * <p>
 * Đảm bảo nguyên tắc đo lường:
 * - Warm-up JVM trước khi đo.
 * - Tách thời gian chuẩn bị dữ liệu khỏi thời gian đo.
 * - Dùng chung seed và cùng tập thao tác cho cả 3 index.
 * - Đo latency từng thao tác bằng {@code System.nanoTime()} để tính p50, p95, p99.
 * - Xuất kết quả thực tế ra CSV + thông tin môi trường chạy.
 */
public final class BenchmarkSuite {

    public record ScaleConfig(
            int recordCount,
            int trials,
            int getSamples,
            int rangeSamples,
            int deleteSamples) {}

    public record IndexRow(
            int scale,
            String indexName,
            double putMeanUs,
            double putP50Us,
            double putP95Us,
            double getMeanUs,
            double getP50Us,
            double getP95Us,
            double getP99Us,
            double deleteMeanUs,
            double deleteP50Us,
            double deleteP95Us,
            double rangeMeanUs,
            double rangeP50Us,
            double rangeP95Us,
            double rangeP99Us,
            double reopenMs,
            double compactMs,
            long memoryBytes,
            double memoryBytesPerKey,
            long logBeforeCompactBytes,
            long logAfterCompactBytes) {}

    private static final long SEED = 20261202L;
    private static final int RANGE_WINDOW = 50;

    private BenchmarkSuite() {}

    public static List<ScaleConfig> defaultScales() {
        return List.of(
                new ScaleConfig(10_000, 3, 5_000, 400, 2_000),
                new ScaleConfig(100_000, 3, 10_000, 400, 20_000),
                new ScaleConfig(1_000_000, 1, 10_000, 200, 50_000)
        );
    }

    public static List<IndexRow> runAll(Path outputDir, List<ScaleConfig> scales) throws IOException {
        Files.createDirectories(outputDir);
        writeEnvironmentInfo(outputDir.resolve("environment.txt"), scales);

        // Warm-up JVM trước khi đo chính thức
        warmupJvm();

        List<IndexRow> allRows = new ArrayList<>();
        List<IndexSpec> specs = List.of(
                new IndexSpec("TreeMap", TreeMapIndex::new),
                new IndexSpec("SkipList", SkipListIndex::new),
                new IndexSpec("B+Tree", BPlusTreeIndex::new)
        );

        for (ScaleConfig cfg : scales) {
            System.out.printf(Locale.ROOT, "%n=== Scale %,d records (trials=%d) ===%n",
                    cfg.recordCount(), cfg.trials());

            // Chuẩn bị dữ liệu ngoài vùng đo thời gian
            String[] keys = new String[cfg.recordCount()];
            String[] values = new String[cfg.recordCount()];
            for (int i = 0; i < cfg.recordCount(); i++) {
                keys[i] = formatKey(i);
                values[i] = "val-" + (i % 1000) + "-payload";
            }

            Random rnd = new Random(SEED + cfg.recordCount());
            int[] shuffledOrder = shuffledIndices(cfg.recordCount(), rnd);

            String[] getQueries = new String[cfg.getSamples()];
            for (int i = 0; i < cfg.getSamples(); i++) {
                getQueries[i] = keys[rnd.nextInt(cfg.recordCount())];
            }

            String[] rangeLow = new String[cfg.rangeSamples()];
            String[] rangeHigh = new String[cfg.rangeSamples()];
            for (int i = 0; i < cfg.rangeSamples(); i++) {
                int loIdx = rnd.nextInt(Math.max(1, cfg.recordCount() - RANGE_WINDOW));
                int hiIdx = Math.min(cfg.recordCount() - 1, loIdx + RANGE_WINDOW - 1);
                rangeLow[i] = keys[loIdx];
                rangeHigh[i] = keys[hiIdx];
            }

            String[] updateKeys = new String[cfg.deleteSamples()];
            String[] deleteKeys = new String[cfg.deleteSamples()];
            for (int i = 0; i < cfg.deleteSamples(); i++) {
                updateKeys[i] = keys[shuffledOrder[i]];
                deleteKeys[i] = keys[shuffledOrder[(cfg.deleteSamples() + i) % cfg.recordCount()]];
            }

            for (IndexSpec spec : specs) {
                List<IndexRow> trialRows = new ArrayList<>(cfg.trials());
                for (int t = 0; t < cfg.trials(); t++) {
                    trialRows.add(measureSingleTrial(cfg, spec, keys, values, shuffledOrder,
                            getQueries, rangeLow, rangeHigh, updateKeys, deleteKeys));
                }
                IndexRow aggregated = medianAggregate(trialRows);
                allRows.add(aggregated);
                System.out.printf(Locale.ROOT,
                        "  %-8s | PUT p50=%.2fus p95=%.2fus | GET p50=%.2fus p95=%.2fus | RANGE p50=%.2fus p95=%.2fus | REOPEN=%.1fms | COMPACT=%.1fms | MEM=%.2fMB (%.1f B/key) | LOG %,d->%,d B%n",
                        aggregated.indexName(),
                        aggregated.putP50Us(), aggregated.putP95Us(),
                        aggregated.getP50Us(), aggregated.getP95Us(),
                        aggregated.rangeP50Us(), aggregated.rangeP95Us(),
                        aggregated.reopenMs(), aggregated.compactMs(),
                        aggregated.memoryBytes() / (1024.0 * 1024.0), aggregated.memoryBytesPerKey(),
                        aggregated.logBeforeCompactBytes(), aggregated.logAfterCompactBytes());
            }
        }

        Path csvPath = outputDir.resolve("benchmark_results.csv");
        writeCsv(csvPath, allRows);
        return allRows;
    }

    private static IndexRow measureSingleTrial(
            ScaleConfig cfg,
            IndexSpec spec,
            String[] keys,
            String[] values,
            int[] insertOrder,
            String[] getQueries,
            String[] rangeLow,
            String[] rangeHigh,
            String[] updateKeys,
            String[] deleteKeys) throws IOException {

        Path tempDir = Files.createTempDirectory("kvdb-bench-suite-");
        Path logPath = tempDir.resolve("bench.log");

        try {
            // 1. Đo RAM index riêng (tách biệt với LogStore I/O)
            long memoryBytes = measureIndexMemory(spec.factory(), keys, insertOrder);
            double bytesPerKey = (double) memoryBytes / cfg.recordCount();

            long[] putNanos = new long[cfg.recordCount()];
            long[] getNanos = new long[getQueries.length];
            long[] rangeNanos = new long[rangeLow.length];
            long[] deleteNanos = new long[deleteKeys.length];

            long reopenNs;
            long compactNs;
            long logBefore;
            long logAfter;

            try (LogStore store = new LogStore(logPath, spec.factory(), LogStore.FsyncMode.NONE, 1000)) {
                // 2. Đo PUT latency cho N bản ghi theo thứ tự ngẫu nhiên
                for (int i = 0; i < cfg.recordCount(); i++) {
                    int idx = insertOrder[i];
                    long t0 = System.nanoTime();
                    store.put(keys[idx], values[idx]);
                    putNanos[i] = System.nanoTime() - t0;
                }

                // 3. Đo GET latency (p50, p95, p99)
                for (int i = 0; i < getQueries.length; i++) {
                    long t0 = System.nanoTime();
                    LogStore.GetResult res = store.get(getQueries[i]);
                    getNanos[i] = System.nanoTime() - t0;
                    if (!res.found()) {
                        throw new IllegalStateException("Expected key during GET bench: " + getQueries[i]);
                    }
                }

                // 4. Đo RANGE latency (p50, p95, p99)
                for (int i = 0; i < rangeLow.length; i++) {
                    long t0 = System.nanoTime();
                    LogStore.RangeResult res = store.range(rangeLow[i], rangeHigh[i]);
                    rangeNanos[i] = System.nanoTime() - t0;
                    if (res.invalidRange()) {
                        throw new IllegalStateException("Unexpected invalid range");
                    }
                }

                // 5. Ghi đè + DELETE để tạo log có rác/tombstone trước khi đo REOPEN & COMPACT
                for (int i = 0; i < updateKeys.length; i++) {
                    store.put(updateKeys[i], "updated-" + i);
                }
                for (int i = 0; i < deleteKeys.length; i++) {
                    long t0 = System.nanoTime();
                    store.delete(deleteKeys[i]);
                    deleteNanos[i] = System.nanoTime() - t0;
                }

                logBefore = store.fileSizeBytes();

                // 6. Đo REOPEN time (replay toàn bộ log trước compaction)
                long r0 = System.nanoTime();
                store.reopen();
                reopenNs = System.nanoTime() - r0;

                // 7. Đo COMPACTION time & dung lượng sau compaction
                long c0 = System.nanoTime();
                store.compact();
                compactNs = System.nanoTime() - c0;
                logAfter = store.fileSizeBytes();
            }

            Arrays.sort(putNanos);
            Arrays.sort(getNanos);
            Arrays.sort(deleteNanos);
            Arrays.sort(rangeNanos);

            return new IndexRow(
                    cfg.recordCount(),
                    spec.name(),
                    meanUs(putNanos), percentileUs(putNanos, 0.50), percentileUs(putNanos, 0.95),
                    meanUs(getNanos), percentileUs(getNanos, 0.50), percentileUs(getNanos, 0.95), percentileUs(getNanos, 0.99),
                    meanUs(deleteNanos), percentileUs(deleteNanos, 0.50), percentileUs(deleteNanos, 0.95),
                    meanUs(rangeNanos), percentileUs(rangeNanos, 0.50), percentileUs(rangeNanos, 0.95), percentileUs(rangeNanos, 0.99),
                    reopenNs / 1_000_000.0,
                    compactNs / 1_000_000.0,
                    memoryBytes,
                    bytesPerKey,
                    logBefore,
                    logAfter
            );
        } finally {
            Files.deleteIfExists(Path.of(logPath + ".compact"));
            Files.deleteIfExists(Path.of(logPath + ".compact.ready"));
            Files.deleteIfExists(logPath);
            Files.deleteIfExists(tempDir);
        }
    }

    private static long measureIndexMemory(Supplier<Index> factory, String[] keys, int[] order) {
        forceGc();
        long before = usedMemory();
        Index index = factory.get();
        for (int idx : order) {
            index.put(keys[idx], new Entry(idx * 32L, 32));
        }
        forceGc();
        long after = usedMemory();
        // Giữ tham chiếu index không bị JIT loại bỏ trước khi đo
        if (index.size() != keys.length) {
            throw new IllegalStateException("Memory probe size mismatch");
        }
        return Math.max(0L, after - before);
    }

    private static void forceGc() {
        for (int i = 0; i < 3; i++) {
            System.gc();
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static long usedMemory() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    private static void warmupJvm() throws IOException {
        System.out.println("Warming up JVM (5,000 records per index)...");
        Path warmDir = Files.createTempDirectory("kvdb-warmup-");
        try {
            int n = 5_000;
            String[] keys = new String[n];
            for (int i = 0; i < n; i++) {
                keys[i] = formatKey(i);
            }
            for (Supplier<Index> factory : List.<Supplier<Index>>of(
                    TreeMapIndex::new, SkipListIndex::new, BPlusTreeIndex::new)) {
                Path p = warmDir.resolve("warm.log");
                Files.deleteIfExists(p);
                try (LogStore s = new LogStore(p, factory, LogStore.FsyncMode.NONE, 500)) {
                    for (int i = 0; i < n; i++) {
                        s.put(keys[i], "warm-val-" + i);
                    }
                    for (int i = 0; i < 1000; i++) {
                        s.get(keys[i]);
                    }
                    for (int i = 0; i < 50; i++) {
                        s.range(keys[i], keys[i + 20]);
                    }
                    s.delete(keys[0]);
                    s.reopen();
                    s.compact();
                }
                Files.deleteIfExists(p);
            }
        } finally {
            Files.deleteIfExists(warmDir);
        }
    }

    private static int[] shuffledIndices(int n, Random rnd) {
        int[] arr = new int[n];
        for (int i = 0; i < n; i++) {
            arr[i] = i;
        }
        for (int i = n - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            int tmp = arr[i];
            arr[i] = arr[j];
            arr[j] = tmp;
        }
        return arr;
    }

    private static String formatKey(int id) {
        return String.format(Locale.ROOT, "item:%08d", id);
    }

    private static double meanUs(long[] sortedNanos) {
        if (sortedNanos.length == 0) return 0;
        long sum = 0;
        for (long v : sortedNanos) {
            sum += v;
        }
        return (sum / (double) sortedNanos.length) / 1_000.0;
    }

    private static double percentileUs(long[] sortedNanos, double p) {
        if (sortedNanos.length == 0) return 0;
        int idx = Math.min(sortedNanos.length - 1, Math.max(0, (int) Math.ceil(p * sortedNanos.length) - 1));
        return sortedNanos[idx] / 1_000.0;
    }

    private static IndexRow medianAggregate(List<IndexRow> rows) {
        if (rows.size() == 1) {
            return rows.get(0);
        }
        int mid = rows.size() / 2;
        IndexRow first = rows.get(0);
        return new IndexRow(
                first.scale(),
                first.indexName(),
                medianDouble(rows.stream().mapToDouble(IndexRow::putMeanUs).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::putP50Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::putP95Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::getMeanUs).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::getP50Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::getP95Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::getP99Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::deleteMeanUs).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::deleteP50Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::deleteP95Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::rangeMeanUs).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::rangeP50Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::rangeP95Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::rangeP99Us).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::reopenMs).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::compactMs).toArray(), mid),
                medianLong(rows.stream().mapToLong(IndexRow::memoryBytes).toArray(), mid),
                medianDouble(rows.stream().mapToDouble(IndexRow::memoryBytesPerKey).toArray(), mid),
                first.logBeforeCompactBytes(),
                first.logAfterCompactBytes()
        );
    }

    private static double medianDouble(double[] vals, int mid) {
        Arrays.sort(vals);
        return vals[mid];
    }

    private static long medianLong(long[] vals, int mid) {
        Arrays.sort(vals);
        return vals[mid];
    }

    private static void writeCsv(Path csvPath, List<IndexRow> rows) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("scale,index,put_mean_us,put_p50_us,put_p95_us,")
          .append("get_mean_us,get_p50_us,get_p95_us,get_p99_us,")
          .append("delete_mean_us,delete_p50_us,delete_p95_us,")
          .append("range_mean_us,range_p50_us,range_p95_us,range_p99_us,")
          .append("reopen_ms,compact_ms,memory_bytes,memory_bytes_per_key,")
          .append("log_before_compact_bytes,log_after_compact_bytes\n");

        for (IndexRow r : rows) {
            sb.append(String.format(Locale.ROOT,
                    "%d,%s,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.3f,%.3f,%d,%.2f,%d,%d\n",
                    r.scale(), r.indexName(),
                    r.putMeanUs(), r.putP50Us(), r.putP95Us(),
                    r.getMeanUs(), r.getP50Us(), r.getP95Us(), r.getP99Us(),
                    r.deleteMeanUs(), r.deleteP50Us(), r.deleteP95Us(),
                    r.rangeMeanUs(), r.rangeP50Us(), r.rangeP95Us(), r.rangeP99Us(),
                    r.reopenMs(), r.compactMs(),
                    r.memoryBytes(), r.memoryBytesPerKey(),
                    r.logBeforeCompactBytes(), r.logAfterCompactBytes()));
        }
        Files.writeString(csvPath, sb.toString(), StandardCharsets.UTF_8);
    }

    private static void writeEnvironmentInfo(Path envPath, List<ScaleConfig> scales) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("Timestamp: ").append(java.time.OffsetDateTime.now()).append('\n');
        sb.append("OS: ").append(System.getProperty("os.name"))
          .append(" ").append(System.getProperty("os.version"))
          .append(" (").append(System.getProperty("os.arch")).append(")\n");
        sb.append("CPU Cores (Logical): ").append(Runtime.getRuntime().availableProcessors()).append('\n');
        sb.append("Java Version: ").append(System.getProperty("java.version"))
          .append(" (").append(System.getProperty("java.vm.name")).append(")\n");
        sb.append("JVM Max Heap (-Xmx): ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024)).append(" MB\n");
        sb.append("Seed: ").append(SEED).append('\n');
        sb.append("Fsync Mode: NONE (pure storage/index comparison without hardware fsync throttle)\n");
        sb.append("Range Window Width: ").append(RANGE_WINDOW).append(" keys\n");
        sb.append("Scales:\n");
        for (ScaleConfig cfg : scales) {
            sb.append(String.format(Locale.ROOT,
                    "  - N=%,d, trials=%d, getSamples=%,d, rangeSamples=%,d, update/deleteSamples=%,d%n",
                    cfg.recordCount(), cfg.trials(), cfg.getSamples(), cfg.rangeSamples(), cfg.deleteSamples()));
        }
        Files.writeString(envPath, sb.toString(), StandardCharsets.UTF_8);
    }

    private record IndexSpec(String name, Supplier<Index> factory) {}

    public static void main(String[] args) throws IOException {
        Path outDir = args.length > 0 ? Path.of(args[0]) : Path.of("evidence", "p1", "benchmark");
        List<IndexRow> rows = runAll(outDir, defaultScales());
        System.out.println("Benchmark CSV saved to: " + outDir.resolve("benchmark_results.csv").toAbsolutePath());
        System.out.println("Total rows: " + rows.size());
    }
}
